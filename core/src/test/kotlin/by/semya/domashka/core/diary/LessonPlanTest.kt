package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject
import java.time.LocalTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LessonPlanTest {
    private val day = "2026-10-29" // четверг
    private fun lesson(n: Int, subj: String, start: String, end: String? = null, text: String = "", id: String = "l$n") =
        DiaryEntry(id, day, Subject.OTHER, subj, text, source = DiarySource.SCHOOLS_BY, createdAt = 0, lessonNumber = n,
            startTime = start, endTime = end, schoolsText = text, schoolsDate = day)

    private val school = listOf(
        lesson(1, "Математика", "08:00", "08:45"),
        lesson(2, "Русский язык", "08:55", "09:40", text = "упр. 82"),
        lesson(3, "Музыка", "09:55"),
    )

    @Test fun extrasNumberedAfterSchoolAndSortedByTime() {
        val plan = LessonPlan()
            .withExtra(ExtraLesson("x1", "Шахматы", "14:00", "14:45", weekday = 4, from = "2026-10-01"))
            .withExtra(ExtraLesson("x2", "Факультатив по математике", "12:30", "13:15", date = day))
        val rows = DayLessons.build(day, school, plan)
        assertEquals(listOf("Математика", "Русский язык", "Музыка", "Факультатив по математике", "Шахматы"), rows.map { it.subjectName })
        assertEquals(listOf(1, 2, 3, 4, 5), rows.map { it.number })
        assertEquals("upr", rows[1].homework.single().text.let { if (it == "упр. 82") "upr" else it })
        // конец урока без времени конца — начало + 45 мин
        assertEquals("10:40", rows[2].end)
        assertEquals(LocalTime.of(14, 45), DayLessons.lastEnd(rows))
        // разовый — только в свой день, постоянный — каждый четверг с даты начала
        assertEquals(1, DayLessons.build("2026-11-05", emptyList(), plan).size)
        assertEquals("Шахматы", DayLessons.build("2026-11-05", emptyList(), plan).single().subjectName)
        assertTrue(DayLessons.build("2026-09-24", emptyList(), plan).isEmpty())
    }

    @Test fun timeFixOverridesSchoolTimeAndMovesOrder() {
        val plan = LessonPlan().withFix(TimeFix(day, 1, "Математика", "15:00", "15:45"))
        val rows = DayLessons.build(day, school, plan)
        assertEquals("Математика", rows.last().subjectName)
        assertTrue(rows.last().timeFixed)
        assertEquals(1, rows.last().number) // номер урока из e-schools сохраняется
        assertEquals(LocalTime.of(15, 45), DayLessons.lastEnd(rows))
        // повторная правка того же урока заменяет прежнюю
        val again = plan.withFix(TimeFix(day, 1, "математика", "13:00", "13:45"))
        assertEquals(1, again.fixes.size)
        assertEquals(LessonPlan(), again.withoutFix(day, 1, "Математика"))
    }

    @Test fun cancelledLessonDoesNotExtendDay() {
        val withLate = school + lesson(4, "Информатика", "13:00", "13:45").copy(cancelled = true)
        val rows = DayLessons.build(day, withLate, LessonPlan())
        assertTrue(rows.last().cancelled)
        assertEquals(LocalTime.of(10, 40), DayLessons.lastEnd(rows))
    }

    @Test fun reconcileMarksLessonsGoneFromSyncAndRestoresReturned() {
        fun draft(n: Int, subj: String, date: String = day) = DiaryDraft(date, Subject.OTHER, subj, "", lessonNumber = n, startTime = "08:00")
        // В выгрузке пропала «Музыка»
        val changed = LessonCancel.reconcile(school, listOf(draft(1, "Математика"), draft(2, "Русский язык")))
        assertEquals(listOf("l3"), changed.map { it.id })
        assertTrue(changed.single().cancelled)
        // Вернулась — снова не отменена
        val back = LessonCancel.reconcile(school.map { if (it.id == "l3") it.copy(cancelled = true) else it },
            listOf(draft(1, "Математика"), draft(2, "Русский язык"), draft(3, "Музыка")))
        assertFalse(back.single().cancelled)
        // День без уроков в выгрузке (каникулы, сбой) — не трогается
        assertTrue(LessonCancel.reconcile(school, listOf(draft(1, "Математика", "2026-10-30"))).isEmpty())
        // Вписанное вручную не отменяется
        val manual = school + DiaryEntry("m", day, Subject.OTHER, "Кружок", "", source = DiarySource.MANUAL, createdAt = 0, lessonNumber = 7)
        assertTrue(LessonCancel.reconcile(manual, listOf(draft(1, "Математика"), draft(2, "Русский язык"), draft(3, "Музыка"))).isEmpty())
    }

    @Test fun rightsAndTimes() {
        assertFalse(DayLessons.childMayEdit(2))
        assertFalse(DayLessons.childMayEdit(null))
        assertTrue(DayLessons.childMayEdit(3))
        assertNull(DayLessons.checkTimes("14:30", "15:15"))
        assertEquals("Конец урока должен быть позже начала.", DayLessons.checkTimes("15:00", "14:00"))
        assertTrue(DayLessons.checkTimes("25:00", "26:00")!!.startsWith("Начало"))
        assertEquals("8:05".let { DayLessons.time(it) }, LocalTime.of(8, 5))
    }

    @Test fun storeKeepsPlanInFile() = runBlocking {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        val f = java.io.File(dir, "lessons-p.json")
        FileLessonPlanStore(f).update { it.withExtra(ExtraLesson("x", "Кружок", "15:00", "16:00", weekday = 2, from = day)) }
        assertEquals("Кружок", FileLessonPlanStore(f).load().extras.single().subjectName)
        assertEquals(LessonPlan(), LessonPlan.decode("мусор"))
    }

    @Test fun everyWeekdayAgrees() {
        org.junit.Assert.assertEquals("каждый понедельник", DayLessons.every(1))
        org.junit.Assert.assertEquals("каждую среду", DayLessons.every(3))
        org.junit.Assert.assertEquals("каждое воскресенье", DayLessons.every(7))
    }

    @Test fun templateFillsWeekNotLoaded() {
        val tpl = listOf(TimetableDay("2026-10-22", java.time.DayOfWeek.THURSDAY, listOf(TimetableLesson(1, "08:00", "Математика", "", null, "08:45"))))
        val rows = DayLessons.build("2026-11-05", DayLessons.withTemplate("2026-11-05", emptyList(), tpl), LessonPlan())
        assertEquals(listOf("Математика"), rows.map { it.subjectName })
        assertEquals("08:45", rows[0].end)
    }

    // Сохранённый до сборки 77 конец раньше начала («11:05–08:45») — показывается начало + 45 мин
    @Test fun storedEndBeforeStartIgnored() {
        val rows = DayLessons.build(day, listOf(lesson(4, "Химия", "11:05", "08:45")), LessonPlan())
        assertEquals("11:50", rows.single().end)
    }
}
