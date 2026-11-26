package by.semya.domashka.core.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalPolicyTest {
    @Test
    fun keepsAtMostMaxEntriesDroppingOldest() {
        val all = (1..1200).map { entry(it) }
        val kept = JournalPolicy.trim(all)
        assertEquals(JournalPolicy.MAX_ENTRIES, kept.size)
        assertEquals("e201", kept.first().id)
        assertEquals("e1200", kept.last().id)
    }

    @Test
    fun keepsBytesUnderLimitDroppingOldest() {
        val big = "я".repeat(10_000) // 20 КБ в UTF-8
        val all = (1..200).map { entry(it, request = big, response = big) } // ~40 КБ каждая
        val kept = JournalPolicy.trim(all, maxBytes = 400_000)
        assertTrue(kept.size in 5..11)
        assertEquals("e200", kept.last().id)
        assertTrue(kept.sumOf(JournalPolicy::sizeOf) <= 400_000)
        // оставшиеся идут подряд, без дыр — удалено именно старое
        assertEquals(kept.map { it.id }, (200 - kept.size + 1..200).map { "e$it" })
    }

    @Test
    fun newestEntryAlwaysSurvivesEvenIfOverLimit() {
        val kept = JournalPolicy.trim(listOf(entry(1), entry(2, request = "x".repeat(50_000))), maxBytes = 1_000)
        assertEquals(listOf("e2"), kept.map { it.id })
    }

    @Test
    fun nothingDroppedWhenSmall() {
        val all = (1..10).map { entry(it) }
        assertEquals(all, JournalPolicy.trim(all))
    }

    @Test
    fun defaultLimitsFitTwoMegabytesWithTruncatedFields() {
        val huge = JournalPolicy.prepare(entry(1, request = "ж".repeat(500_000), response = "ф".repeat(500_000)))
        assertTrue(huge.request.length < 21_000)
        assertTrue(huge.request.contains("обрезано"))
        assertTrue(JournalPolicy.sizeOf(huge) < JournalPolicy.MAX_BYTES / 10)
    }

    @Test
    fun prepareRedactsEveryTextField() {
        val key = "sk-or-v1-" + "0123456789abcdef" + "0123456789abcdef"
        val raw = entry(
            1,
            request = "Authorization: Bearer $key",
            response = "ответ с ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3",
            error = "HTTP 401 для ключа $key и literal-secret-777",
        ).copy(operation = "Проверка $key", model = "model-$key")
        val p = JournalPolicy.prepare(raw, listOf("literal-secret-777"))
        val all = listOf(p.request, p.response, p.error, p.operation, p.model).joinToString("\n")
        assertFalse(all.contains(key))
        assertFalse(all.contains("ghp_A1b2"))
        assertFalse(all.contains("literal-secret-777"))
        assertEquals(raw.at, p.at)
        assertEquals(raw.inputTokens, p.inputTokens)
    }
}
