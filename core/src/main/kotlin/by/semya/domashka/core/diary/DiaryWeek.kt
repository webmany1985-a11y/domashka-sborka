package by.semya.domashka.core.diary

import java.time.DayOfWeek
import java.time.LocalDate

// Каркас задачи 2026-10-21-domashka-dva-uchenika (arhitektura). Экран недели — interfeys:
// он показывает DiaryWeek как есть и сам ничего не группирует и не сортирует.

/** День в сетке дневника: дата ISO, день недели и строки уроков по порядку. */
data class DiaryDay(
    val date: String,
    val dayOfWeek: DayOfWeek,
    /** Записи дня: по номеру урока (без номера — в конце), затем по времени начала, затем по времени создания. */
    val lessons: List<DiaryEntry>,
)

/** Неделя дневника «как на schools.by»: [monday] — понедельник ISO, [days] — пн…сб (и вс, если на него есть записи). */
data class DiaryWeek(val monday: String, val days: List<DiaryDay>) {
    /** Понедельник предыдущей / следующей недели — для листания. */
    val previousMonday: String get() = LocalDate.parse(monday).minusWeeks(1).toString()
    val nextMonday: String get() = LocalDate.parse(monday).plusWeeks(1).toString()
}

object DiaryWeeks {
    /** Понедельник недели, в которую входит [dateIso]. @throws java.time.format.DateTimeParseException */
    fun mondayOf(dateIso: String): String =
        LocalDate.parse(dateIso).with(DayOfWeek.MONDAY).toString()

    /**
     * Неделя, содержащая [anyDayIso], из записей одного ученика. Записи других недель отбрасываются.
     * Дни пн–сб есть всегда (пустой день — пустой список); воскресенье — только если на него есть записи,
     * чтобы вписанное на воскресенье не пропадало с экрана. Записи с датой не в формате ISO пропускаются.
     */
    fun build(entries: List<DiaryEntry>, anyDayIso: String): DiaryWeek {
        val monday = LocalDate.parse(anyDayIso).with(DayOfWeek.MONDAY)
        val byDate = entries.groupBy { it.date }
        val order = compareBy<DiaryEntry, Int?>(nullsLast()) { it.lessonNumber }
            .thenBy(nullsLast()) { it.startTime }
            .thenBy { it.createdAt }
        val days = (0L..6L).mapNotNull { offset ->
            val day = monday.plusDays(offset)
            val lessons = byDate[day.toString()].orEmpty().sortedWith(order)
            if (day.dayOfWeek == DayOfWeek.SUNDAY && lessons.isEmpty()) null
            else DiaryDay(day.toString(), day.dayOfWeek, lessons)
        }
        return DiaryWeek(monday.toString(), days)
    }
}
