package by.semya.domashka.core.ai

import by.semya.domashka.core.Language
import by.semya.domashka.core.reading.ReadingResult
import by.semya.domashka.core.reading.WordMark
import by.semya.domashka.core.reading.WordStatus
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

// Имена тестов с runBlocking — латиницей: лямбды получают имя класса-файла, а в облачной
// среде файловая система не принимает кириллицу в именах .class.
class CloudHomeworkAssistantTest {
    private val vision = cfg(model = "vision-model")
    private val chat = cfg(model = "chat-model")
    private val img = PageImage(byteArrayOf(9, 9))

    private fun ok(content: String) =
        HttpReply(200, """{"choices":[{"message":{"content":${Json.encodeToString(kotlinx.serialization.serializer<String>(), content)}}}],"usage":{"prompt_tokens":10,"completion_tokens":5}}""")

    private fun assistant(
        t: AiTransport,
        usage: MutableList<AiUsage> = mutableListOf(),
        pauses: MutableList<Long> = mutableListOf(),
    ) = CloudHomeworkAssistant(t, usageSink = { usage += it }, pause = { pauses += it }) { task ->
        if (task == AiTask.VISION) vision else chat
    }

    private fun model(c: FakeTransport.Call) = Json.parseToJsonElement(c.body).jsonObject["model"]!!.jsonPrimitive.content
    private fun maxTokens(c: FakeTransport.Call) = Json.parseToJsonElement(c.body).jsonObject["max_tokens"]!!.jsonPrimitive.content.toInt()

    @Test
    fun `photo uses VISION model and image part, page parsed, usage recorded`() = runBlocking {
        val t = FakeTransport(ok("""{"language":"ru","text":"Мама мыла раму.","questions":["Что мыла мама?"]}"""))
        val usage = mutableListOf<AiUsage>()
        val page = assistant(t, usage).recognizePage(img)
        assertEquals("Мама мыла раму.", page.text)
        assertEquals(listOf("Что мыла мама?"), page.questions)
        assertEquals("vision-model", model(t.calls[0]))
        assertTrue(t.calls[0].body.contains("data:image/jpeg;base64,CQk="))
        assertEquals(CloudHomeworkAssistant.MAX_TOKENS_PAGE, maxTokens(t.calls[0]))
        assertEquals("Bearer sk-test", t.calls[0].headers["Authorization"])
        assertEquals(listOf(AiUsage(AiOperation.RECOGNIZE_PAGE, "vision-model", 10, 5)), usage)
    }

    @Test
    fun `blank page text gives readable error`() = runBlocking {
        val t = FakeTransport(ok("""{"language":"ru","text":"","questions":[]}"""))
        try {
            assistant(t).recognizePage(img)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.FORMAT, e.kind)
            assertTrue(e.message!!.contains("Сфотографируйте"))
        }
    }

    @Test
    fun `other operations use CHAT model`() = runBlocking {
        val result = ReadingResult(listOf(WordMark("дом", WordStatus.READ)), 1000)
        val t = FakeTransport(
            ok("Молодец, Иван! Ты прочитал 30 слов в минуту. Так держать."),
            ok("""{"questions":["Кто это?","Что там?","Где это?","Когда?"]}"""),
            ok("""{"correct":false,"reply":"Загляни в начало."}"""),
            ok("Бобёры строят плотины."),
        )
        val a = assistant(t)
        assertEquals("Молодец, Иван! Так держать.", a.readingFeedback(result, "Иван", Language.RU))
        assertEquals(listOf("Кто это?", "Что там?", "Где это?"), a.makeQuestions("текст", Language.RU, 3))
        val v = a.checkAnswer("текст", "вопрос?", "не знаю", 0, Language.RU)
        assertEquals(AnswerVerdict(false, "Загляни в начало."), v)
        assertEquals(
            "Бобёры строят плотины.",
            a.chat(listOf(ChatTurn(ChatTurn.Role.CHILD, "кто строит плотины?")), TaskContext(), "Иван", Language.RU),
        )
        assertEquals(4, t.calls.size)
        t.calls.forEach { assertEquals("chat-model", model(it)) }
    }

    @Test
    fun `chat puts task and rule in system, child text in user message`() = runBlocking {
        val t = FakeTransport(ok("Давай подумаем вместе: о ком второй абзац?"))
        val task = TaskContext("Бобёр строил плотину.", listOf("Что строил бобёр?"))
        assistant(t).chat(
            listOf(ChatTurn(ChatTurn.Role.CHILD, "какой ответ на вопрос 1")),
            task, "Иван", Language.RU,
        )
        val msgs = Json.parseToJsonElement(t.calls[0].body).jsonObject["messages"]!!.jsonArray
        val system = msgs[0].jsonObject["content"]!!.jsonPrimitive.content
        assertTrue(system.contains("Бобёр строил плотину."))
        assertTrue(system.contains("не решать"))
        assertEquals("какой ответ на вопрос 1", msgs[1].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `история беседы - с реплики ребёнка, роли чередуются, хвост ограничен`() {
        val a = assistant(FakeTransport())
        val h = listOf(
            ChatTurn(ChatTurn.Role.ASSISTANT, "Привет!"),
            ChatTurn(ChatTurn.Role.CHILD, "а"),
            ChatTurn(ChatTurn.Role.CHILD, "б"),
            ChatTurn(ChatTurn.Role.ASSISTANT, "в"),
            ChatTurn(ChatTurn.Role.CHILD, "г"),
        )
        val m = a.chatMessages(h)
        assertEquals(listOf(AiMessage.Role.USER, AiMessage.Role.ASSISTANT, AiMessage.Role.USER), m.map { it.role })
        assertEquals("а\nб", (m[0].parts[0] as AiPart.Text).text)
        val long = (1..30).map { ChatTurn(if (it % 2 == 1) ChatTurn.Role.CHILD else ChatTurn.Role.ASSISTANT, "x$it") } +
            ChatTurn(ChatTurn.Role.CHILD, "последний")
        assertTrue(a.chatMessages(long).size <= CloudHomeworkAssistant.MAX_HISTORY_TURNS)
        try {
            a.chatMessages(listOf(ChatTurn(ChatTurn.Role.ASSISTANT, "я")))
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.BAD_REQUEST, e.kind)
        }
    }

    @Test
    fun `anthropic request and cache usage`() = runBlocking {
        val body = sample("anthropic_ok.json")
        val t = FakeTransport(HttpReply(200, body))
        val usage = mutableListOf<AiUsage>()
        val a = CloudHomeworkAssistant(t, { usage += it }, { }) { cfg(AiProtocol.ANTHROPIC, "claude-haiku-4-5") }
        val text = a.chat(listOf(ChatTurn(ChatTurn.Role.CHILD, "привет")), TaskContext(), "Иван", Language.RU)
        assertEquals("Молодец, Иван!", text)
        assertEquals("https://api.anthropic.com/v1/messages", t.calls[0].url)
        assertEquals(AiUsage(AiOperation.CHAT, "claude-haiku-4-5", 200, 20, 150, 0), usage.single())
    }

    @Test
    fun `no key gives NO_KEY without network call`() = runBlocking {
        val t = FakeTransport()
        for (cfgValue in listOf<AiConfig?>(null, cfg(key = ""))) {
            val a = CloudHomeworkAssistant(t) { cfgValue }
            try {
                a.makeQuestions("т", Language.RU, 3)
                fail()
            } catch (e: AiException) {
                assertEquals(AiException.Kind.NO_KEY, e.kind)
            }
        }
        assertEquals(0, t.calls.size)
    }

    @Test
    fun `no network retries once then readable message`() = runBlocking {
        val net = AiException(AiException.Kind.NETWORK, "Нет интернета. Проверьте подключение и попробуйте ещё раз.")
        val t = FakeTransport(net)
        val pauses = mutableListOf<Long>()
        try {
            assistant(t, pauses = pauses).chat(listOf(ChatTurn(ChatTurn.Role.CHILD, "?")), TaskContext(), "Иван", Language.RU)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.NETWORK, e.kind)
            assertTrue(e.message!!.startsWith("Нет интернета"))
        }
        assertEquals(2, t.calls.size)
        assertEquals(1, pauses.size)
    }

    @Test
    fun `overload retries then succeeds`() = runBlocking {
        val t = FakeTransport(HttpReply(503, "<html>"), HttpReply(529, ""), ok("Привет!"))
        val a = assistant(t)
        assertEquals("Привет!", a.chat(listOf(ChatTurn(ChatTurn.Role.CHILD, "?")), TaskContext(), "Иван", Language.RU))
        assertEquals(3, t.calls.size)
    }

    @Test
    fun `bad key and daily limit are not retried`() = runBlocking {
        val t401 = FakeTransport(HttpReply(401, """{"error":{"message":"bad key"}}"""))
        try {
            assistant(t401).makeQuestions("т", Language.RU, 3)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.AUTH, e.kind)
        }
        assertEquals(1, t401.calls.size)

        val t429 = FakeTransport(HttpReply(429, sample("openrouter_429_daily.json")))
        try {
            assistant(t429).makeQuestions("т", Language.RU, 3)
            fail()
        } catch (e: AiException) {
            assertEquals(ErrorTexts.DAILY_LIMIT, e.message)
        }
        assertEquals(1, t429.calls.size)
    }

    @Test
    fun `429 too often retries once`() = runBlocking {
        val t = FakeTransport(HttpReply(429, "{}"), ok("""{"questions":["Кто это?"]}"""))
        assertEquals(listOf("Кто это?"), assistant(t).makeQuestions("т", Language.RU, 3))
        assertEquals(2, t.calls.size)
    }

    @Test
    fun `verdict without json is retried once then readable error`() = runBlocking {
        val t = FakeTransport(ok("Правильный ответ: плотина."))
        try {
            assistant(t).checkAnswer("т", "в?", "а", 0, Language.RU)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.FORMAT, e.kind)
            assertTrue(!e.message!!.contains("плотина"))
        }
        assertEquals(2, t.calls.size)
        val t2 = FakeTransport(ok("мусор"), ok("""{"correct":true,"reply":"Верно!"}"""))
        assertEquals(AnswerVerdict(true, "Верно!"), assistant(t2).checkAnswer("т", "в?", "а", 0, Language.RU))
    }

    @Test
    fun `page in english reasoning is retried`() = runBlocking {
        val t = FakeTransport(ok("Here is the text"), ok("""{"language":"ru","text":"Кот спал.","questions":[]}"""))
        assertEquals("Кот спал.", assistant(t).recognizePage(img).text)
        assertEquals(2, t.calls.size)
    }

    @Test
    fun `blank page text is not retried`() = runBlocking {
        val t = FakeTransport(ok("""{"language":"ru","text":"","questions":[]}"""))
        try {
            assistant(t).recognizePage(img)
            fail()
        } catch (e: AiException) {
            assertTrue(e.message!!.contains("Сфотографируйте"))
        }
        assertEquals(1, t.calls.size)
    }

    @Test
    fun `no questions gives error not empty list`() = runBlocking {
        val t = FakeTransport(ok("Извините, не могу."))
        try {
            assistant(t).makeQuestions("т", Language.RU, 3)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.FORMAT, e.kind)
        }
    }
}
