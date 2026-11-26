package by.semya.domashka.core.book

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FragmentSplitterTest {
    private val sentence = "Мама мыла раму и тихо пела песню." // 7 слов

    private fun paragraph(sentences: Int) = List(sentences) { "$sentence" }.joinToString(" ")

    private fun words(f: BookFragment) = FragmentSplitter.words(f.text)

    @Test
    fun shortChapterIsOneFragment() {
        val poem = listOf("Течёт река,\nШумит трава.", "Поёт в траве\nМаленький сверчок.")
        val result = FragmentSplitter.split(poem)
        assertEquals(1, result.size)
        assertTrue(result[0].text.contains("Течёт река,"))
    }

    @Test
    fun chapterUpToMaxWordsStaysWhole() {
        val result = FragmentSplitter.split(listOf(paragraph(14), paragraph(13))) // 98 + 91 = 189
        assertEquals(1, result.size)
    }

    @Test
    fun longChapterSplitsByParagraphsIntoReasonableFragments() {
        val paragraphs = List(12) { paragraph(12) } // по 84 слова, всего 1008
        val result = FragmentSplitter.split(paragraphs)
        assertTrue("отрывков: ${result.size}", result.size >= 5)
        for (f in result) {
            val w = words(f)
            assertTrue("слов в отрывке: $w", w in FragmentSplitter.MIN_WORDS..(FragmentSplitter.MAX_WORDS + 50))
            assertTrue(f.text.trim().endsWith("."))
        }
        // Ничего не потеряно и не дублировано
        assertEquals(1008, result.sumOf(::words))
        // Абзац не разрывается: каждый отрывок — целое число абзацев по 84 слова
        assertTrue(result.all { words(it) % 84 == 0 })
    }

    @Test
    fun hugeParagraphSplitsOnSentenceBoundariesOnly() {
        val result = FragmentSplitter.split(listOf(paragraph(90))) // 630 слов одним абзацем
        assertTrue(result.size >= 3)
        for (f in result) {
            assertTrue("слов: ${words(f)}", words(f) <= FragmentSplitter.MAX_WORDS)
            assertTrue(f.text.startsWith("Мама мыла"))
            assertTrue(f.text.endsWith("песню."))
        }
        assertEquals(630, result.sumOf(::words))
    }

    @Test
    fun oneGiantSentenceIsNeverBroken() {
        val giant = List(300) { "слово" }.joinToString(" ") + "."
        val result = FragmentSplitter.split(listOf(giant))
        assertEquals(1, result.size)
        assertEquals(giant, result[0].text)
    }

    @Test
    fun shortTailJoinsPreviousFragment() {
        // 130 слов + хвост 14 слов: хвост не остаётся отдельным отрывком из двух строк
        val result = FragmentSplitter.split(listOf(paragraph(19), paragraph(19), paragraph(2)))
        assertTrue(result.all { words(it) >= 14 })
        assertTrue(result.size <= 2)
        assertEquals(19 * 7 * 2 + 14, result.sumOf(::words))
    }

    @Test
    fun dialogueDashAndQuotesDoNotBreakSentenceSplitting() {
        val text = "— Куда ты идёшь? — спросила мышка. — За грибами, — ответил ёжик. «Хорошо!» — сказала она. " + paragraph(40)
        val result = FragmentSplitter.split(listOf(text))
        assertTrue(result.size >= 2)
        assertTrue(result[0].text.startsWith("— Куда ты идёшь?"))
        assertTrue(result.all { it.text.trim().last() in ".!?»" })
    }

    @Test
    fun emptyAndBlankParagraphsAreIgnored() {
        assertEquals(emptyList<BookFragment>(), FragmentSplitter.split(listOf("", "  ")))
        assertEquals(1, FragmentSplitter.split(listOf("", "Один абзац.", " ")).size)
    }
}
