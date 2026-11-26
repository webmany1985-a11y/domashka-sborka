package by.semya.domashka.core.eschools

import by.semya.domashka.core.diary.DiaryMergeResult

/**
 * «Обновить из schools.by» для ученика (критерий 8). Реализация — dannye: берёт логин из
 * [by.semya.domashka.core.pupil.Pupil.schoolsLogin], пароль и токен — из PupilSecrets; токен
 * пробует первым, при SESSION_EXPIRED входит заново и сохраняет новый; уроки недели →
 * [EschoolsParser.toDrafts] → `PupilDataStores.diary(pupilId).merge(…, SCHOOLS_BY)` — с ЯВНЫМ id,
 * не через дневник выбранного ученика. Сбой разбора — запись в журнал (тело без токенов и паролей).
 */
interface SchoolsSync {
    /**
     * @param anyDayIso любой день нужной недели.
     * @throws EschoolsException с текстом для экрана; нет логина или пароля — BAD_CREDENTIALS
     *   «Впишите логин и пароль schools.by в профиле ученика».
     */
    suspend fun syncWeek(pupilId: String, anyDayIso: String): SchoolsSyncResult

    /**
     * Файлы и ссылки урока [lessonId] (e-schools) со свежими ссылками на скачивание — запрашивать в момент
     * нажатия: ссылка живёт секунды. @throws EschoolsException с текстом для экрана.
     */
    suspend fun lessonAttachments(pupilId: String, lessonId: String): List<EschoolsAttachment> =
        throw EschoolsException(EschoolsException.Kind.UNSUPPORTED, "Файлы урока не загружаются.")
}

/** Итог: сколько уроков пришло и что сделало слияние. */
data class SchoolsSyncResult(
    val lessons: Int,
    val merge: DiaryMergeResult,
    /** Имя ученика в приложении. */
    val pupilName: String = "",
    /** ФИО и класс из профиля сервера; null — сервер не прислал. */
    val serverName: String? = null,
    val serverClass: String? = null,
    /** На эту неделю учёбы нет (каникулы). */
    val holiday: Boolean = false,
)
