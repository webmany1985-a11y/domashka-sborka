package by.semya.domashka.core.journal

import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JournalExportTest {
    private val t0 = 1_791_000_000_000L // 2026-10-03 04:00:00 UTC

    @Test
    fun readableChronologicalText() {
        val entries = listOf(
            entry(2, at = t0 + 5_000, kind = JournalKind.ERROR, request = "Распознать страницу", response = null, error = "HTTP 429: лимит"),
            entry(1, at = t0, request = "Вопрос\nвторая строка", response = "Ответ"),
        )
        val text = JournalExport.text(entries, "Домашка 1.7, Android 13", t0 + 60_000, ZoneOffset.UTC)
        val lines = text.lines()
        assertEquals("Журнал «Домашки»: Домашка 1.7, Android 13", lines[0])
        assertTrue(lines[1].startsWith("Выгружено: 2026-10-03 04:01:00.000, записей: 2"))
        assertTrue("старые записи раньше новых", text.indexOf("Вопрос") < text.indexOf("HTTP 429"))
        assertTrue(text.contains("==== 2026-10-03 04:00:00.000 · Запрос к модели · Беседа"))
        assertTrue(text.contains("==== 2026-10-03 04:00:05.000 · Ошибка · Беседа"))
        assertTrue(text.contains("модель: google/gemma-4-26b-a4b-it:free; длительность: 1,2 с; токены: 10 → 20"))
        assertTrue(text.contains("Запрос:\n    Вопрос\n    вторая строка\n"))
        assertTrue(text.contains("Ответ:\n    Ответ\n"))
        assertTrue(text.contains("Ошибка:\n    HTTP 429: лимит\n"))
    }

    @Test
    fun secretsAreRedactedOnExportToo() {
        val leaked = entry(1, request = "Authorization: Bearer abcdef123456789")
        val text = JournalExport.text(listOf(leaked), "h", t0, ZoneOffset.UTC)
        assertFalse(text.contains("abcdef123456789"))
    }

    @Test
    fun emptyJournalStillHasHeader() {
        val text = JournalExport.text(emptyList(), "h", t0, ZoneOffset.UTC)
        assertTrue(text.contains("записей: 0"))
    }
}
