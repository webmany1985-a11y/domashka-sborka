package by.semya.domashka.core.book

import by.semya.domashka.core.Language
import by.semya.domashka.core.homework.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TextbookMatchTest {
    private fun book(id: String, title: String, grade: Int? = null) =
        BookInfo(id, title, format = BookFormat.PDF, language = Language.RU, addedAt = 0, chapterCount = 1, grade = grade)

    @Test fun gradeFromTitleVariants() {
        assertEquals(2, TextbookMatch.gradeFromTitle("Математика. 2 класс. Часть 1"))
        assertEquals(2, TextbookMatch.gradeFromTitle("Русский язык: учебник для 2 класса"))
        assertEquals(3, TextbookMatch.gradeFromTitle("Беларуская мова, 3 клас"))
        assertEquals(4, TextbookMatch.gradeFromTitle("Человек и мир 4-й класс"))
        assertEquals(5, TextbookMatch.gradeFromTitle("Математика 5 кл."))
        assertNull(TextbookMatch.gradeFromTitle("Сказки народов мира"))
        assertNull(TextbookMatch.gradeFromTitle("Математика 2020"))
        assertNull(TextbookMatch.gradeFromTitle("Математика 12 класс"))
    }

    @Test fun pupilGradeFromClassName() {
        assertEquals(2, TextbookMatch.pupilGrade("2Б"))
        assertEquals(5, TextbookMatch.pupilGrade(" 5 «А»"))
        assertEquals(11, TextbookMatch.pupilGrade("11"))
        assertNull(TextbookMatch.pupilGrade(""))
        assertNull(TextbookMatch.pupilGrade("второй"))
    }

    @Test fun explicitGradeWinsOverTitle() {
        assertEquals(3, TextbookMatch.gradeOf(book("a", "Математика. 2 класс", grade = 3)))
        assertEquals(2, TextbookMatch.gradeOf(book("a", "Математика. 2 класс")))
    }

    @Test fun candidatesBySubjectAndGrade() {
        val books = listOf(
            book("m5", "Математика. 5 класс"),
            book("m2b", "Математика. 2 класс. Часть 2"),
            book("m2a", "Математика. 2 класс. Часть 1"),
            book("r2", "Русский язык. 2 класс"),
            book("mx", "Математика без класса"),
            book("cm", "Человек и мир. 2 класс"),
        )
        assertEquals(listOf("m2a", "m2b", "mx"), TextbookMatch.candidates(books, Subject.MATH, "Математика", 2).map { it.id })
        assertEquals(listOf("m5", "mx"), TextbookMatch.candidates(books, Subject.MATH, "Математика", 5).map { it.id })
        assertEquals(listOf("cm"), TextbookMatch.candidates(books, Subject.OTHER, "Человек и мир", 2).map { it.id })
        // учебник, по которому уже занимались, — первым
        assertEquals("m2b", TextbookMatch.candidates(books, Subject.MATH, "Математика", 2, "Математика. 2 класс. Часть 2").first().id)
        // класс ученика не известен — все учебники предмета
        assertEquals(4, TextbookMatch.candidates(books, Subject.MATH, "Математика", null).size)
    }

    @Test fun eighthGradeSubjectsGetTheirOwnTextbooks() {
        val books = listOf(
            book("rl", "Русская литература. 8 класс"), book("bl", "Беларуская літаратура. 8 клас"),
            book("wh", "Всемирная история. 8 класс"), book("hb", "История Беларуси. 8 класс"),
            book("al", "Алгебра. 8 класс"), book("ge", "Геометрия. 8 класс"),
            book("bm", "Беларуская мова. 8 клас з рускай мовай навучання"), book("ru", "Русский язык. 8 класс"),
        )
        fun pick(name: String) = TextbookMatch.candidates(books, by.semya.domashka.core.diary.SubjectNames.match(name), name, 8).map { it.id }
        assertEquals(listOf("rl"), pick("Русская литература (литературное чтение)"))
        assertEquals(listOf("bl"), pick("Беларуская літаратура (літаратурнае чытанне)"))
        assertEquals(listOf("hb"), pick("История Беларуси"))
        assertEquals(listOf("wh"), pick("Всемирная история"))
        assertEquals(listOf("al", "ge"), pick("Математика"))
        assertEquals(listOf("bm"), pick("Беларуская мова"))
        assertEquals(listOf("ru"), pick("Русский язык"))
        assertEquals(emptyList<String>(), pick("Химия"))
    }
}
