package by.semya.domashka.core.ai

import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.journal.JournalEntry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate

// Имена тестов — латиницей (см. CloudHomeworkAssistantTest).
// Живые ответы моделей не проверялись: только сохранённые образцы формата.
class CloudDiaryParserTest {
    // 2026-10-11 — воскресенье; следующий учебный день — понедельник 2026-10-12
    private val today = "2026-10-11"
    private val vision = cfg(model = "vision-model", key = "sk-secret-key-123")
    private val chat = cfg(model = "chat-model", key = "sk-secret-key-123")
    private val photo = PageImage(ByteArray(3000) { 7 })

    private fun ok(content: String) =
        HttpReply(200, """{"choices":[{"message":{"content":${Json.encodeToString(kotlinx.serialization.serializer<String>(), content)}}}],"usage":{"prompt_tokens":10,"completion_tokens":5}}""")

    private fun parser(
        t: AiTransport,
        usage: MutableList<AiUsage> = mutableListOf(),
        journal: MutableList<JournalEntry> = mutableListOf(),
        pauses: MutableList<Long> = mutableListOf(),
    ) = CloudDiaryParser(t, usageSink = { usage += it }, journal = { journal += it }, pause = { pauses += it }) { task ->
        if (task == AiTask.VISION) vision else chat
    }

    private fun body(c: FakeTransport.Call) = Json.parseToJsonElement(c.body).jsonObject
    private fun model(c: FakeTransport.Call) = body(c)["model"]!!.jsonPrimitive.content
    private fun hasImage(c: FakeTransport.Call) = c.body.contains("data:image/jpeg;base64,")
    private fun userText(c: FakeTransport.Call): String =
        body(c)["messages"]!!.jsonArray.last().jsonObject["content"].toString()

    private val two = """[
        {"date":"2026-10-12","subject":"MATH","subjectName":"Математика","text":"с. 34, № 5","page":"34","number":"5"},
        {"date":"2026-10-13","subject":"BELARUSIAN","subjectName":"Беларуская мова","text":"Практыкаванне 12, вывучыць правіла","page":null,"number":"12"}
    ]"""

    // ---------- разбор ответа ----------

    @Test
    fun `photo goes to VISION and parses two entries`() = runBlocking {
        val t = FakeTransport(ok(two))
        val usage = mutableListOf<AiUsage>()
        val r = parser(t, usage).fromPhoto(photo, today)
        assertEquals(2, r.size)
        assertEquals(Subject.MATH, r[0].subject)
        assertEquals("2026-10-12", r[0].date)
        assertEquals("34", r[0].page)
        assertEquals("5", r[0].number)
        assertEquals(Subject.BELARUSIAN, r[1].subject)
        assertEquals("Практыкаванне 12, вывучыць правіла", r[1].text)
        assertNull(r[1].page)
        assertEquals("vision-model", model(t.calls[0]))
        assertTrue(hasImage(t.calls[0]))
        assertEquals(listOf(AiUsage(AiOperation.PARSE_DIARY, "vision-model", 10, 5)), usage)
    }

    @Test
    fun `speech goes to CHAT without image and carries today and the phrase`() = runBlocking {
        val t = FakeTransport(ok("""[{"date":"2026-10-12","subject":"MATH","subjectName":"Математика","text":"страница 34 номер 5","page":"34","number":"5"}]"""))
        val r = parser(t).fromSpeech("по математике страница тридцать четыре номер пять на завтра", today)
        assertEquals(1, r.size)
        assertEquals("chat-model", model(t.calls[0]))
        assertFalse(hasImage(t.calls[0]))
        assertTrue(userText(t.calls[0]).contains("тридцать четыре"))
        assertTrue(t.calls[0].body.contains("2026-10-11"))
    }

    @Test
    fun `page text goes to CHAT and the text reaches the prompt`() = runBlocking {
        val t = FakeTransport(ok(two))
        val r = parser(t).fromDiaryPageText("Пн 12.10 Математика: с. 34 № 5", today)
        assertEquals(2, r.size)
        assertTrue(userText(t.calls[0]).contains("Математика: с. 34"))
        assertEquals("chat-model", model(t.calls[0]))
    }

    @Test
    fun `json fence and chatter around are tolerated`() = runBlocking {
        val wrapped = "Вот результат:\n```json\n$two\n```\nНадеюсь, это поможет [если что]."
        val r = parser(FakeTransport(ok(wrapped))).fromPhoto(photo, today)
        assertEquals(2, r.size)
    }

    @Test
    fun `thinking block with example array before the answer is ignored`() = runBlocking {
        val reply = "<think>формат: [{\"text\":\"пример\"}]</think>$two"
        val r = parser(FakeTransport(ok(reply))).fromSpeech("математика", today)
        assertEquals(2, r.size)
        assertEquals("с. 34, № 5", r[0].text)
    }

    @Test
    fun `wrapper object and single object are tolerated`() = runBlocking {
        val wrap = """{"items":[{"date":"2026-10-12","subject":"RUSSIAN","subjectName":"Русский язык","text":"упр. 7"}]}"""
        assertEquals("упр. 7", parser(FakeTransport(ok(wrap))).fromSpeech("русский", today).single().text)
        val single = """{"date":"2026-10-12","subject":"MATH","subjectName":"Математика","text":"№ 3"}"""
        assertEquals("№ 3", parser(FakeTransport(ok(single))).fromSpeech("математика", today).single().text)
    }

    @Test
    fun `unknown subject becomes OTHER and keeps its name`() = runBlocking {
        val r = parser(FakeTransport(ok("""[{"date":"2026-10-12","subject":"ENGLISH","subjectName":"Англ. яз.","text":"выучить слова"},{"date":"2026-10-12","subject":null,"subjectName":"","text":"нарисовать осень"}]"""))).fromPhoto(photo, today)
        assertEquals(Subject.OTHER, r[0].subject)
        assertEquals("Англ. яз.", r[0].subjectName)
        assertEquals(Subject.OTHER, r[1].subject)
        assertEquals(Subject.OTHER.title, r[1].subjectName)
    }

    @Test
    fun `subject is case insensitive and numeric page is accepted`() = runBlocking {
        val r = parser(FakeTransport(ok("""[{"date":"2026-10-12","subject":"math","subjectName":"Математика","text":"№ 5","page":34,"number":5}]"""))).fromPhoto(photo, today)
        assertEquals(Subject.MATH, r.single().subject)
        assertEquals("34", r.single().page)
        assertEquals("5", r.single().number)
    }

    // ---------- даты ----------

    @Test
    fun `missing or malformed date falls to next school day`() = runBlocking {
        val r = parser(FakeTransport(ok("""[
            {"subject":"MATH","subjectName":"Математика","text":"а"},
            {"date":"","subject":"MATH","subjectName":"Математика","text":"б"},
            {"date":"завтра","subject":"MATH","subjectName":"Математика","text":"в"},
            {"date":"12.10.2026","subject":"MATH","subjectName":"Математика","text":"г"},
            {"date":"2026-02-30","subject":"MATH","subjectName":"Математика","text":"д"}
        ]"""))).fromSpeech("математика", today)
        assertEquals(5, r.size)
        assertTrue(r.all { it.date == "2026-10-12" })
    }

    @Test
    fun `next school day skips the weekend`() {
        assertEquals(LocalDate.parse("2026-10-12"), DiaryPrompts.nextSchoolDay(LocalDate.parse("2026-10-09"))) // пятница
        assertEquals(LocalDate.parse("2026-10-12"), DiaryPrompts.nextSchoolDay(LocalDate.parse("2026-10-10"))) // суббота
        assertEquals(LocalDate.parse("2026-10-12"), DiaryPrompts.nextSchoolDay(LocalDate.parse("2026-10-11"))) // воскресенье
        assertEquals(LocalDate.parse("2026-10-14"), DiaryPrompts.nextSchoolDay(LocalDate.parse("2026-10-13"))) // вторник
    }

    @Test
    fun `friday as today gives monday fallback`() = runBlocking {
        val r = parser(FakeTransport(ok("""[{"subject":"READING","subjectName":"Чтение","text":"читать с. 20"}]"""))).fromSpeech("чтение", "2026-10-09")
        assertEquals("2026-10-12", r.single().date)
    }

    @Test
    fun `prompt carries a calendar so relative dates resolve from today`() = runBlocking {
        val t = FakeTransport(ok("[]"))
        parser(t).fromSpeech("математика на пятницу", today)
        val b = t.calls[0].body
        assertTrue(b.contains("2026-10-12 — понедельник"))
        assertTrue(b.contains("2026-10-16 — пятница"))
        assertTrue(b.contains("сегодня"))
        assertTrue(b.contains("завтра"))
    }

    @Test
    fun `bad today is a request error and no call is made`() = runBlocking {
        val t = FakeTransport(ok("[]"))
        try {
            parser(t).fromSpeech("математика", "11.10.2026")
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.BAD_REQUEST, e.kind)
        }
        assertEquals(0, t.calls.size)
    }

    // ---------- мусор, пустота, дубли ----------

    @Test
    fun `junk and empty entries are dropped`() = runBlocking {
        val r = parser(FakeTransport(ok("""[
            {"date":"2026-10-12","subject":"MATH","subjectName":"Математика","text":""},
            {"date":"2026-10-12","subject":"MATH","subjectName":"Математика","text":"   "},
            {"date":"2026-10-12","subject":"MATH","subjectName":"Математика","text":"null"},
            {"date":"2026-10-12","subject":"MATH","subjectName":"Математика"},
            {"date":"2026-10-12","subject":"MATH","subjectName":"Математика","text":"№ 5"}
        ]"""))).fromPhoto(photo, today)
        assertEquals("№ 5", r.single().text)
    }

    @Test
    fun `duplicates inside one answer are merged`() = runBlocking {
        val r = parser(FakeTransport(ok("""[
            {"date":"2026-10-12","subject":"MATH","subjectName":"Математика","text":"№ 5."},
            {"date":"2026-10-12","subject":"MATH","subjectName":"Математика","text":"№5"}
        ]"""))).fromPhoto(photo, today)
        assertEquals(1, r.size)
    }

    @Test
    fun `empty array is an empty list not an error`() = runBlocking {
        val t = FakeTransport(ok("```json\n[]\n```"))
        assertTrue(parser(t).fromPhoto(photo, today).isEmpty())
        assertEquals(1, t.calls.size)
    }

    @Test
    fun `blank speech and blank page text make no call`() = runBlocking {
        val t = FakeTransport(ok("[]"))
        assertTrue(parser(t).fromSpeech("  ", today).isEmpty())
        assertTrue(parser(t).fromDiaryPageText("", today).isEmpty())
        assertEquals(0, t.calls.size)
    }

    @Test
    fun `text is kept as written in russian and belarusian`() = runBlocking {
        val r = parser(FakeTransport(ok(two))).fromPhoto(photo, today)
        assertEquals("Практыкаванне 12, вывучыць правіла", r[1].text)
    }

    // ---------- формат, ошибки ----------

    @Test
    fun `prose answer is retried once then format error`() = runBlocking {
        val pauses = mutableListOf<Long>()
        val t = FakeTransport(ok("Заданий не вижу."), ok("Извините, не получилось."))
        try {
            parser(t, pauses = pauses).fromPhoto(photo, today)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.FORMAT, e.kind)
        }
        assertEquals(2, t.calls.size)
        assertEquals(1, pauses.size)
    }

    @Test
    fun `prose answer then valid json succeeds on retry`() = runBlocking {
        val t = FakeTransport(ok("Сейчас посмотрю."), ok(two))
        assertEquals(2, parser(t).fromPhoto(photo, today).size)
        assertEquals(2, t.calls.size)
    }

    @Test
    fun `network error is retried by the caller then shown as is`() = runBlocking {
        val net = AiException(AiException.Kind.NETWORK, "Нет связи")
        val t = FakeTransport(net, ok(two))
        assertEquals(2, parser(t).fromSpeech("математика", today).size)
        assertEquals(2, t.calls.size)

        val dead = FakeTransport(net)
        try {
            parser(dead).fromSpeech("математика", today)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.NETWORK, e.kind)
            assertEquals("Нет связи", e.message)
        }
    }

    @Test
    fun `auth error is not retried and key does not leak`() = runBlocking {
        val t = FakeTransport(HttpReply(401, """{"error":{"message":"Incorrect API key provided: sk-secret-key-123"}}"""))
        try {
            parser(t).fromPhoto(photo, today)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.AUTH, e.kind)
            assertFalse(e.message.orEmpty().contains("sk-secret-key-123"))
        }
        assertEquals(1, t.calls.size)
    }

    @Test
    fun `no key is NO_KEY and no call is made`() = runBlocking {
        val t = FakeTransport(ok("[]"))
        val p = CloudDiaryParser(t) { null }
        try {
            p.fromPhoto(photo, today)
            fail()
        } catch (e: AiException) {
            assertEquals(AiException.Kind.NO_KEY, e.kind)
        }
        assertEquals(0, t.calls.size)
    }

    // ---------- журнал ----------

    @Test
    fun `journal records operation and photo size without base64 or key`() = runBlocking {
        val journal = mutableListOf<JournalEntry>()
        parser(FakeTransport(ok(two)), journal = journal).fromPhoto(photo, today)
        val e = journal.single()
        assertEquals("Разбор дневника", e.operation)
        assertTrue(e.request.contains("[фото 3 КБ]"))
        assertFalse(e.request.contains("sk-secret-key-123"))
        assertFalse(e.request.contains("/9j/")) // начало base64 JPEG
    }

    @Test
    fun `output limit is explicit`() = runBlocking {
        val t = FakeTransport(ok("[]"))
        parser(t).fromPhoto(photo, today)
        assertEquals(CloudDiaryParser.MAX_TOKENS, body(t.calls[0])["max_tokens"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `page message is cut to the limit`() {
        val long = "а".repeat(DiaryPrompts.MAX_PAGE_CHARS + 5_000)
        val msg = DiaryPrompts.pageMessage(long)
        assertTrue(msg.contains("а".repeat(DiaryPrompts.MAX_PAGE_CHARS)))
        assertFalse(msg.contains("а".repeat(DiaryPrompts.MAX_PAGE_CHARS + 1)))
        assertTrue(DiaryPrompts.pageMessage("короткий").contains("короткий"))
    }
}
