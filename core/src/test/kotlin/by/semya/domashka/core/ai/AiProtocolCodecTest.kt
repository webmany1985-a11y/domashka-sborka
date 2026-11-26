package by.semya.domashka.core.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AiProtocolCodecTest {
    private val img = PageImage(byteArrayOf(1, 2, 3), "image/jpeg")
    private val b64 = "AQID"

    private fun fails(kind: AiException.Kind, block: () -> Unit): AiException {
        try {
            block()
        } catch (e: AiException) {
            assertEquals(kind, e.kind)
            return e
        }
        fail("ожидалась AiException($kind)")
        throw IllegalStateException()
    }

    // ---------- OpenAI ----------

    @Test
    fun `OpenAI адрес и заголовки`() {
        val c = cfg(baseUrl = "https://openrouter.ai/api/v1/")
        assertEquals("https://openrouter.ai/api/v1/chat/completions", OpenAiCodec.endpoint(c))
        assertEquals("Bearer sk-test", OpenAiCodec.headers(c)["Authorization"])
    }

    @Test
    fun `OpenAI тело - system, модель, max_tokens, текст строкой`() {
        val body = OpenAiCodec.buildRequest(cfg(model = "google/gemma-4-26b-a4b-it:free"), "СИСТЕМА", listOf(AiMessage.user("привет")))
        assertEquals("google/gemma-4-26b-a4b-it:free", body["model"]!!.jsonPrimitive.content)
        assertEquals(512, body["max_tokens"]!!.jsonPrimitive.int)
        val msgs = body["messages"]!!.jsonArray
        assertEquals("system", msgs[0].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("СИСТЕМА", msgs[0].jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals("user", msgs[1].jsonObject["role"]!!.jsonPrimitive.content)
        assertEquals("привет", msgs[1].jsonObject["content"]!!.jsonPrimitive.content)
    }

    @Test
    fun `OpenAI картинка - image_url с data-URL`() {
        val m = AiMessage(AiMessage.Role.USER, listOf(AiPart.Image(img), AiPart.Text("прочитай")))
        val parts = OpenAiCodec.buildRequest(cfg(), "s", listOf(m))["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray
        val image = parts[0].jsonObject
        assertEquals("image_url", image["type"]!!.jsonPrimitive.content)
        assertEquals("data:image/jpeg;base64,$b64", image["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        assertEquals("text", parts[1].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun `OpenAI ответ - строка и массив частей`() {
        assertEquals("Привет, Иван!", OpenAiCodec.parseReply(sample("openai_ok_string.json")))
        assertEquals("Первая часть. Вторая часть.", OpenAiCodec.parseReply(sample("openai_ok_parts.json")))
    }

    @Test
    fun `OpenAI content null - понятная ошибка формата, не падение`() {
        val e = fails(AiException.Kind.FORMAT) { OpenAiCodec.parseReply(sample("openai_content_null.json")) }
        assertTrue(e.message!!.contains("оборвался"))
    }

    @Test
    fun `OpenAI мусор вместо JSON - FORMAT`() {
        fails(AiException.Kind.FORMAT) { OpenAiCodec.parseReply("<html>502</html>") }
        fails(AiException.Kind.FORMAT) { OpenAiCodec.parseReply("""{"choices":[]}""") }
    }

    @Test
    fun `OpenAI ошибка внутри ответа 200 разбирается по коду`() {
        fails(AiException.Kind.RATE_LIMIT) { OpenAiCodec.parseReply(sample("openai_error_200.json")) }
    }

    @Test
    fun `OpenAI расход токенов с кэшем`() {
        val u = OpenAiCodec.parseUsage(sample("openai_ok_string.json"))!!
        assertEquals(TokenCounts(120, 15, 64, 0), u)
        assertNull(OpenAiCodec.parseUsage(sample("openai_ok_parts.json")))
    }

    // ---------- Anthropic ----------

    @Test
    fun `Anthropic адрес и заголовки`() {
        val c = cfg(AiProtocol.ANTHROPIC)
        assertEquals("https://api.anthropic.com/v1/messages", AnthropicCodec.endpoint(c))
        val h = AnthropicCodec.headers(c)
        assertEquals("sk-test", h["x-api-key"])
        assertEquals("2023-06-01", h["anthropic-version"])
        assertFalse(h.containsKey("Authorization"))
    }

    @Test
    fun `Anthropic тело - system с кэшем, картинка раньше текста, base64`() {
        val m = AiMessage(AiMessage.Role.USER, listOf(AiPart.Text("прочитай"), AiPart.Image(img)))
        val body = AnthropicCodec.buildRequest(cfg(AiProtocol.ANTHROPIC, "claude-haiku-4-5"), "СИСТЕМА", listOf(m))
        assertEquals("claude-haiku-4-5", body["model"]!!.jsonPrimitive.content)
        assertEquals(512, body["max_tokens"]!!.jsonPrimitive.int)
        assertFalse(body.containsKey("temperature"))
        val sys = body["system"]!!.jsonArray[0].jsonObject
        assertEquals("СИСТЕМА", sys["text"]!!.jsonPrimitive.content)
        assertEquals("ephemeral", sys["cache_control"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val content = body["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonArray
        val image = content[0].jsonObject
        assertEquals("image", image["type"]!!.jsonPrimitive.content)
        val src = image["source"]!!.jsonObject
        assertEquals("base64", src["type"]!!.jsonPrimitive.content)
        assertEquals("image/jpeg", src["media_type"]!!.jsonPrimitive.content)
        assertEquals(b64, src["data"]!!.jsonPrimitive.content)
        assertEquals("прочитай", content[1].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `Anthropic ответ - блоки text склеиваются`() {
        assertEquals("Молодец, Иван!", AnthropicCodec.parseReply(sample("anthropic_ok.json")))
    }

    @Test
    fun `Anthropic отказ модели и ошибка в теле`() {
        val e = fails(AiException.Kind.FORMAT) { AnthropicCodec.parseReply(sample("anthropic_refusal.json")) }
        assertTrue(e.message!!.contains("отказалась"))
        fails(AiException.Kind.SERVER) { AnthropicCodec.parseReply(sample("anthropic_error_overloaded.json")) }
    }

    @Test
    fun `Anthropic расход токенов с кэшем`() {
        assertEquals(TokenCounts(200, 20, 150, 0), AnthropicCodec.parseUsage(sample("anthropic_ok.json")))
    }

    // ---------- ошибки (оба протокола) ----------

    @Test
    fun `ошибки по кодам - русский текст и вид`() {
        for (codec in listOf<AiProtocolCodec>(OpenAiCodec, AnthropicCodec)) {
            val auth = codec.parseError(401, """{"error":{"message":"No auth credentials found"}}""")
            assertEquals(AiException.Kind.AUTH, auth.kind)
            assertTrue(auth.message!!.contains("ключ"))
            assertEquals(AiException.Kind.RATE_LIMIT, codec.parseError(429, "{}").kind)
            assertTrue(codec.parseError(429, "{}").message!!.contains("Подождите"))
            assertEquals(AiException.Kind.SERVER, codec.parseError(503, "<html>").kind)
            assertEquals(AiException.Kind.SERVER, codec.parseError(529, "").kind)
            assertEquals(AiException.Kind.BAD_REQUEST, codec.parseError(413, "").kind)
        }
    }

    @Test
    fun `429 дневной лимит бесплатных - ждать бесполезно`() {
        val e = OpenAiCodec.parseError(429, sample("openrouter_429_daily.json"))
        assertEquals(ErrorTexts.DAILY_LIMIT, e.message)
    }

    @Test
    fun `нет изображений у модели и незнакомая модель`() {
        val img = OpenAiCodec.parseError(404, sample("openrouter_404_noimage.json"))
        assertEquals(AiException.Kind.UNKNOWN_MODEL, img.kind)
        assertTrue(img.message!!.contains("не читает фото"))
        val model = OpenAiCodec.parseError(400, """{"error":{"message":"model not found: foo"}}""")
        assertEquals(AiException.Kind.UNKNOWN_MODEL, model.kind)
    }

    @Test
    fun `текст чужой ошибки без разметки и коротко`() {
        val e = OpenAiCodec.parseError(400, """{"error":{"message":"<b>bad</b> ${"x".repeat(300)}"}}""")
        assertEquals(AiException.Kind.BAD_REQUEST, e.kind)
        assertFalse(e.message!!.contains("<"))
        assertTrue(e.message!!.length < 200)
    }

    @Test
    fun `forProtocol`() {
        assertNotNull(AiProtocolCodec.forProtocol(AiProtocol.ANTHROPIC))
        assertEquals(OpenAiCodec, AiProtocolCodec.forProtocol(AiProtocol.OPENAI_COMPATIBLE))
        assertTrue(JsonObject(emptyMap()).isEmpty() && JsonArray(emptyList()).isEmpty())
    }
}
