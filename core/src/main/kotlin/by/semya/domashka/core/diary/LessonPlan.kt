package by.semya.domashka.core.diary

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Свои уроки и правки времени ученика (задача 2026-10-29-domashka-novyj-vid, «Свои уроки»): факультатив, кружок,
 * дополнительное занятие — разовые ([date]) или постоянные ([weekday] каждую неделю с [from]); правка времени
 * урока из e-schools на конкретный день. Одна запись на дневник и расписание: оба раздела строят день через
 * [DayLessons.build]. Обновление из e-schools этот файл не трогает — дописанное и исправленное не затирается.
 */
@Serializable
data class ExtraLesson(
    val id: String,
    val subjectName: String,
    /** «ЧЧ:ММ». */
    val start: String,
    val end: String,
    val room: String? = null,
    /** Разовый урок: день ISO. null — постоянный. */
    val date: String? = null,
    /** Постоянный: день недели 1 (пн) … 7 (вс). */
    val weekday: Int? = null,
    /** Постоянный действует с этого дня (ISO) — дописанный в среду не появляется в прошлых неделях. */
    val from: String? = null,
) {
    fun occursOn(day: LocalDate): Boolean = when {
        date != null -> date == day.toString()
        weekday != null -> day.dayOfWeek.value == weekday && (from == null || day.toString() >= from)
        else -> false
    }
}

/** Исправленное время урока из e-schools на день [date]: урок узнаётся по номеру, при его отсутствии — по предмету. */
@Serializable
data class TimeFix(
    val date: String,
    val lessonNumber: Int? = null,
    val subjectName: String,
    val start: String,
    val end: String,
)

@Serializable
data class LessonPlan(
    val extras: List<ExtraLesson> = emptyList(),
    val fixes: List<TimeFix> = emptyList(),
) {
    fun withExtra(e: ExtraLesson) = copy(extras = extras.filter { it.id != e.id } + e)
    fun withoutExtra(id: String) = copy(extras = extras.filter { it.id != id })
    fun withFix(f: TimeFix) = copy(fixes = fixes.filterNot { it.matches(f.date, f.lessonNumber, f.subjectName) } + f)
    fun withoutFix(date: String, lessonNumber: Int?, subjectName: String) =
        copy(fixes = fixes.filterNot { it.matches(date, lessonNumber, subjectName) })

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
        fun decode(text: String?): LessonPlan = runCatching { json.decodeFromString(serializer(), text ?: return LessonPlan()) }.getOrDefault(LessonPlan())
        fun encode(p: LessonPlan): String = json.encodeToString(serializer(), p)
    }
}

private fun norm(s: String) = s.trim().lowercase().replace('ё', 'е')
private fun TimeFix.matches(d: String, n: Int?, subject: String) =
    date == d && (if (lessonNumber != null && n != null) lessonNumber == n else norm(subjectName) == norm(subject))

/** Строка дня: урок со своими заданиями. */
data class DayLesson(
    /** Номер в дне: у школьного — из e-schools, у своего — следом за школьными по времени. */
    val number: Int?,
    val subjectName: String,
    val start: String?,
    val end: String?,
    val room: String?,
    val extra: ExtraLesson? = null,
    /** Строка урока из e-schools (номер, время, отметка); null — свой урок или задание без урока. */
    val lesson: DiaryEntry? = null,
    /** Задания на этот урок. */
    val homework: List<DiaryEntry> = emptyList(),
    val timeFixed: Boolean = false,
    val cancelled: Boolean = false,
    val substitution: String? = null,
) {
    val isExtra: Boolean get() = extra != null
    val mark: String? get() = lesson?.mark ?: homework.firstNotNullOfOrNull { it.mark }
}

object DayLessons {
    /** Длина урока, если конец неизвестен (стандартный урок в Беларуси — 45 мин). */
    const val LESSON_MIN = 45L

    /**
     * День [date]: уроки из e-schools (с правками времени), свои уроки на этот день, задания, привязанные к
     * урокам (по номеру урока, иначе по предмету). Порядок — по времени начала, без времени — по номеру.
     * Задания без подходящего урока — отдельными строками в конце.
     */
    fun build(date: String, entries: List<DiaryEntry>, plan: LessonPlan): List<DayLesson> {
        val day = LocalDate.parse(date)
        val ofDay = entries.filter { it.date == date }
        val lessonRows = ofDay.filter { Timetable.isLesson(it) && !it.hasHomework }
        val homework = ofDay.filter { it.hasHomework }.toMutableList()
        val school = ArrayList<DayLesson>()
        // Одна строка на урок: строка урока, иначе задание с номером урока
        val byKey = LinkedHashMap<String, DiaryEntry>()
        for (e in lessonRows + homework.filter { it.lessonNumber != null }) {
            val k = "${e.lessonNumber}|${norm(e.subjectName)}"
            if (k !in byKey) byKey[k] = e
        }
        for (e in byKey.values) {
            val fix = plan.fixes.firstOrNull { it.matches(date, e.lessonNumber, e.subjectName) }
            val hw = homework.filter { it.lessonNumber == e.lessonNumber && norm(it.subjectName) == norm(e.subjectName) }
            homework.removeAll(hw)
            school += DayLesson(
                number = e.lessonNumber, subjectName = e.subjectName,
                start = fix?.start ?: e.startTime, end = fix?.end ?: e.endTime?.takeIf { endOk(e.startTime, it) } ?: plusLesson(e.startTime),
                room = e.room, lesson = e.takeIf { !it.hasHomework }, homework = hw, timeFixed = fix != null,
                cancelled = (listOf(e) + hw).any { it.cancelled }, substitution = (listOf(e) + hw).firstNotNullOfOrNull { it.substitution },
            )
        }
        // Задания без номера урока — к уроку того же предмета
        for (h in homework.toList()) {
            val i = school.indexOfFirst { norm(it.subjectName) == norm(h.subjectName) }
            if (i >= 0) { school[i] = school[i].copy(homework = school[i].homework + h); homework.remove(h) }
        }
        val lastSchoolNumber = school.mapNotNull { it.number }.maxOrNull() ?: 0
        val extras = plan.extras.filter { it.occursOn(day) }.sortedBy { it.start }.mapIndexed { i, x ->
            val hw = homework.filter { norm(it.subjectName) == norm(x.subjectName) }
            homework.removeAll(hw)
            DayLesson(lastSchoolNumber + i + 1, x.subjectName, x.start, x.end, x.room, extra = x, homework = hw)
        }
        val rows = (school + extras).sortedWith(compareBy<DayLesson>({ it.start == null }, { it.start ?: "" }, { it.number ?: Int.MAX_VALUE }))
        return rows + homework.map { DayLesson(null, it.subjectName, null, null, null, homework = listOf(it)) }
    }

    /**
     * Записи для дня расписания: есть уроки на [date] — они; нет (неделя ещё не выгружена) — уроки того же дня
     * недели из расписания класса [classWeek], чтобы и в будущих неделях было видно уроки и свои уроки рядом.
     */
    fun withTemplate(date: String, entries: List<DiaryEntry>, classWeek: List<TimetableDay>): List<DiaryEntry> {
        if (entries.any { it.date == date && Timetable.isLesson(it) }) return entries
        val dow = LocalDate.parse(date).dayOfWeek
        val day = classWeek.firstOrNull { it.dayOfWeek == dow } ?: return entries
        return entries + day.lessons.mapIndexed { i, l ->
            DiaryEntry(
                id = "tpl-$date-$i", date = date, subject = by.semya.domashka.core.homework.Subject.OTHER, subjectName = l.subject,
                text = "", source = DiarySource.SCHOOLS_BY, createdAt = 0L,
                lessonNumber = l.number, startTime = l.startTime, endTime = l.endTime,
            )
        }
    }

    /** Конец последнего занятия дня: отменённые не продлевают; null — уроков со временем нет. */
    fun lastEnd(rows: List<DayLesson>): LocalTime? =
        rows.filter { !it.cancelled }.mapNotNull { r -> time(r.end) ?: time(r.start)?.plusMinutes(LESSON_MIN) }.maxOrNull()

    /** «14:30», «8:30», «1430», «830» → время; не время → null ([TimeInput]). */
    fun time(t: String?): LocalTime? = TimeInput.normalize(t)?.let { s -> runCatching { LocalTime.parse(s) }.getOrNull() }

    /** Сохранённый конец раньше начала (выгрузки до сборки 77 брали конец из чужого дня) — не показывать. */
    private fun endOk(start: String?, end: String): Boolean {
        val s = time(start) ?: return true
        val e = time(end) ?: return false
        return e.isAfter(s)
    }

    private fun plusLesson(start: String?): String? = time(start)?.plusMinutes(LESSON_MIN)?.toString()

    /** «ЧЧ:ММ» верное и конец позже начала — иначе текст ошибки для формы. */
    fun checkTimes(start: String, end: String): String? {
        val s = time(start) ?: return "Начало — в виде ЧЧ:ММ, например 14:30."
        val e = time(end) ?: return "Конец — в виде ЧЧ:ММ, например 15:15."
        return if (!e.isAfter(s)) "Конец урока должен быть позже начала." else null
    }

    fun weekdayOf(date: String): Int = LocalDate.parse(date).dayOfWeek.value
    fun weekdayName(n: Int): String = when (DayOfWeek.of(n)) {
        DayOfWeek.MONDAY -> "понедельник"; DayOfWeek.TUESDAY -> "вторник"; DayOfWeek.WEDNESDAY -> "среду"
        DayOfWeek.THURSDAY -> "четверг"; DayOfWeek.FRIDAY -> "пятницу"; DayOfWeek.SATURDAY -> "субботу"; DayOfWeek.SUNDAY -> "воскресенье"
    }

    /** «каждый понедельник», «каждую среду», «каждое воскресенье». */
    fun every(n: Int): String = when (n) {
        3, 5, 6 -> "каждую"
        7 -> "каждое"
        else -> "каждый"
    } + " " + weekdayName(n)

    /**
     * Кто вправе дописывать уроки и править время (решение пользователя 29.10.2026): ученик 1–2 класса — только
     * родитель (под ПИН), с 3 класса — и ребёнок. Класс неизвестен — как младший.
     */
    fun childMayEdit(grade: Int?): Boolean = grade != null && grade >= 3
}

/**
 * Отменённые уроки по выгрузке e-schools (решение 29.10.2026: кнопки «урока нет» нет, но отмену показывать).
 * Явного признака отмены в ответах e-schools не найдено, поэтому: урок из e-schools, который был в дневнике на
 * день, пришедший в этой выгрузке, а теперь в ней отсутствует, — отменён; вернулся — снова не отменён.
 * Дни без единого урока в выгрузке не трогаются (каникулы, сбой). Возвращает изменённые записи.
 */
object LessonCancel {
    fun reconcile(entries: List<DiaryEntry>, drafts: List<DiaryDraft>): List<DiaryEntry> {
        val days = drafts.filter { it.lessonNumber != null || it.startTime != null }.map { it.date }.toSet()
        if (days.isEmpty()) return emptyList()
        val present = drafts.map { "${it.date}|${it.lessonNumber}|${norm(it.subjectName)}" }.toSet()
        return entries.mapNotNull { e ->
            if (e.source != DiarySource.SCHOOLS_BY && e.schoolsText == null) return@mapNotNull null
            if (e.date !in days || e.lessonNumber == null) return@mapNotNull null
            val gone = "${e.date}|${e.lessonNumber}|${norm(e.subjectName)}" !in present
            if (gone != e.cancelled) e.copy(cancelled = gone) else null
        }
    }
}
