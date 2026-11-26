package by.semya.domashka.core.eschools

import by.semya.domashka.core.diary.DiaryMergeResult
import by.semya.domashka.core.eschools.Samples.PASSWORD
import by.semya.domashka.core.eschools.Samples.STUDENT_TOKEN
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.core.pupil.FilePupilStore
import by.semya.domashka.core.pupil.PupilDataStores
import by.semya.domashka.core.pupil.PupilSecrets
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Образцы — «составлено по client.ts» (см. [Samples]). */
class EschoolsSchoolsSyncTest {
    private lateinit var dir: File
    private var seq = 0
    private val journal = ArrayList<JournalEntry>()

    private class MemSecrets : PupilSecrets {
        val passwords = HashMap<String, String>()
        val tokens = HashMap<String, String>()
        override fun schoolsPassword(pupilId: String) = passwords[pupilId]
        override fun saveSchoolsPassword(pupilId: String, value: String?): Boolean { if (value == null) passwords.remove(pupilId) else passwords[pupilId] = value; return true }
        override fun schoolsToken(pupilId: String) = tokens[pupilId]
        override fun saveSchoolsToken(pupilId: String, value: String?): Boolean { if (value == null) tokens.remove(pupilId) else tokens[pupilId] = value; return true }
    }

    private class FakeClient(
        val onLogin: () -> EschoolsSession = { EschoolsSession(EschoolsLoginRoute.STUDENT_RIOS, token = STUDENT_TOKEN) },
        val onWeek: (EschoolsSession) -> EschoolsWeek,
    ) : EschoolsClient {
        var logins = 0
        val weekTokens = ArrayList<String?>()
        override suspend fun login(login: String, password: String): EschoolsSession { logins++; return onLogin() }
        override suspend fun weekLessons(session: EschoolsSession, anyDayIso: String) = weekData(session, anyDayIso).lessons
        override suspend fun weekData(session: EschoolsSession, anyDayIso: String, pupilName: String?): EschoolsWeek {
            weekTokens += session.token
            return onWeek(session)
        }
    }

    @Before fun setUp() { dir = Files.createTempDirectory("domashka-sync").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    private val lessons = EschoolsParser.lessons(Samples.WEEK)

    private fun lesson(mark: String?) = lessons.map { if (it.lessonId == "u2") it.copy(mark = mark) else it }

    private class Env(val sync: EschoolsSchoolsSync, val secrets: MemSecrets, val data: PupilDataStores, val markId: String, val annaId: String)

    private fun env(client: EschoolsClient, password: String? = PASSWORD, login: String = "marik"): Env {
        val pupils = FilePupilStore(File(dir, "pupils.json"), { "Иван" }, clock = { 5L }, newId = { "p${++seq}" })
        val mark = pupils.selected.value
        runBlocking { pupils.update(mark.copy(schoolsLogin = login)) }
        val anna = runBlocking { pupils.add("Анна", "5А", "anna") }
        val secrets = MemSecrets()
        if (password != null) { secrets.passwords[mark.id] = password; secrets.passwords[anna.id] = "пароль-анны" }
        val data = PupilDataStores(dir, clock = { 1000L })
        return Env(EschoolsSchoolsSync(pupils, secrets, data, client, JournalSink { journal += it }, clock = { 42L }), secrets, data, mark.id, anna.id)
    }

    @Test fun firstSyncWritesRowsAndSecondAddsNothing() = runBlocking {
        val c = FakeClient { EschoolsWeek(lessons, "Иванов Иван", "3Б") }
        val e = env(c)
        val r1 = e.sync.syncWeek(e.markId, "2026-10-21")
        assertEquals(DiaryMergeResult(3, 0, 0), r1.merge)
        assertEquals(3, r1.lessons); assertEquals("Иван", r1.pupilName); assertEquals("Иванов Иван", r1.serverName); assertEquals("3Б", r1.serverClass)
        val r2 = e.sync.syncWeek(e.markId, "2026-10-21")
        assertEquals(DiaryMergeResult(0, 0, 3), r2.merge)
        val rows = e.data.diary(e.markId).load()
        assertEquals(3, rows.size)
        val math = rows.first { it.date == "2026-10-19" && it.subjectName == "Математика" }
        assertEquals("с. 34, упр. 5", math.text); assertEquals(1, math.lessonNumber); assertEquals("08:30", math.startTime); assertEquals("9", math.mark)
        val rus = rows.first { it.subjectName == "Русский язык" }
        assertEquals("", rus.text); assertEquals(2, rus.lessonNumber)
        // дневник Анны не тронут
        assertTrue(e.data.diary(e.annaId).load().isEmpty())
        // токен сохранён для следующего раза
        assertEquals(STUDENT_TOKEN, e.secrets.tokens[e.markId])
    }

    @Test fun emptyClassIsFilledFromServerButFilledOneIsKept() = runBlocking {
        val c = FakeClient { EschoolsWeek(lessons, "Иванов Иван", "8 «В»") }
        val e = env(c)
        e.sync.syncWeek(e.markId, "2026-10-21")
        val pupils = FilePupilStore(File(dir, "pupils.json"), { "Иван" })
        assertEquals("8 «В»", pupils.pupils.value.first { it.id == e.markId }.className)
        // у Анны класс вписан («5А») — не перезаписывается
        e.secrets.passwords[e.annaId] = "пароль-анны"
        e.sync.syncWeek(e.annaId, "2026-10-21")
        assertEquals("5А", FilePupilStore(File(dir, "pupils.json"), { "Иван" }).pupils.value.first { it.id == e.annaId }.className)
    }

    @Test fun markAppearingLaterUpdatesRowWithoutDuplicate() = runBlocking {
        var week = lessons
        val c = FakeClient { EschoolsWeek(week) }
        val e = env(c)
        e.sync.syncWeek(e.markId, "2026-10-21")
        week = lesson("8")
        val r = e.sync.syncWeek(e.markId, "2026-10-21")
        assertEquals(DiaryMergeResult(0, 1, 2), r.merge)
        val rows = e.data.diary(e.markId).load()
        assertEquals(3, rows.size)
        assertEquals("8", rows.first { it.subjectName == "Русский язык" }.mark)
        assertNull(r.serverName)
    }

    @Test fun savedTokenTriedFirstAndNoLogin() = runBlocking {
        val c = FakeClient { EschoolsWeek(lessons) }
        val e = env(c)
        e.secrets.tokens[e.markId] = "saved-token-12345"
        e.sync.syncWeek(e.markId, "2026-10-21")
        assertEquals(listOf<String?>("saved-token-12345"), c.weekTokens)
        assertEquals(0, c.logins)
    }

    @Test fun expiredTokenMeansRelogin() = runBlocking {
        val c = FakeClient { s ->
            if (s.token == "old-token-12345") throw EschoolsException(EschoolsException.Kind.SESSION_EXPIRED, "истекла")
            EschoolsWeek(lessons)
        }
        val e = env(c)
        e.secrets.tokens[e.markId] = "old-token-12345"
        val r = e.sync.syncWeek(e.markId, "2026-10-21")
        assertEquals(1, c.logins)
        assertEquals(listOf<String?>("old-token-12345", STUDENT_TOKEN), c.weekTokens)
        assertEquals(STUDENT_TOKEN, e.secrets.tokens[e.markId])
        assertEquals(3, r.merge.added)
    }

    @Test fun missingPasswordOrLoginGivesClearText() = runBlocking {
        val c = FakeClient { EschoolsWeek(lessons) }
        for (e in listOf(env(c, password = null), env(c, login = " "))) {
            val ex = runCatching { e.sync.syncWeek(e.markId, "2026-10-21") }.exceptionOrNull() as EschoolsException
            assertEquals(EschoolsException.Kind.BAD_CREDENTIALS, ex.kind)
            assertEquals("Впишите логин и пароль schools.by в профиле ученика.", ex.message)
            dir.deleteRecursively(); dir.mkdirs()
        }
        assertEquals(0, c.logins)
    }

    @Test fun parseFailureGoesToJournalWithoutSecretsAndWithText() = runBlocking {
        val body = """{"auth_token":"$STUDENT_TOKEN","note":"$PASSWORD"}""" + "z".repeat(25_000)
        val c = FakeClient { throw EschoolsException(EschoolsException.Kind.PARSE, "Ответ дневника не разобран", rawBody = body, rawUrl = "GET https://diary.e-schools.by/x?token=ABCDEF → HTTP 200") }
        val e = env(c)
        val ex = runCatching { e.sync.syncWeek(e.markId, "2026-10-21") }.exceptionOrNull() as EschoolsException
        assertEquals(EschoolsException.Kind.PARSE, ex.kind)
        assertTrue(ex.message!!, ex.message!!.startsWith("Не удалось разобрать ответ schools.by"))
        assertTrue(ex.message!!.contains("журнал"))
        assertFalse(ex.message!!.contains(PASSWORD))
        val entry = journal.single()
        assertEquals("Загрузка из schools.by", entry.operation)
        assertTrue(entry.response!!.length < 20_100)
        for (secret in listOf(STUDENT_TOKEN, PASSWORD, "ABCDEF")) {
            assertFalse(entry.response!!.contains(secret)); assertFalse(entry.request.contains(secret)); assertFalse(entry.error.orEmpty().contains(secret))
        }
        assertTrue(entry.request.contains("diary.e-schools.by/x"))
    }

    @Test fun errorWithoutBodyIsNotJournaled() = runBlocking {
        val c = FakeClient(onLogin = { throw EschoolsException(EschoolsException.Kind.BAD_CREDENTIALS, "Неверное имя пользователя или пароль") }) { EschoolsWeek(lessons) }
        val e = env(c)
        val ex = runCatching { e.sync.syncWeek(e.markId, "2026-10-21") }.exceptionOrNull() as EschoolsException
        assertEquals("Неверное имя пользователя или пароль. Проверьте логин и пароль в профиле ученика.", ex.message)
        assertTrue(journal.isEmpty())
    }

    @Test fun networkAndServerTexts() {
        val net = EschoolsErrors.userText(EschoolsException(EschoolsException.Kind.NETWORK, ""), false)
        assertEquals("Нет связи со schools.by. Проверьте интернет и попробуйте ещё раз.", net)
        val srv = EschoolsErrors.userText(EschoolsException(EschoolsException.Kind.SERVER, "Не удалось загрузить уроки недели (HTTP 500)."), false)
        assertEquals("Сервер schools.by ответил ошибкой: Не удалось загрузить уроки недели (HTTP 500). Попробуйте позже.", srv)
    }
}
