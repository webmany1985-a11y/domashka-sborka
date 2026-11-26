package by.semya.domashka.core.diary

import by.semya.domashka.core.eschools.EschoolsSections
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.mesto.Mesto
import by.semya.domashka.core.mesto.Point
import by.semya.domashka.core.pupil.Pupil
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class JarvisRowsTest {
    private val mark = Pupil("p1", "Иван")
    private val today = LocalDate.parse("2026-10-30") // пятница

    private fun lesson(date: String, n: Int, name: String, start: String, end: String, mark: String? = null, cancelled: Boolean = false, sub: String? = null) =
        DiaryEntry(
            id = "$date-$n", date = date, subject = Subject.OTHER, subjectName = name, text = "", source = DiarySource.SCHOOLS_BY,
            createdAt = 0, lessonNumber = n, startTime = start, endTime = end, mark = mark, cancelled = cancelled, substitution = sub,
        )

    private fun col(row: Array<Any?>, name: String): Any? = row[JarvisContract.LESSON_COLUMNS.indexOf(name)]

    @Test
    fun lessonsWithOwnCancelledMarksAndHomework() {
        val entries = listOf(
            lesson("2026-10-30", 1, "Математика", "08:30", "09:15", mark = "9"),
            lesson("2026-10-30", 2, "Русский язык", "09:25", "10:10", cancelled = true),
            lesson("2026-10-30", 3, "Чтение", "10:25", "11:10", sub = "Ведёт другой учитель"),
            DiaryEntry("hw", "2026-10-30", Subject.MATH, "Математика", "с. 34, № 5", source = DiarySource.SCHOOLS_BY, createdAt = 0, lessonNumber = 1),
        )
        val plan = LessonPlan(extras = listOf(ExtraLesson("x", "Шахматы", "15:00", "15:45", weekday = 5, from = "2026-10-01")))
        val day = LessonRows.rows(mark, entries, plan, today).filter { it[0] == "2026-10-30" }
        assertEquals(listOf("Математика", "Русский язык", "Чтение", "Шахматы"), day.map { col(it, "predmet") })
        assertEquals("9", col(day[0], "otmetka"))
        assertEquals("с. 34, № 5", col(day[0], "zadanie"))
        assertEquals(1, col(day[1], "otmenen"))
        assertEquals("Ведёт другой учитель", col(day[2], "zamena"))
        assertEquals(1, col(day[3], "svoj"))
        assertEquals("15:45", col(day[3], "konec"))
        assertEquals("Иван", col(day[0], "uchenik"))
    }

    @Test
    fun futureWeekFromClassTemplatePastNot() {
        // Неделя 26–30 октября выгружена; следующая — нет: понедельник 2 ноября по шаблону, прошлый понедельник 19-го — нет
        val entries = listOf(lesson("2026-10-26", 1, "Математика", "08:30", "09:15"))
        val rows = LessonRows.rows(mark, entries, LessonPlan(), today)
        assertTrue(rows.any { it[0] == "2026-11-02" && col(it, "predmet") == "Математика" })
        assertTrue(rows.none { it[0] == "2026-10-19" })
        assertTrue(rows.any { it[0] == "2026-10-26" })
    }

    @Test
    fun finalsBySubjectAndPeriod() {
        val fin = """{"marks":{"s1":{"FIRST_QUARTER":{"mark":"8","kind":"SINGLE"}}}}"""
        val subjects = """[{"id":"s1","subject_title":"Физика","teacher":"Н. В. О."}]"""
        val saved = EschoolsSections.Saved(1, listOf(
            EschoolsSections.Part(EschoolsSections.Kind.FINAL, "/f", fin),
            EschoolsSections.Part(EschoolsSections.Kind.SUBJECTS, "/s", subjects),
        ))
        val rows = FinalRows.rows(mark, saved)
        assertEquals(1, rows.size)
        assertEquals(listOf("p1", "Иван", "Физика", "FIRST_QUARTER", "8"), rows[0].toList())
        assertTrue(FinalRows.rows(mark, null).isEmpty())
    }

    @Test
    fun sectionsAsReadableLinesEmptySkipped() {
        val saved = EschoolsSections.Saved(1, listOf(
            EschoolsSections.Part(EschoolsSections.Kind.PAYMENTS, "/b", """[{"title":"Питание","sum":"12.50"}]"""),
            EschoolsSections.Part(EschoolsSections.Kind.MEALS, "/m", "[]"),
        ))
        val rows = SectionRows.rows(mark, saved)
        assertTrue(rows.all { it[2] == "PAYMENTS" })
        assertTrue(rows.map { it[3] }.toString(), rows.any { it[3] == "Сумма: 12.50" })
    }

    @Test
    fun placeHomeAndDistance() {
        val home = Point(53.9, 27.56)
        val near = Mesto("Иван", 53.9005, 27.5601, acc = 20f, at = 1000, sentAt = 2000, battery = 40)
        val far = Mesto("Анна", 53.91, 27.56, at = 1000)
        val rows = PlaceRows.rows(listOf(near, far), home, null)
        val c = JarvisContract.PLACE_COLUMNS
        assertEquals(1, rows[0][c.indexOf("doma")])
        assertEquals(0, rows[1][c.indexOf("doma")])
        assertTrue((rows[1][c.indexOf("ot_doma")] as Long) in 1000L..1200L)
        assertEquals(null, rows[0][c.indexOf("u_shkoly")])
        assertEquals(40, rows[0][c.indexOf("zaryad")])
    }
}
