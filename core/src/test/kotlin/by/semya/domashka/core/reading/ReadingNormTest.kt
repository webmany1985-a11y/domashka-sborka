package by.semya.domashka.core.reading

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingNormTest {
    @Test fun onlyLiteratureAndSecondGrade() {
        for (s in listOf("Литературное чтение", "Русская литература", "Беларуская літаратура (літаратурнае чытанне)", "Літаратурнае чытанне"))
            assertTrue(s, ReadingNorm.applies(s, 2))
        assertFalse(ReadingNorm.applies("Литературное чтение", 3))
        assertFalse(ReadingNorm.applies("Литературное чтение", null))
        assertFalse(ReadingNorm.applies("Математика", 2))
        assertFalse(ReadingNorm.applies("Русский язык", 2))
    }

    @Test fun normByHalfYearAndVerdict() {
        val oct = LocalDate.of(2026, 10, 29)
        val mar = LocalDate.of(2027, 3, 1)
        assertEquals(ReadingNorm.Range(40, 50), ReadingNorm.forDate(oct))
        assertEquals(ReadingNorm.Range(50, 60), ReadingNorm.forDate(mar))
        assertEquals(ReadingNorm.Verdict.BELOW, ReadingNorm.verdict(39, ReadingNorm.forDate(oct)))
        assertEquals(ReadingNorm.Verdict.IN, ReadingNorm.verdict(50, ReadingNorm.forDate(oct)))
        assertEquals(ReadingNorm.Verdict.ABOVE, ReadingNorm.verdict(52, ReadingNorm.forDate(oct)))
        assertEquals("52 слова в минуту · норма 2 класса, 1 полугодие — 40–50 · 🌟 выше нормы",
            ReadingNorm.describe(52, oct, ReadingNorm.forDate(oct)))
        assertEquals("слово", ReadingNorm.wordsWord(41)); assertEquals("слов", ReadingNorm.wordsWord(11)); assertEquals("слов", ReadingNorm.wordsWord(45))
    }

    @Test fun parentEditsNorm() {
        assertEquals(ReadingNorm.Range(45, 55), ReadingNorm.parse("45–55"))
        assertEquals(ReadingNorm.Range(45, 55), ReadingNorm.parse(" 45 55 "))
        assertNull(ReadingNorm.parse("55-45"))
        assertNull(ReadingNorm.parse("сорок"))
    }

    @Test fun liveProgressFollowsReader() {
        val text = "Наступила осень. Листья на деревьях стали жёлтыми."
        assertEquals(ReadingNorm.Live(0, 0), ReadingNorm.live(text, emptyList(), 1000))
        val l = ReadingNorm.live(text, listOf("наступила осень листья на"), 6_000)
        assertEquals(4, l.reached)
        assertEquals(40, l.wpm) // 4 слова за 6 с
        // подсветка доходит до конца «на»
        assertEquals(text.indexOf("на ") + 2, l.reachedEnd)
    }

    @Test fun endOfSkipsWordsNotInText() {
        assertEquals(9, ReadingNorm.endOf("Мама мыла раму", listOf("мама", "прыгожыя", "мыла")))
    }
}
