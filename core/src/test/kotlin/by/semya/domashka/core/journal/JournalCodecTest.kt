package by.semya.domashka.core.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class JournalCodecTest {
    @Test
    fun roundTripKeepsEveryField() {
        val list = listOf(
            entry(1),
            entry(2, kind = JournalKind.ERROR, response = null, error = "Нет сети").copy(model = null, durationMs = null, inputTokens = null, outputTokens = null),
            entry(3, kind = JournalKind.CHAT_TURN, request = "Строка 1\nСтрока 2 «кавычки» \"двойные\" \\ слэш"),
        )
        assertEquals(list, JournalCodec.decode(JournalCodec.encode(list)))
    }

    @Test
    fun fileHasVersionAtRoot() {
        assertTrue(JournalCodec.encode(emptyList()).startsWith("""{"version":1,"entries":"""))
    }

    @Test
    fun unknownFieldsAndMissingOptionalsAreTolerated() {
        val text = """{"version":7,"future":{"a":1},"entries":[
            {"id":"x","at":5,"kind":"LESSON_EVENT","operation":"Занятие","новоеПоле":true}]}"""
        val e = JournalCodec.decode(text).single()
        assertEquals("x", e.id)
        assertEquals(JournalKind.LESSON_EVENT, e.kind)
        assertEquals("", e.request)
        assertEquals(null, e.response)
    }

    @Test
    fun brokenFileThrowsJournalFormatException() {
        for (bad in listOf("", "не json", """{"version":1,"entries":[{"id":1}]}""", "[1,2", """{"entries":"x"}""")) {
            try {
                JournalCodec.decode(bad)
                fail("ожидалось исключение для «$bad»")
            } catch (e: JournalFormatException) {
                // ожидаемо
            }
        }
    }
}
