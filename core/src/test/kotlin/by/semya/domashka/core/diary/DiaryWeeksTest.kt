package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject
import java.time.DayOfWeek
import org.junit.Assert.assertEquals
import org.junit.Test

class DiaryWeeksTest {
    private fun e(id: String, date: String, n: Int? = null, time: String? = null, created: Long = 0) =
        DiaryEntry(id, date, Subject.MATH, "Математика", "задание $id", source = DiarySource.MANUAL, createdAt = created,
            lessonNumber = n, startTime = time)

    @Test fun weekMondayToSaturdayOrderedByLessonNumber() {
        val w = DiaryWeeks.build(
            listOf(
                e("c", "2026-10-21", n = 3), e("a", "2026-10-21", n = 1), e("m", "2026-10-21", created = 1),
                e("t", "2026-10-21", time = "08:00", created = 9), e("x", "2026-10-28", n = 1), e("sat", "2026-10-24"),
            ),
            "2026-10-22",
        )
        assertEquals("2026-10-19", w.monday)
        assertEquals((1..6).map { DayOfWeek.of(it) }, w.days.map { it.dayOfWeek })
        assertEquals(listOf("a", "c", "t", "m"), w.days[2].lessons.map { it.id })
        assertEquals(listOf("sat"), w.days[5].lessons.map { it.id })
        assertEquals(0, w.days[0].lessons.size)
        assertEquals("2026-10-12", w.previousMonday); assertEquals("2026-10-26", w.nextMonday)
    }

    @Test fun sundayShownOnlyWhenItHasEntries() {
        assertEquals(6, DiaryWeeks.build(emptyList(), "2026-10-25").days.size)
        val w = DiaryWeeks.build(listOf(e("s", "2026-10-25")), "2026-10-25")
        assertEquals(DayOfWeek.SUNDAY, w.days.last().dayOfWeek)
        assertEquals("2026-10-19", DiaryWeeks.mondayOf("2026-10-25"))
    }
}
