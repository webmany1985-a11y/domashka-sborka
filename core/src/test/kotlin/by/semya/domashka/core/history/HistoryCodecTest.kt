package by.semya.domashka.core.history

import by.semya.domashka.core.lesson.LessonRecord
import by.semya.domashka.core.lesson.QuestionOutcome
import by.semya.domashka.core.lesson.QuestionResult
import by.semya.domashka.core.lesson.QuestionSource
import by.semya.domashka.core.reading.ReadingResult
import by.semya.domashka.core.reading.WordMark
import by.semya.domashka.core.reading.WordStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Формат файла истории: то, что переживает обновление приложения. */
class HistoryCodecTest {

    private val sample = LessonRecord(
        id = "a1",
        startedAt = 1_791_000_000_000L,
        text = "Жили-были дед да баба.",
        language = by.semya.domashka.core.Language.BE,
        reading = ReadingResult(
            words = listOf(
                WordMark("Жили-были", WordStatus.READ),
                WordMark("дед", WordStatus.MISREAD, heard = "дет"),
                WordMark("да", WordStatus.SKIPPED),
                WordMark("баба", WordStatus.READ),
            ),
            durationMs = 6_000,
        ),
        feedback = "Молодец!",
        questionSource = QuestionSource.PAGE,
        questions = listOf(QuestionOutcome("Кто жил?", listOf("дед"), 1, QuestionResult.CORRECT_AFTER_HINT)),
    )

    @Test
    fun `запись и чтение без потерь`() {
        assertEquals(listOf(sample), HistoryCodec.decode(HistoryCodec.encode(listOf(sample))))
    }

    @Test
    fun `в файле есть версия, вычисляемая статистика не пишется`() {
        val text = HistoryCodec.encode(listOf(sample))
        assertTrue(text.startsWith("{\"version\":2"))
        assertTrue("wordsPerMinute" !in text)
    }

    @Test
    fun `файл от будущей сборки с лишними полями читается`() {
        val text = """{"version":2,"newField":1,"lessons":[{"id":"x","startedAt":5,"text":"т","extra":true}]}"""
        val r = HistoryCodec.decode(text).single()
        assertEquals("x", r.id)
        assertEquals(null, r.reading)
        assertEquals(emptyList<QuestionOutcome>(), r.questions)
    }

    @Test
    fun `повреждённый файл — понятная ошибка`() {
        for (bad in listOf("", "{", "[]", "{\"lessons\":5}")) {
            try {
                HistoryCodec.decode(bad)
                fail("ожидалась ошибка для: $bad")
            } catch (e: HistoryFormatException) {
                assertEquals("Файл истории повреждён", e.message)
            }
        }
    }

    @Test
    fun `статистика чтения из слов`() {
        val r = sample.reading!!
        assertEquals(2, r.readCount)
        assertEquals(1, r.skippedCount)
        assertEquals(1, r.misreadCount)
        assertEquals(30, r.wordsPerMinute) // 3 слова за 6 с
        assertEquals(0, ReadingResult(emptyList(), 0).wordsPerMinute)
    }
}
