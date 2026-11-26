package by.semya.domashka.core.diary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class GradeBookTest {
    private var n = 0L
    private fun e(date: String, subj: String, mark: String?, lesson: Int? = 1) = DiaryEntry(
        "e${n++}", date, SubjectNames.match(subj), subj, "", source = DiarySource.SCHOOLS_BY, createdAt = n,
        lessonNumber = lesson, mark = mark,
    )

    private val entries = listOf(
        e("2026-09-10", "Математика", "9"),
        e("2026-10-01", "Математика", "7"),
        e("2026-10-01", "Математика", "7"), // дубль той же отметки урока
        e("2026-10-02", "Русский язык", "8"),
        e("2026-10-03", "Русский язык", "зач"),
        e("2026-11-12", "Математика", "10"),
        e("2026-11-13", "Математика", null),
        e("2027-02-01", "Русский язык", "6"),
        e("2026-06-01", "Математика", "5"), // прошлый учебный год
    )

    @Test fun quarterByMonth() {
        assertEquals(1, GradeBook.quarterOf(LocalDate.parse("2026-10-31")))
        assertEquals(2, GradeBook.quarterOf(LocalDate.parse("2026-12-24")))
        assertEquals(3, GradeBook.quarterOf(LocalDate.parse("2027-03-20")))
        assertEquals(4, GradeBook.quarterOf(LocalDate.parse("2027-05-31")))
        assertNull(GradeBook.quarterOf(LocalDate.parse("2027-07-01")))
        assertEquals(2026, GradeBook.schoolYearOf(LocalDate.parse("2027-02-01")))
    }

    @Test fun quarterPeriodPerSubjectAndOverall() {
        val q1 = GradeBook.period(entries, 2026, 1)
        assertEquals(listOf("Математика", "Русский язык"), q1.subjects.map { it.subject })
        val math = q1.subjects[0]
        assertEquals(listOf("9", "7"), math.marks.map { it.mark })
        assertEquals(8.0, math.average!!, 1e-9)
        val rus = q1.subjects[1]
        assertEquals(listOf("8", "зач"), rus.marks.map { it.mark })
        assertEquals(8.0, rus.average!!, 1e-9) // «зач» в среднюю не входит
        assertEquals(8.0, q1.average!!, 1e-9) // (9 + 7 + 8) / 3
    }

    @Test fun yearAndQuarterAverages() {
        val year = GradeBook.period(entries, 2026, null)
        assertEquals((9 + 7 + 8 + 10 + 6) / 5.0, year.average!!, 1e-9)
        assertEquals(listOf(8.0, 10.0, 6.0, null), GradeBook.quarterAverages(entries, 2026))
        assertEquals(8.0, GradeBook.averageOfQuarters(entries, 2026)!!, 1e-9)
        assertTrue(GradeBook.period(entries, 2026, 4).isEmpty)
    }

    @Test fun formatAndMondays() {
        assertEquals("8,57", GradeBook.format(60.0 / 7))
        assertEquals(
            listOf("2026-10-12", "2026-10-19"),
            GradeBook.mondays(LocalDate.parse("2026-10-14"), LocalDate.parse("2026-10-21")).map { it.toString() },
        )
        assertEquals(LocalDate.parse("2026-11-09"), GradeBook.quarterStart(2026, 2)) // по календарю e-schools
    }
}

class SchoolCalendarTest {
    @Test fun quartersOf2026ByCalendar() {
        assertEquals(1, GradeBook.quarterOf(LocalDate.parse("2026-10-31")))
        assertNull(GradeBook.quarterOf(LocalDate.parse("2026-11-05"))) // осенние каникулы
        assertEquals(2, GradeBook.quarterOf(LocalDate.parse("2026-11-09")))
        assertNull(GradeBook.quarterOf(LocalDate.parse("2027-01-05"))) // зимние
        assertEquals(3, GradeBook.quarterOf(LocalDate.parse("2027-03-20")))
        assertNull(GradeBook.quarterOf(LocalDate.parse("2027-03-25"))) // весенние
        assertEquals(4, GradeBook.quarterOf(LocalDate.parse("2027-03-29")))
        assertNull(GradeBook.quarterOf(LocalDate.parse("2027-03-29"), grade = 9)) // у 9 класса с 30.03
        assertNull(GradeBook.quarterOf(LocalDate.parse("2027-05-28"), grade = 11))
        assertEquals(LocalDate.parse("2027-01-11"), GradeBook.quarterStart(2026, 3))
        assertEquals(LocalDate.parse("2027-03-20"), GradeBook.quarterEnd(2026, 3))
        assertEquals(8, SchoolCalendar.Y2026.holidays[0].days)
        assertEquals(17, SchoolCalendar.Y2026.holidays[1].days)
        assertEquals(92, SchoolCalendar.Y2026.holidays[4].days)
    }

    @Test fun otherYearsByMonth() {
        assertEquals(2, GradeBook.quarterOf(LocalDate.parse("2027-11-05")))
        assertEquals(LocalDate.parse("2027-11-01"), GradeBook.quarterStart(2027, 2))
    }
}
