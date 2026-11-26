package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Образцы составлены вручную (см. комментарии в файлах): живая разметка schools.by не проверена. */
class SchoolsByDiaryParserTest {
    private fun res(name: String) =
        javaClass.getResourceAsStream("/diary/$name")!!.readBytes().toString(Charsets.UTF_8)

    @Test
    fun weekWithClasses() {
        val d = SchoolsByDiaryParser.parse(res("schools-by-week-classes.html"), "2026-10-11")
        assertNotNull(d)
        assertEquals(
            listOf(
                DiaryDraft("2026-10-13", Subject.MATH, "Математика", "с. 34 упр. 5; выучить таблицу умножения", "34", "5"),
                DiaryDraft("2026-10-13", Subject.RUSSIAN, "Русский язык", "Стр.34, №3,4", "34", "3, 4"),
                DiaryDraft("2026-10-14", Subject.READING, "Литературное чтение", "читать «Репка», с.12-13", "12-13", null),
                DiaryDraft("2026-10-14", Subject.OTHER, "Англ. яз.", "Учить слова & перевод Урок 4", null, null),
            ),
            d,
        )
    }

    @Test
    fun plainTableBelarusianAndNewYear() {
        val d = SchoolsByDiaryParser.parse(res("schools-by-week-plain.html"), "2026-12-24")!!
        assertEquals(
            listOf(
                DiaryDraft("2026-12-26", Subject.MATH, "Матэматыка", "бач. 20 практ. 4", "20", "4"),
                DiaryDraft("2026-12-26", Subject.RUSSIAN, "Руская мова", "старонка трыццаць чатыры, практыкаванне пяць", "34", "5"),
                DiaryDraft("2026-12-26", Subject.BELARUSIAN, "Бел. мова", "правіла на с. 7", "7", null),
                DiaryDraft("2027-01-05", Subject.MATH, "Мат.", "с. 40, № 7", "40", "7"),
            ),
            d,
        )
    }

    @Test
    fun yearGoesBackAcrossNewYear() {
        val html = "<h3>Вторник, 30 декабря</h3><table><tr><td>Математика</td><td>с. 3</td></tr></table>"
        assertEquals("2025-12-30", SchoolsByDiaryParser.parse(html, "2026-01-02")!!.single().date)
    }

    @Test
    fun unknownMarkupGivesNull() {
        assertNull(SchoolsByDiaryParser.parse(res("not-a-diary.html"), "2026-10-11"))
        assertNull(SchoolsByDiaryParser.parse("", "2026-10-11"))
        // день есть, строк с предметом нет
        assertNull(SchoolsByDiaryParser.parse("<h3>Понедельник, 13 октября</h3><p>Каникулы</p>", "2026-10-11"))
    }

    @Test
    fun recognisedPageWithoutHomeworkIsEmptyNotNull() {
        val html = "<h3>Понедельник, 13 октября</h3><table><tr><td>Математика</td><td>нет</td></tr></table>"
        assertEquals(emptyList<DiaryDraft>(), SchoolsByDiaryParser.parse(html, "2026-10-11"))
    }

    @Test
    fun repeatedParseGivesSameDraftsSoMergeDoesNotDuplicate() {
        val a = SchoolsByDiaryParser.parse(res("schools-by-week-classes.html"), "2026-10-11")
        val b = SchoolsByDiaryParser.parse(res("schools-by-week-classes.html"), "2026-10-12")
        assertEquals(a, b)
    }
}
