package by.semya.domashka.core.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfBookBuilderTest {
    private fun textPage(n: Int) =
        "Страница номер $n рассказывает о том, как Миша шёл в школу.\nОн нёс портфель и громко пел песню.\n$n"

    @Test
    fun scanPagesBecomePdfPageFragmentsInOrder() {
        val pages = listOf(textPage(1), "", textPage(3), "  \n ", "12")
        val chapters = PdfBookBuilder.build(pages)
        assertEquals(1, chapters.size)
        assertEquals("Страницы 1–5", chapters[0].title)
        val f = chapters[0].fragments
        assertEquals(listOf(null, 1, null, 3, 4), f.map { it.pdfPage })
        assertTrue(f[0].text.contains("Страница номер 1"))
        assertEquals("", f[1].text)
        assertTrue(f[2].text.contains("Страница номер 3"))
        assertEquals("", f[3].text)
        assertEquals("", f[4].text) // номер страницы без букв — не текстовый слой
        assertFalse("номер страницы не попадает в текст", f[0].text.lines().last() == "1")
    }

    @Test
    fun pagesAreGroupedByTen() {
        val chapters = PdfBookBuilder.build(List(12) { textPage(it + 1) })
        assertEquals(listOf("Страницы 1–10", "Страницы 11–12"), chapters.map { it.title })
        assertEquals(listOf("Страница 1").size, PdfBookBuilder.build(listOf(textPage(1))).size)
        assertEquals("Страница 1", PdfBookBuilder.build(listOf(textPage(1)))[0].title)
    }

    @Test
    fun hyphenationAndWrappedLinesAreJoined() {
        val p = PdfBookBuilder.paragraphs(
            "Это длинная строка текста с пере-\nносом слова и ещё словами в конце.\n\nНовый абзац после пустой строки.\n— Реплика с тире.",
        )
        assertEquals(
            listOf(
                "Это длинная строка текста с переносом слова и ещё словами в конце.",
                "Новый абзац после пустой строки.",
                "— Реплика с тире.",
            ),
            p,
        )
    }

    @Test
    fun shortLineEndingSentenceEndsParagraph() {
        val p = PdfBookBuilder.paragraphs(
            "Очень длинная первая строка абзаца, которая тянется почти до края страницы и ещё дальше.\nКороткий конец.\nНачало нового абзаца без пустой строки.",
        )
        assertEquals(2, p.size)
        assertTrue(p[0].endsWith("Короткий конец."))
    }

    @Test
    fun emptyDocumentGivesNoChapters() {
        assertEquals(emptyList<BookChapter>(), PdfBookBuilder.build(emptyList()))
    }

    @Test
    fun unfinishedSentenceMovesToNextChapterNotCutBetweenChapters() {
        val pages = MutableList(12) { textPage(it + 1) }
        // страница 10 (индекс 9) обрывается на середине предложения, страница 11 продолжает его
        pages[9] = "Конец десятой страницы. Миша шёл по лесу и вдруг увидел большую\nкрасивую"
        pages[10] = "полянку, на которой росли грибы.\nПосле этого он пошёл домой."
        val chapters = PdfBookBuilder.build(pages)
        assertEquals(listOf("Страницы 1–10", "Страницы 11–12"), chapters.map { it.title })
        val first = chapters[0].fragments.joinToString("\n") { it.text }
        val second = chapters[1].fragments.joinToString("\n") { it.text }
        assertTrue(first.endsWith("Конец десятой страницы."))
        assertFalse(first.contains("Миша шёл по лесу"))
        assertTrue(second.startsWith("Миша шёл по лесу и вдруг увидел большую красивую полянку, на которой росли грибы."))
    }

    @Test
    fun sentenceContinuedOnNextPageInsideChapterIsJoined() {
        val pages = listOf("Первая страница заканчивается на полуслове и продолжается\nдальше без точки", "на следующей странице, где она и кончается.\nНовый абзац.")
        val text = PdfBookBuilder.build(pages).single().fragments.joinToString("\n") { it.text }
        assertTrue(text.contains("без точки на следующей странице, где она и кончается."))
    }
}
