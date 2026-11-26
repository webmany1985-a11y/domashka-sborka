package by.semya.domashka.core.auto

import by.semya.domashka.core.Language
import by.semya.domashka.core.catalog.TeachingLanguage
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.homework.Subject
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoTextbooksTest {
    private fun e(id: String, title: String, year: Int, grade: Int = 8, authors: String = "А") =
        TextbookEntry(id, title, authors, year, grade, "Русский", Language.RU)

    @Test fun picksNewestEditionWithAllPartsPerSubject() {
        val names = listOf("Математика", "Беларуская літаратура (літаратурнае чытанне)", "Физическая культура и здоровье", "История Беларуси")
        val catalog = listOf(
            e("al18", "Алгебра. 8 класс", 2018), e("al22", "Алгебра. 8 класс", 2022),
            e("ge22", "Геометрия. 8 класс", 2022),
            e("bl1", "Беларуская літаратура. 8 клас. Частка 1", 2023, authors = "Б"), e("bl2", "Беларуская літаратура. 8 клас. Частка 2", 2023, authors = "Б"),
            e("rl", "Русская литература. 8 класс", 2023),
            e("hb", "История Беларуси. 8 класс", 2021), e("wh", "Всемирная история. 8 класс", 2021),
            e("al7", "Алгебра. 7 класс", 2023, grade = 7),
        )
        val got = AutoTextbooks.pick(AutoTextbooks.courses(names), 8, catalog, have = setOf("hb")).map { it.id }.toSet()
        assertEquals(setOf("al22", "ge22", "bl1", "bl2"), got)
    }

    @Test fun schoolLanguageByDiaryNames() {
        assertEquals(TeachingLanguage.RU, AutoTextbooks.schoolLanguage(listOf("Математика", "Беларуская мова", "Физика")))
        assertEquals(TeachingLanguage.BE, AutoTextbooks.schoolLanguage(listOf("Матэматыка", "Фізіка", "Хімія", "Беларуская мова")))
    }

    @Test fun diaryChanges() {
        fun d(date: String, subj: String, n: Int, text: String = "", mark: String? = null) =
            DiaryEntry("$date$n$text$mark", date, Subject.OTHER, subj, text, null, null, DiarySource.SCHOOLS_BY, 1L, lessonNumber = n, mark = mark)
        val before = listOf(d("2026-10-22", "Физика", 1, "§5"), d("2026-10-20", "Химия", 2))
        val after = listOf(
            d("2026-10-22", "Физика", 1, "§5"), // без изменений
            d("2026-10-20", "Химия", 2, mark = "8"), // новая отметка
            d("2026-10-23", "Биология", 3, "§7"), // новое задание
            d("2026-10-19", "Алгебра", 1, "старое"), // прошлое задание — без уведомления
        )
        val ch = DiaryChanges.between(before, after, "2026-10-22")
        assertEquals(
            listOf(DiaryChanges.Change(DiaryChanges.Kind.MARK, "Химия", "8", "2026-10-20"), DiaryChanges.Change(DiaryChanges.Kind.HOMEWORK, "Биология", "§7", "2026-10-23")),
            ch,
        )
    }
}
