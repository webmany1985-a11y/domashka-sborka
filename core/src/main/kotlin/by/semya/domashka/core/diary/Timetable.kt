package by.semya.domashka.core.diary

import java.time.DayOfWeek

/**
 * Расписание ученика — из уроков, загруженных с schools.by (строки дневника с номером урока или временем;
 * задача 2026-10-22-domashka-raspisanie-uchebniki). Отдельного хранилища нет: уроки недели уже лежат
 * в дневнике ученика, в том числе уроки без задания.
 */
data class TimetableLesson(
    val number: Int?,
    val startTime: String?,
    val subject: String,
    /** Задание, если есть (для подсказки в расписании). */
    val homework: String,
    val mark: String?,
    /** Конец урока «ЧЧ:ММ» и кабинет — из расписания класса e-schools; null — не пришло. */
    val endTime: String? = null,
    val room: String? = null,
)

data class TimetableDay(val date: String, val dayOfWeek: DayOfWeek, val lessons: List<TimetableLesson>)

/** Звонок: номер урока, время начала и, если известно, окончания. */
data class TimetableBell(val number: Int, val startTime: String, val endTime: String? = null)

object Timetable {
    /** Запись — урок из расписания (загружен с schools.by или вписан с номером/временем). */
    fun isLesson(e: DiaryEntry): Boolean = e.lessonNumber != null || !e.startTime.isNullOrBlank()

    /**
     * Неделя расписания, содержащая [anyDayIso]: дни пн–сб (вс — если есть уроки); в дне уроки по номеру.
     * Две записи одного урока (номер и предмет совпадают — например, строка урока и вписанное задание)
     * сливаются в один урок; задание берётся непустое.
     */
    fun week(entries: List<DiaryEntry>, anyDayIso: String): List<TimetableDay> =
        DiaryWeeks.build(entries.filter(::isLesson), anyDayIso).days.map { d ->
            TimetableDay(d.date, d.dayOfWeek, merge(d.lessons))
        }

    /** Уроки одного дня [dateIso]. */
    fun day(entries: List<DiaryEntry>, dateIso: String): TimetableDay =
        week(entries, dateIso).firstOrNull { it.date == dateIso }
            ?: TimetableDay(dateIso, java.time.LocalDate.parse(dateIso).dayOfWeek, emptyList())

    /**
     * Звонки: для каждого номера урока — самое частое время начала по всем загруженным урокам
     * (при равенстве — более раннее). Уроки без номера или без времени не участвуют.
     */
    fun bells(entries: List<DiaryEntry>): List<TimetableBell> =
        entries.filter { it.lessonNumber != null && !it.startTime.isNullOrBlank() }
            .groupBy { it.lessonNumber!! }
            .map { (n, list) ->
                val time = list.groupingBy { it.startTime!!.trim() }.eachCount()
                    .entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .first().key
                // Окончание — самое частое среди уроков с этим началом
                val end = list.filter { it.startTime!!.trim() == time }.mapNotNull { it.endTime?.trim()?.ifEmpty { null } }
                    .groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                    .firstOrNull()?.key
                TimetableBell(n, time, end)
            }
            .sortedBy { it.number }

    /** Неделя без единого урока — расписание ещё не загружали. */
    fun isEmpty(days: List<TimetableDay>): Boolean = days.all { it.lessons.isEmpty() }

    private fun merge(lessons: List<DiaryEntry>): List<TimetableLesson> {
        val out = ArrayList<TimetableLesson>()
        val seen = HashMap<String, Int>()
        for (e in lessons) {
            val key = e.lessonNumber?.let { "$it|${e.subjectName.lowercase()}" }
            val idx = key?.let { seen[it] }
            if (idx != null) {
                val old = out[idx]
                out[idx] = old.copy(
                    startTime = old.startTime ?: e.startTime,
                    homework = old.homework.ifBlank { e.text },
                    mark = old.mark ?: e.mark,
                    endTime = old.endTime ?: e.endTime,
                    room = old.room ?: e.room,
                )
            } else {
                key?.let { seen[it] = out.size }
                out += TimetableLesson(e.lessonNumber, e.startTime, e.subjectName, e.text, e.mark, e.endTime, e.room)
            }
        }
        return out
    }

    /**
     * Расписание уроков класса «как в e-schools» (по дням недели, без дат): уроки последней загруженной
     * недели, не позже недели [todayIso]. [Pair.first] — понедельник этой недели; null — уроков не загружено.
     */
    fun classWeek(entries: List<DiaryEntry>, todayIso: String): Pair<String, List<TimetableDay>>? {
        val lessons = entries.filter(::isLesson)
        if (lessons.isEmpty()) return null
        val todayMonday = DiaryWeeks.mondayOf(todayIso)
        val mondays = lessons.mapNotNull { runCatching { DiaryWeeks.mondayOf(it.date) }.getOrNull() }.distinct().sorted()
        val monday = mondays.lastOrNull { it <= todayMonday } ?: mondays.first()
        val days = week(lessons, monday).filter { it.dayOfWeek != DayOfWeek.SUNDAY && (it.dayOfWeek != DayOfWeek.SATURDAY || it.lessons.isNotEmpty()) }
        return monday to days
    }

    /** «Список всех учебных предметов»: названия из загруженных уроков, по алфавиту, без повторов. */
    fun subjects(entries: List<DiaryEntry>): List<String> =
        entries.filter(::isLesson).map { it.subjectName.trim() }.filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }.sortedBy { it.lowercase() }
}
