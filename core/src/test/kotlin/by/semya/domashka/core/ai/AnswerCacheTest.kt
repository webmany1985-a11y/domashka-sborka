package by.semya.domashka.core.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AnswerCacheTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    @Test fun sameTaskGivesSavedAnswerAfterRestart() = runBlocking {
        val file = tmp.newFile("answers.json")
        FileAnswerCache(file) { now }.put("book", 60, "§12, с. 55", "Ответ: 5 Н")
        // «перезапуск приложения» — новое хранилище над тем же файлом
        val again = FileAnswerCache(file) { now + 1000 }
        assertEquals("Ответ: 5 Н", again.get("book", 60, "§12, с. 55")?.answer)
        assertEquals("Ответ: 5 Н", again.get("book", 60, "  §12,   С. 55 ")?.answer)
    }

    @Test fun changedTaskOrPageIsNewQuestion() = runBlocking {
        val c = FileAnswerCache(tmp.newFile("a.json")) { now }
        c.put("book", 60, "§12, с. 55", "А")
        assertNull(c.get("book", 60, "§12, с. 55, упр. 3"))
        assertNull(c.get("book", 61, "§12, с. 55"))
        assertNull(c.get("other", 60, "§12, с. 55"))
    }

    @Test fun keptAtLeastSevenDaysThenExpires() = runBlocking {
        val file = tmp.newFile("a.json")
        FileAnswerCache(file) { now }.put("b", 1, "t", "A")
        assertNotNull(FileAnswerCache(file) { now + 7 * day }.get("b", 1, "t"))
        assertNotNull(FileAnswerCache(file) { now + 13 * day }.get("b", 1, "t"))
        assertNull(FileAnswerCache(file) { now + 15 * day }.get("b", 1, "t"))
    }

    @Test fun solveAgainReplacesAnswer() = runBlocking {
        val c = FileAnswerCache(tmp.newFile("a.json")) { now }
        c.put("b", 1, "t", "первое")
        c.put("b", 1, "t", "второе")
        assertEquals("второе", c.get("b", 1, "t")?.answer)
    }

    @Test fun brokenFileIsEmptyAndRewritten() = runBlocking {
        val file = tmp.newFile("a.json").apply { writeText("{не json") }
        val c = FileAnswerCache(file) { now }
        assertNull(c.get("b", 1, "t"))
        c.put("b", 1, "t", "A")
        assertEquals("A", c.get("b", 1, "t")?.answer)
    }

    @Test fun limitedNumberOfAnswers() = runBlocking {
        val c = FileAnswerCache(tmp.newFile("a.json")) { now++ }
        repeat(AnswerCache.MAX_ENTRIES + 5) { c.put("b", it, "t", "A$it") }
        assertNull(c.get("b", 0, "t"))
        assertEquals("A${AnswerCache.MAX_ENTRIES + 4}", c.get("b", AnswerCache.MAX_ENTRIES + 4, "t")?.answer)
    }
}
