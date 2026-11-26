package by.semya.domashka.core.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPageMapTest {
    // новая книга: у каждого отрывка страница PDF и печатный номер (обложка и форзац отрезаны, номера со сдвигом)
    @Test
    fun newTextbookMapsBothWays() {
        val map = PdfPageMap(
            listOf(
                BookChapter("A", listOf(BookFragment("т1", pdfPage = 3, pageLabel = "1"), BookFragment("т2", pdfPage = 4, pageLabel = "2"))),
                BookChapter("B", listOf(BookFragment("", pdfPage = 5, pageLabel = "3"))),
            ),
        )
        assertTrue(map.hasLabels)
        assertEquals(FragmentAddress(0, 1), map.fragmentOfPage(4))
        assertEquals(FragmentAddress(1, 0), map.fragmentOfPage(5))
        assertNull(map.fragmentOfPage(0))
        assertEquals(5, map.pageOfFragment(1, 0))
        assertEquals("2", map.labelOfPage(4))
        assertEquals(3, map.pageOfLabel(1))
        assertNull(map.pageOfLabel(99))
    }

    // книга, скачанная раньше: pdfPage только у страницы без текста, остальные — сдвигом от неё
    @Test
    fun oldTextbookUsesShiftFromScan() {
        val map = PdfPageMap(
            listOf(
                BookChapter("A", listOf(BookFragment("т", pageLabel = "5"), BookFragment("", pdfPage = 11, pageLabel = "6"), BookFragment("т", pageLabel = "7"))),
            ),
        )
        assertEquals(10, map.pageOfFragment(0, 0))
        assertEquals(12, map.pageOfFragment(0, 2))
        assertEquals(10, map.pageOfLabel(5))
        assertEquals("7", map.labelOfPage(12))
    }

    // обычный PDF без номеров: абзацы страницам не соответствуют, только сканы
    @Test
    fun plainPdfKnowsOnlyScans() {
        val map = PdfPageMap(listOf(BookChapter("A", listOf(BookFragment("абзац"), BookFragment("", pdfPage = 1), BookFragment("абзац")))))
        assertFalse(map.hasLabels)
        assertEquals(FragmentAddress(0, 1), map.fragmentOfPage(1))
        assertNull(map.fragmentOfPage(0))
        assertNull(map.labelOfPage(1))
    }

    // старая книга без единой страницы-скана: соответствия нет, без выдумок
    @Test
    fun oldTextbookWithoutAnchorHasNoMapping() {
        val map = PdfPageMap(listOf(BookChapter("A", listOf(BookFragment("т", pageLabel = "5")))))
        assertNull(map.pageOfLabel(5))
        assertNull(map.fragmentOfPage(0))
    }
}
