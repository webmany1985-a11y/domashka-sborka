package by.semya.domashka.core.diary

import by.semya.domashka.core.diary.Course.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseNamesTest {
    @Test fun diarySubjectsOfEighthGrade() {
        // Названия предметов 8 «В» из журнала с телефона 22.10.2026
        val expected = mapOf(
            "Математика" to MATH, "Физическая культура и здоровье" to PE, "Английский язык" to ENGLISH,
            "Химия" to CHEMISTRY, "Физика" to PHYSICS, "Русский язык" to RUSSIAN, "География" to GEOGRAPHY,
            "Биология" to BIOLOGY, "Беларуская мова" to BELARUSIAN,
            "Беларуская літаратура (літаратурнае чытанне)" to BELARUSIAN_LIT,
            "Трудовое обучение" to LABOR, "Русская литература (литературное чтение)" to RUSSIAN_LIT,
            "История Беларуси" to HISTORY_BELARUS, "Всемирная история" to HISTORY_WORLD,
            "Искусство (отечественная и мировая художественная культура)" to ART, "Информатика" to INFORMATICS,
        )
        expected.forEach { (name, course) -> assertEquals(name, course, CourseNames.of(name)) }
    }

    @Test fun textbookTitles() {
        assertEquals(BELARUSIAN, CourseNames.of("Беларуская мова: вучэбны дапаможнік для 8 класа ўстаноў агульнай сярэдняй адукацыі з рускай мовай навучання"))
        assertEquals(CHEMISTRY, CourseNames.of("Химия: учебное пособие для 8 класса учреждений общего среднего образования с русским языком обучения"))
        assertEquals(BELARUSIAN_LIT, CourseNames.of("Беларуская літаратура. 8 клас"))
        assertEquals(RUSSIAN_LIT, CourseNames.of("Русская литература. 8 класс"))
        assertEquals(HISTORY_WORLD, CourseNames.of("Всемирная история Нового времени, конец XV – XVII в. 8 класс"))
        assertEquals(HISTORY_BELARUS, CourseNames.of("История Беларуси, конец XV – XVII в. 8 класс"))
        assertEquals(HISTORY_BELARUS, CourseNames.of("Гісторыя Беларусі. 8 клас"))
        assertEquals(ALGEBRA, CourseNames.of("Алгебра. 8 класс"))
        assertEquals(GEOMETRY, CourseNames.of("Геометрия. 8 класс"))
        assertEquals(ENGLISH, CourseNames.of("Англійская мова. 8 клас"))
        assertEquals(RUSSIAN_LIT, CourseNames.of("Литературное чтение. 2 класс"))
        assertEquals(BELARUSIAN_LIT, CourseNames.of("Літаратурнае чытанне. 2 клас"))
        assertEquals(MAN_AND_WORLD, CourseNames.of("Человек и мир. 2 класс"))
    }

    @Test fun mathLessonFitsAlgebraAndGeometry() {
        assertTrue(CourseNames.fits(MATH, ALGEBRA))
        assertTrue(CourseNames.fits(MATH, GEOMETRY))
        assertFalse(CourseNames.fits(ALGEBRA, GEOMETRY))
        assertFalse(CourseNames.fits(RUSSIAN_LIT, BELARUSIAN_LIT))
    }
}
