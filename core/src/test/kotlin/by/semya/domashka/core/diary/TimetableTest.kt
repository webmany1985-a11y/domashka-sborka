package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimetableTest {
    private var n = 0L
    private fun e(date: String, num: Int?, time: String?, subj: String, text: String = "", mark: String? = null, source: DiarySource = DiarySource.SCHOOLS_BY) =
        DiaryEntry(
            id = "e${n++}", date = date, subject = SubjectNames.match(subj), subjectName = subj, text = text,
            source = source, createdAt = n, lessonNumber = num, startTime = time, mark = mark,
        )

    @Test fun weekKeepsOnlyLessonsAndOrdersThem() {
        val entries = listOf(
            e("2026-10-20", 2, "09:00", "Русский язык", "упр. 5"),
            e("2026-10-20", 1, "08:00", "Математика"),
            e("2026-10-20", null, null, "Математика", "вписано вручную", source = DiarySource.MANUAL),
            e("2026-10-21", 1, "08:00", "Чтение", "с. 12"),
        )
        val week = Timetable.week(entries, "2026-10-21")
        assertEquals(6, week.size)
        val tue = week.first { it.date == "2026-10-20" }
        assertEquals(listOf("Математика", "Русский язык"), tue.lessons.map { it.subject })
        assertEquals("упр. 5", tue.lessons[1].homework)
        assertTrue(week.first { it.date == "2026-10-19" }.lessons.isEmpty())
    }

    @Test fun sameLessonIsMerged() {
        val entries = listOf(
            e("2026-10-20", 1, "08:00", "Математика"),
            e("2026-10-20", 1, null, "Математика", "№ 3", mark = "9", source = DiarySource.MANUAL),
        )
        val l = Timetable.day(entries, "2026-10-20").lessons.single()
        assertEquals("08:00", l.startTime)
        assertEquals("№ 3", l.homework)
        assertEquals("9", l.mark)
    }

    @Test fun bellsUseMostFrequentStart() {
        val entries = listOf(
            e("2026-10-19", 1, "08:00", "Математика"), e("2026-10-20", 1, "08:00", "Чтение"),
            e("2026-10-21", 1, "08:30", "Русский язык"), e("2026-10-19", 2, "09:00", "Чтение"),
            e("2026-10-19", null, "12:00", "Музыка"),
        )
        assertEquals(listOf(TimetableBell(1, "08:00"), TimetableBell(2, "09:00")), Timetable.bells(entries))
    }

    @Test fun emptyWhenNothingLoaded() {
        assertTrue(Timetable.isEmpty(Timetable.week(listOf(e("2026-10-20", null, null, "Математика", "x", source = DiarySource.MANUAL)), "2026-10-20")))
        assertEquals(Subject.MATH, SubjectNames.match("Математика"))
    }
}

class TimetableClassWeekTest {
    private var n = 0L
    private fun e(date: String, num: Int, subj: String) = DiaryEntry(
        "e${n++}", date, SubjectNames.match(subj), subj, "", source = DiarySource.SCHOOLS_BY, createdAt = n, lessonNumber = num, startTime = "08:00",
    )

    @Test fun lastLoadedWeekNotAfterToday() {
        val entries = listOf(e("2026-10-12", 1, "Химия"), e("2026-10-19", 1, "Биология"), e("2026-10-20", 1, "Беларуская мова"), e("2026-11-16", 1, "Физика"))
        val (monday, days) = Timetable.classWeek(entries, "2026-10-22")!!
        assertEquals("2026-10-19", monday)
        assertEquals(5, days.size) // пн–пт, субботы без уроков нет
        assertEquals("Биология", days[0].lessons.single().subject)
        assertEquals(listOf("Беларуская мова", "Биология", "Физика", "Химия"), Timetable.subjects(entries))
    }

    @Test fun endTimeAndRoomReachTimetableAndBells() {
        val e = DiaryEntry(
            id = "a", date = "2026-10-27", subject = by.semya.domashka.core.homework.Subject.OTHER, subjectName = "Биология",
            text = "", source = DiarySource.SCHOOLS_BY, createdAt = 1, lessonNumber = 1, startTime = "08:00",
            endTime = "08:45", room = "каб. 101",
        )
        val l = Timetable.day(listOf(e), "2026-10-27").lessons.single()
        assertEquals("08:45", l.endTime)
        assertEquals("каб. 101", l.room)
        assertEquals(TimetableBell(1, "08:00", "08:45"), Timetable.bells(listOf(e)).single())
    }
}
