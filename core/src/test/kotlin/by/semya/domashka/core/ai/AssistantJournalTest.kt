package by.semya.domashka.core.ai

import by.semya.domashka.core.Language
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Критерии 8–9: каждое обращение к модели — запись в журнал; ключа в журнале нет никогда. */
class AssistantJournalTest {
    private val key = "sk-or-v1-TOPSECRETKEY123456"
    private val vision = cfg(model = "vision-model", key = key)
    private val chat = cfg(model = "chat-model", key = key)
    private val entries = mutableListOf<JournalEntry>()

    private fun ok(content: String) = HttpReply(
        200,
        """{"choices":[{"message":{"content":"$content"}}],"usage":{"prompt_tokens":11,"completion_tokens":7}}""",
    )

    private fun assistant(t: AiTransport, sink: JournalSink = JournalSink { entries += it }) =
        CloudHomeworkAssistant(t, journal = sink, pause = { }) { task ->
            if (task == AiTask.VISION) vision else chat
        }

    private fun everything() = entries.joinToString("\n") {
        "${it.operation}|${it.model}|${it.request}|${it.response}|${it.error}"
    }

    @Test
    fun `success writes one MODEL_REQUEST with russian operation model tokens and text`() = runBlocking {
        val t = FakeTransport(ok("Молодец, Иван!"))
        val ans = assistant(t).chat(
            listOf(ChatTurn(ChatTurn.Role.CHILD, "Почему небо синее?")), TaskContext(), "Иван", Language.RU,
        )
        assertEquals("Молодец, Иван!", ans)
        val e = entries.single()
        assertEquals(JournalKind.MODEL_REQUEST, e.kind)
        assertEquals("Беседа", e.operation)
        assertEquals("chat-model", e.model)
        assertEquals(11, e.inputTokens); assertEquals(7, e.outputTokens)
        assertNotNull(e.durationMs)
        assertTrue("Почему небо синее?" in e.request)
        assertTrue(e.request.startsWith("[система]"))
        assertEquals("Молодец, Иван!", e.response)
        assertNull(e.error)
    }

    @Test
    fun `photo is a marker with size and never base64`() = runBlocking {
        val bytes = ByteArray(3000) { 7 }
        val t = FakeTransport(ok("""{\"language\":\"ru\",\"text\":\"Мама мыла раму.\",\"questions\":[]}"""))
        assistant(t).recognizePage(PageImage(bytes))
        val e = entries.single()
        assertEquals("Распознать страницу", e.operation)
        assertEquals("vision-model", e.model)
        assertTrue(e.request, "[фото 3 КБ]" in e.request)
        assertFalse(java.util.Base64.getEncoder().encodeToString(bytes).take(40) in e.request)
        assertFalse("data:image" in e.request)
    }

    @Test
    fun `every attempt including retries is recorded`() = runBlocking {
        val t = FakeTransport(HttpReply(503, "overloaded"), ok("Верно!"))
        assistant(t).readingFeedback(
            by.semya.domashka.core.reading.ReadingResult(emptyList(), 1000L), "Иван", Language.RU,
        )
        assertEquals(2, entries.size)
        assertNotNull(entries[0].error); assertNull(entries[0].response)
        assertTrue("503" in entries[0].error!!)
        assertEquals("Верно!", entries[1].response)
        assertEquals("Отзыв о чтении", entries[1].operation)
    }

    @Test
    fun `final failure is recorded with error text`() = runBlocking {
        val t = FakeTransport(HttpReply(401, """{"error":{"message":"bad"}}"""))
        try {
            assistant(t).makeQuestions("Текст.", Language.RU, 3)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.AUTH, e.kind)
        }
        val e = entries.single()
        assertEquals("Вопросы по тексту", e.operation)
        assertTrue(e.error!!.contains("не приняла ключ"))
    }

    @Test
    fun `missing key is not a model request and writes nothing`() = runBlocking {
        val a = CloudHomeworkAssistant(FakeTransport(ok("x")), journal = { entries += it }) { null }
        try {
            a.makeQuestions("Текст.", Language.RU, 3)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.NO_KEY, e.kind)
        }
        assertTrue(entries.isEmpty())
    }

    @Test
    fun `key never reaches journal on success`() = runBlocking {
        assistant(FakeTransport(ok("Ответ."))).chat(
            listOf(ChatTurn(ChatTurn.Role.CHILD, "Привет")), TaskContext(), "Иван", Language.RU,
        )
        assertFalse(key in everything())
    }

    @Test
    fun `key echoed by service in error is cut from journal and from the exception`() = runBlocking {
        val leaky = HttpReply(400, """{"error":{"message":"Incorrect API key provided: $key. Bearer abcdefghijklmnop"}}""")
        try {
            assistant(FakeTransport(leaky)).chat(
                listOf(ChatTurn(ChatTurn.Role.CHILD, "Привет")), TaskContext(), "Иван", Language.RU,
            )
            fail()
        } catch (e: AiException) {
            assertFalse(e.message!!, key in e.message!!)
            assertFalse("abcdefghijklmnop" in e.message!!)
        }
        assertFalse(everything(), key in everything())
        assertFalse("abcdefghijklmnop" in everything())
        assertTrue(SecretScrubber.MASK in everything())
    }

    @Test
    fun `key typed by the child into the question is also cut`() = runBlocking {
        assistant(FakeTransport(ok("Ответ."))).chat(
            listOf(ChatTurn(ChatTurn.Role.CHILD, "вот мой ключ $key")), TaskContext(), "Иван", Language.RU,
        )
        assertFalse(key in everything())
    }

    @Test
    fun `failing journal does not break the answer`() = runBlocking {
        val a = assistant(FakeTransport(ok("Ответ.")), JournalSink { error("диск полон") })
        val ans = a.chat(listOf(ChatTurn(ChatTurn.Role.CHILD, "Привет")), TaskContext(), "Иван", Language.RU)
        assertEquals("Ответ.", ans)
    }

    @Test
    fun `usage sink and old call shape still work`() = runBlocking {
        val usage = mutableListOf<AiUsage>()
        val a = CloudHomeworkAssistant(FakeTransport(ok("Ответ.")), usageSink = { usage += it }) { chat }
        a.chat(listOf(ChatTurn(ChatTurn.Role.CHILD, "Привет")), TaskContext(), "Иван", Language.RU)
        assertEquals(1, usage.size)
    }

    @Test
    fun `chat journal keeps short system, last child turn and history note only`() = runBlocking {
        val history = listOf(
            ChatTurn(ChatTurn.Role.CHILD, "СТАРЫЙ_ВОПРОС_1"),
            ChatTurn(ChatTurn.Role.ASSISTANT, "СТАРЫЙ_ОТВЕТ_1"),
            ChatTurn(ChatTurn.Role.CHILD, "ПОСЛЕДНИЙ_ВОПРОС"),
        )
        val task = TaskContext(text = "Т".repeat(5000))
        val t = FakeTransport(ok("Ответ."))
        assistant(t).chat(history, task, "Иван", Language.RU)
        val e = entries.single()
        assertTrue("ПОСЛЕДНИЙ_ВОПРОС" in e.request)
        assertFalse("СТАРЫЙ_ВОПРОС_1" in e.request)
        assertFalse("СТАРЫЙ_ОТВЕТ_1" in e.request)
        assertTrue(e.request, "[ещё 2 реплик истории]" in e.request)
        assertTrue(e.request.length < 2_000)
        // В саму службу при этом уходит вся история
        assertTrue("СТАРЫЙ_ВОПРОС_1" in t.calls.single().body)
    }

    @Test
    fun `non chat operations keep full request`() = runBlocking {
        assistant(FakeTransport(ok("Ответ."))).readingFeedback(
            by.semya.domashka.core.reading.ReadingResult(emptyList(), 1000L), "Иван", Language.RU,
        )
        assertTrue("Напиши отзыв." in entries.single().request)
    }

    @Test
    fun `parent answer goes to vision model with page photo and task`() = runBlocking {
        val t = FakeTransport(ok("Упр. 3: 9."))
        val ans = assistant(t).parentAnswer("с. 57, упр. 3", PageImage(ByteArray(10) { 1 }, "image/jpeg"), "57")
        assertEquals("Упр. 3: 9.", ans)
        val e = entries.single()
        assertEquals("Ответ для родителя", e.operation)
        assertEquals("vision-model", e.model)
        assertTrue("с. 57, упр. 3" in e.request)
        assertTrue("РОДИТЕЛЮ" in e.request)
        assertTrue(t.calls.single().body.contains("image"))
    }
}
