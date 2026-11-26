package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject
import org.junit.Assert.assertEquals
import org.junit.Test

class SubjectNamesAndDaysTest {
    @Test
    fun subjects() {
        val cases = mapOf(
            "Математика" to Subject.MATH, "Матэматыка" to Subject.MATH, "Мат." to Subject.MATH, "МАТЕМАТИКА" to Subject.MATH,
            "Русский язык" to Subject.RUSSIAN, "Рус. яз." to Subject.RUSSIAN, "Руская мова" to Subject.RUSSIAN,
            "Белорусский язык" to Subject.BELARUSIAN, "Беларуская мова" to Subject.BELARUSIAN, "Бел. мова" to Subject.BELARUSIAN,
            "Литературное чтение" to Subject.READING, "Чтение" to Subject.READING, "Літаратурнае чытанне" to Subject.READING,
            "Человек и мир" to Subject.OTHER, "Англ. яз." to Subject.OTHER, "Музыка" to Subject.OTHER, "" to Subject.OTHER,
        )
        for ((name, subject) in cases) assertEquals(name, subject, SubjectNames.match(name))
    }

    @Test
    fun nextSchoolDaySkipsWeekend() {
        assertEquals("2026-10-12", SchoolDays.nextSchoolDay("2026-10-11")) // вс -> пн
        assertEquals("2026-10-13", SchoolDays.nextSchoolDay("2026-10-12")) // пн -> вт
        assertEquals("2026-10-12", SchoolDays.nextSchoolDay("2026-10-09")) // пт -> пн
        assertEquals("2026-10-12", SchoolDays.nextSchoolDay("2026-10-10")) // сб -> пн
        assertEquals("2027-01-01", SchoolDays.nextSchoolDay("2026-12-31")) // через Новый год
    }
}
