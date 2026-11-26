package by.semya.domashka.core.diary

import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import kotlinx.serialization.Serializable

// Контракт задан координатором (задача 2026-10-11-domashka-dnevnik).
// Хранилище и разбор страницы schools.by по разметке — dannye (core/diary);
// разбор фото, голоса и текста моделью — ii-integraciya (core/ai);
// экраны дневника и запуск проверки — interfeys; глубокая ссылка, поставщик
// данных для JARVIS и команды JARVIS — arhitektura.

/** Откуда пришла запись. */
@Serializable
enum class DiarySource { MANUAL, VOICE, PHOTO, SCHOOLS_BY }

/** Запись дневника: одно задание по одному предмету на один день. */
@Serializable
data class DiaryEntry(
    val id: String,
    /** День, НА который задано, ISO `ГГГГ-ММ-ДД`. */
    val date: String,
    val subject: Subject,
    /** Название предмета как в дневнике («Человек и мир», «Англ. яз.») — для показа, когда subject = OTHER. */
    val subjectName: String,
    /** Текст задания как записан: «с. 34, упр. 5; выучить правило». */
    val text: String,
    /** Страница учебника, если удалось выделить («34»); null — не указана. */
    val page: String? = null,
    /** Номер упражнения/задачи («5», «3, 4»); null — не указан. */
    val number: String? = null,
    val source: DiarySource,
    val createdAt: Long,
    /** Проверено в режиме «Домашнее задание» (или отмечено вручную). */
    val checked: Boolean = false,
    val checkedAt: Long? = null,
    /** Итог проверки (DONE / DONE_WITH_MISTAKES); null — не проверено или отмечено вручную. Старые файлы без поля читаются. */
    val outcome: TaskOutcome? = null,
    /**
     * Текст задания, как его последний раз выгрузили из schools.by; null — запись не из schools.by
     * (вписана вручную, голосом, с фото). Ставится при слиянии SCHOOLS_BY и сохраняется, когда запись
     * правят вручную или переносят на другой день (source становится MANUAL): по нему повторная
     * выгрузка узнаёт свою запись и не задваивает её. Старые файлы без поля читаются.
     */
    val schoolsText: String? = null,
    /** День задания, как его последний раз выгрузили из schools.by (ISO); null — как у [schoolsText]. */
    val schoolsDate: String? = null,
    /**
     * Номер урока в дне, как в schools.by (1, 2, …); null — неизвестен (вписано вручную, голосом, с фото).
     * Строки дня на экране упорядочены по нему ([DiaryWeeks]). Старые файлы без поля читаются.
     */
    val lessonNumber: Int? = null,
    /** Время начала урока «ЧЧ:ММ» («08:30»); null — неизвестно. Старые файлы без поля читаются. */
    val startTime: String? = null,
    /**
     * Отметка за урок, как в schools.by: строкой, потому что бывает не только число («9», «зач», «н», «7/8»).
     * null — отметки нет. Старые файлы без поля читаются.
     */
    val mark: String? = null,
    /** Тема урока, сообщение учителя, комментарий к отметке, учитель — как в e-schools (задача 2026-10-28-domashka-eschools-polnota). */
    val topic: String? = null,
    val teacherMessage: String? = null,
    val markComment: String? = null,
    val teacher: String? = null,
    /** lesson_uuid урока в e-schools: по нему запрашиваются прикреплённые файлы. null — не из e-schools. */
    val lessonId: String? = null,
    /** К уроку прикреплены файлы или ссылки (`has_attachments_or_links`). */
    val hasAttachments: Boolean = false,
    /** Конец урока «ЧЧ:ММ» и кабинет («каб. 101, корпус Г») — из расписания класса в e-schools. */
    val endTime: String? = null,
    val room: String? = null,
    /** Урок исчез из выгрузки e-schools на свой день — отменён ([LessonCancel]); показывается зачёркнутым. */
    val cancelled: Boolean = false,
    /** Замена урока по e-schools (поле `substitution`): что известно о замене; null — замены нет. */
    val substitution: String? = null,
)

/** Сведения урока из черновика e-schools поверх прежних: пустое в выгрузке прежнее не стирает, кроме признака файлов. */
fun DiaryEntry.withLessonInfo(d: DiaryDraft): DiaryEntry = copy(
    topic = d.topic ?: topic,
    teacherMessage = d.teacherMessage ?: teacherMessage,
    markComment = d.markComment ?: markComment,
    teacher = d.teacher ?: teacher,
    lessonId = d.lessonId ?: lessonId,
    hasAttachments = if (d.lessonId != null) d.hasAttachments else hasAttachments,
    endTime = d.endTime ?: endTime,
    room = d.room ?: room,
    substitution = if (d.lessonId != null) d.substitution else substitution,
)

/**
 * Есть ли в записи задание. Запись без задания — строка урока из schools.by (№, время, предмет, отметка):
 * её показывают в сетке недели, но не проверяют и не считают в «сделал уроки?».
 */
val DiaryEntry.hasHomework: Boolean get() = text.isNotBlank()

/** Черновик записи — то, что дал разбор; id и время ставит хранилище. */
@Serializable
data class DiaryDraft(
    val date: String,
    val subject: Subject,
    val subjectName: String,
    val text: String,
    val page: String? = null,
    val number: String? = null,
    /** Номер урока, время начала и отметка — то, что даёт schools.by; у прочих источников null. */
    val lessonNumber: Int? = null,
    val startTime: String? = null,
    val mark: String? = null,
    val topic: String? = null,
    val teacherMessage: String? = null,
    val markComment: String? = null,
    val teacher: String? = null,
    val lessonId: String? = null,
    val hasAttachments: Boolean = false,
    val endTime: String? = null,
    val room: String? = null,
    val substitution: String? = null,
    /**
     * Указан ли день в источнике (фото, голос): true — «на пятницу», «14.11»; false — не указан, день ставится по
     * расписанию ([LessonDates]); null — неизвестно (schools.by, старый ответ модели).
     */
    val dateGiven: Boolean? = null,
)

/**
 * Дневник ОДНОГО ученика. Экраны и поставщик данных для JARVIS знают только этот интерфейс.
 * Экземпляр на ученика выдаёт [by.semya.domashka.core.pupil.PupilDataStores]; экранам —
 * [by.semya.domashka.core.pupil.SelectedPupilDiaryStore] (дневник выбранного ученика).
 */
interface DiaryStore {
    /** Все записи; порядок — по дню, внутри дня по времени создания. Пусто, если файла нет. */
    suspend fun load(): List<DiaryEntry>

    /** Добавить или заменить запись с тем же id. @throws DiaryStoreException */
    suspend fun put(entry: DiaryEntry)

    /**
     * Добавить черновики из одного источника. «Тот же предмет» — тот же [DiaryEntry.subject],
     * для OTHER — и тот же subjectName; тексты сравниваются без учёта регистра, пробелов и знаков
     * препинания (ё = е).
     *
     * - Дубль — существующая запись того же дня, предмета и текста — не добавляется (любой источник).
     * - Для SCHOOLS_BY дублем считается и запись, у которой [DiaryEntry.schoolsDate] и
     *   [DiaryEntry.schoolsText] совпадают с днём и текстом черновика при том же предмете: это
     *   задание из schools.by, поправленное или перенесённое вручную, — правка не затирается и не задваивается.
     * - Черновик SCHOOLS_BY с другим текстом на тот же день и предмет, что у записи SCHOOLS_BY, заменяет
     *   её (учитель поправил задание); отметка «проверено» и итог снимаются.
     * - Иначе черновик добавляется новой записью. В том числе когда учитель поменял задание, которое
     *   родитель уже поправил (правленая запись остаётся как есть), и когда в этот день по предмету есть
     *   запись, вписанная вручную с другим текстом: задание учителя молча не теряется.
     *
     * Записям SCHOOLS_BY (новым и заменённым) ставятся schoolsText/schoolsDate.
     * @return сколько записей добавлено, обновлено и сколько черновиков ничего не изменили.
     * @throws DiaryStoreException
     */
    suspend fun merge(drafts: List<DiaryDraft>, source: DiarySource): DiaryMergeResult

    /**
     * Атомарно (под тем же замком, что и прочие операции) заменить запись [id] результатом [transform].
     * [transform] — чистая функция, вызывается не более одного раза. Записи нет — ничего не делает.
     * @return новая запись; null — записи с таким id нет.
     * @throws DiaryStoreException
     */
    suspend fun update(id: String, transform: (DiaryEntry) -> DiaryEntry): DiaryEntry?

    /** Отметить проверенным (с итогом [outcome], если известен) / снять отметку вместе с итогом. @throws DiaryStoreException */
    suspend fun setChecked(id: String, checked: Boolean, outcome: TaskOutcome? = null)

    /** @throws DiaryStoreException */
    suspend fun delete(id: String)

    /**
     * Отметить отменённые уроки по полной выгрузке недели e-schools ([LessonCancel]). @return сколько записей изменено.
     * По умолчанию через [load]/[put]; файловое хранилище делает то же под своим замком.
     */
    suspend fun reconcileCancelled(drafts: List<DiaryDraft>): Int {
        val changed = LessonCancel.reconcile(load(), drafts)
        for (e in changed) put(e)
        return changed.size
    }
}

/**
 * Итог слияния. [skipped] — черновики, ничего не изменившие: уже есть в дневнике, повтор внутри
 * того же вызова или пустой текст. added + updated + skipped = числу черновиков.
 */
data class DiaryMergeResult(val added: Int, val updated: Int, val skipped: Int = 0)

/** Запись дневника не удалась; [message] — понятный текст по-русски. */
class DiaryStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Разбор моделью. [today] — сегодняшний день ISO: «на завтра», «на пятницу»
 * разрешаются от него; день без указания — следующий учебный (пн–пт).
 * Пустой список — заданий не найдено (не ошибка). Методы бросают AiException с текстом для экрана.
 */
interface DiaryParser {
    /** Фото страницы бумажного дневника или доски. */
    suspend fun fromPhoto(image: PageImage, today: String): List<DiaryDraft>

    /** Распознанная речь: «по математике страница тридцать четыре номер пять». */
    suspend fun fromSpeech(spoken: String, today: String): List<DiaryDraft>

    /** Текст страницы электронного дневника, когда разбор по разметке не справился. */
    suspend fun fromDiaryPageText(pageText: String, today: String): List<DiaryDraft>
}

/**
 * Глубокая ссылка «Домашки», которой её открывает JARVIS:
 * `domashka://dnevnik` — дневник; `?predmet=math` — предмет ([Subject.name] в нижнем регистре);
 * `&proverka=1` — сразу начать проверку первого непроверенного задания по предмету
 * (без предмета — первого непроверенного вообще) на ближайший день.
 */
object DiaryLink {
    const val SCHEME = "domashka"
    const val HOST = "dnevnik"
    const val PARAM_SUBJECT = "predmet"
    const val PARAM_CHECK = "proverka"

    fun build(subject: Subject? = null, check: Boolean = false): String = buildString {
        append("$SCHEME://$HOST")
        val params = listOfNotNull(
            subject?.let { "$PARAM_SUBJECT=${it.name.lowercase()}" },
            "$PARAM_CHECK=1".takeIf { check },
        )
        if (params.isNotEmpty()) append(params.joinToString("&", prefix = "?"))
    }

    /** null — не наша ссылка. Неизвестный предмет даёт subject = null, а не ошибку. */
    fun parse(uri: String): DiaryRequest? {
        val prefix = "$SCHEME://$HOST"
        if (!uri.startsWith(prefix, ignoreCase = true)) return null
        val rest = uri.substring(prefix.length).trimStart('/')
        if (rest.isNotEmpty() && !rest.startsWith("?")) return null
        val params = rest.removePrefix("?").split('&').filter { it.isNotEmpty() }.associate {
            val i = it.indexOf('=')
            if (i < 0) it.lowercase() to "" else it.substring(0, i).lowercase() to it.substring(i + 1)
        }
        val subject = params[PARAM_SUBJECT]?.let { v -> Subject.entries.firstOrNull { it.name.equals(v, ignoreCase = true) } }
        return DiaryRequest(subject, params[PARAM_CHECK] == "1")
    }
}

data class DiaryRequest(val subject: Subject?, val check: Boolean)

/**
 * Поставщик данных для JARVIS (только чтение): authority [AUTHORITY], путь [PATH],
 * доступ по разрешению [PERMISSION] (protectionLevel normal: подписи приложений разные).
 * Строки — записи на сегодня и вперёд; столбцы ниже.
 */
object DiaryProviderContract {
    const val AUTHORITY = "by.semya.domashka.dnevnik"
    const val PATH = "zadaniya"
    /** `content://AUTHORITY/ucheniki` — все ученики (столбцы [COL_PUPIL_ID], [COL_PUPIL]); по нему JARVIS отличает «нет ученика» от «нет заданий». */
    const val PATH_PUPILS = "ucheniki"
    const val PERMISSION = "by.semya.domashka.permission.CHITAT_DNEVNIK"
    const val COL_DATE = "data"
    /** Название предмета для произнесения: Subject.title, у OTHER — subjectName. */
    const val COL_SUBJECT = "predmet"
    const val COL_TEXT = "tekst"
    const val COL_CHECKED = "provereno"
    /** Опознаватель ученика ([by.semya.domashka.core.pupil.Pupil.id]). */
    const val COL_PUPIL_ID = "uchenik_id"
    /** Имя ученика для произнесения и для отбора («Иван», «Анна»). */
    const val COL_PUPIL = "uchenik"
    /** Итог проверки: [TaskOutcome.name] (DONE / DONE_WITH_MISTAKES) либо пусто (null) — не проверено или отмечено вручную. */
    const val COL_OUTCOME = "itog"
    /** Отметка за урок из schools.by («9», «зач»); null — нет. */
    const val COL_MARK = "otmetka"
    /** Номер урока в дне; null — неизвестен. */
    const val COL_LESSON = "urok"
}
