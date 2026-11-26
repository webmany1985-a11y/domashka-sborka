package by.semya.domashka.core.eschools

import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.eschools.EschoolsException.Kind
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.core.pupil.PupilDataStores
import by.semya.domashka.core.pupil.PupilSecrets
import by.semya.domashka.core.pupil.PupilStore
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * [SchoolsSync] поверх [EschoolsClient]. Токен ученика (если сохранён) пробуется первым; не принят —
 * повторный вход по паролю и новый токен в [PupilSecrets]. Запись — в дневник ученика [pupilId] с явным id.
 * Ошибка с телом ответа (сбой разбора, неожиданный ответ входа) пишется в журнал через
 * [EschoolsLogRedactor]: без пароля, токенов и кук, до 20 000 знаков.
 */
class EschoolsSchoolsSync(
    private val pupils: PupilStore,
    private val secrets: PupilSecrets,
    private val data: PupilDataStores,
    private val client: EschoolsClient,
    private val journal: JournalSink = JournalSink.NONE,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Разделы e-schools после загрузки недели ([EschoolsSectionsCollector]); сбой не мешает дневнику. */
    private val sections: (suspend (pupilId: String, token: String, ids: EschoolsSiteScan.Ids) -> Unit)? = null,
) : SchoolsSync {

    override suspend fun syncWeek(pupilId: String, anyDayIso: String): SchoolsSyncResult {
        val pupil = pupils.pupils.value.firstOrNull { it.id == pupilId }
            ?: throw EschoolsException(Kind.NOT_LINKED, "Ученик не найден в списке.")
        val login = pupil.schoolsLogin.trim()
        // Хранилище секретов блокирующее (Keystore) — не на вызывающем потоке
        val password = withContext(Dispatchers.IO) { secrets.schoolsPassword(pupilId) }
        if (login.isEmpty() || password.isNullOrEmpty()) {
            throw EschoolsException(Kind.BAD_CREDENTIALS, EschoolsErrors.NO_CREDENTIALS)
        }
        val savedToken = withContext(Dispatchers.IO) { secrets.schoolsToken(pupilId) }
        val known = listOfNotNull(password, savedToken)
        try {
            val week = load(pupilId, pupil.name, login, password, savedToken, anyDayIso)
            val drafts = EschoolsParser.toDrafts(week.lessons, week.teachers, week.timetable)
            val merge = data.diary(pupilId).merge(drafts, DiarySource.SCHOOLS_BY)
            // Урок исчез из выгрузки своего дня — показать отменённым (решение 29.10.2026)
            data.diary(pupilId).reconcileCancelled(drafts)
            val ids = week.ids
            val token = withContext(Dispatchers.IO) { secrets.schoolsToken(pupilId) }
            if (sections != null && ids != null && token != null) {
                try {
                    sections.invoke(pupilId, token, ids)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }
            // Класс в профиле не вписан — берётся из schools.by («8 «В»»): по нему подбираются учебники
            val serverClass = week.className?.trim()?.takeIf { it.isNotEmpty() }
            if (serverClass != null && pupil.className.isBlank()) {
                try {
                    pupils.update(pupil.copy(className = serverClass))
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
            }
            return SchoolsSyncResult(
                lessons = week.lessons.size, merge = merge, pupilName = pupil.name,
                serverName = week.studentName, serverClass = week.className, holiday = week.holiday,
            )
        } catch (e: EschoolsException) {
            val logged = record(e, known + listOfNotNull(withContext(Dispatchers.IO) { secrets.schoolsToken(pupilId) }))
            throw EschoolsException(e.kind, EschoolsErrors.userText(e, logged), e)
        }
    }

    override suspend fun lessonAttachments(pupilId: String, lessonId: String): List<EschoolsAttachment> {
        val pupil = pupils.pupils.value.firstOrNull { it.id == pupilId }
            ?: throw EschoolsException(Kind.NOT_LINKED, "Ученик не найден в списке.")
        val login = pupil.schoolsLogin.trim()
        val password = withContext(Dispatchers.IO) { secrets.schoolsPassword(pupilId) }
        if (login.isEmpty() || password.isNullOrEmpty()) throw EschoolsException(Kind.BAD_CREDENTIALS, EschoolsErrors.NO_CREDENTIALS)
        val savedToken = withContext(Dispatchers.IO) { secrets.schoolsToken(pupilId) }
        try {
            if (savedToken != null) {
                try {
                    return client.lessonAttachments(EschoolsSession(EschoolsLoginRoute.STUDENT_RIOS, token = savedToken), pupil.name, lessonId)
                } catch (e: EschoolsException) {
                    if (e.kind != Kind.SESSION_EXPIRED) throw e
                    withContext(Dispatchers.IO) { secrets.saveSchoolsToken(pupilId, null) }
                }
            }
            val session = client.login(login, password)
            session.token?.let { token -> withContext(Dispatchers.IO) { secrets.saveSchoolsToken(pupilId, token) } }
            return client.lessonAttachments(session, pupil.name, lessonId)
        } catch (e: EschoolsException) {
            val logged = record(e, listOfNotNull(password, savedToken))
            throw EschoolsException(e.kind, EschoolsErrors.userText(e, logged), e)
        }
    }

    private suspend fun load(
        pupilId: String, name: String, login: String, password: String, savedToken: String?, day: String,
    ): EschoolsWeek {
        if (savedToken != null) {
            try {
                // Маршрут сохранённого токена неизвестен — для загрузки он не нужен
                return client.weekData(EschoolsSession(EschoolsLoginRoute.STUDENT_RIOS, token = savedToken), day, name)
            } catch (e: EschoolsException) {
                if (e.kind != Kind.SESSION_EXPIRED) throw e
                withContext(Dispatchers.IO) { secrets.saveSchoolsToken(pupilId, null) }
            }
        }
        val session = client.login(login, password)
        session.token?.let { token -> withContext(Dispatchers.IO) { secrets.saveSchoolsToken(pupilId, token) } }
        return client.weekData(session, day, name)
    }

    /** @return true — запись в журнал сделана. */
    private fun record(e: EschoolsException, secretValues: List<String>): Boolean {
        val body = e.rawBody ?: return false
        return try {
            journal.record(
                JournalEntry(
                    id = UUID.randomUUID().toString(), at = clock(), kind = JournalKind.ERROR,
                    operation = "Загрузка из schools.by",
                    request = EschoolsLogRedactor.redact(e.rawUrl.orEmpty(), secretValues),
                    response = EschoolsLogRedactor.redact(body, secretValues),
                    error = EschoolsLogRedactor.redact(e.message.orEmpty(), secretValues),
                ),
            )
            true
        } catch (t: Exception) {
            false
        }
    }
}
