package by.semya.domashka.core.ai

import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Образцы: openrouter_models.json — выписка из настоящего каталога OpenRouter (06.10.2026);
// ответы на запросы — по документированному формату служб, вживую не записывались.
class CloudModelProbeTest {
    private val OK = ProbeCheck.OK
    private val FAIL = ProbeCheck.FAIL
    private val NC = ProbeCheck.NOT_CHECKED

    private val orModel = "google/gemma-4-26b-a4b-it:free"
    private val key = "sk-or-v1-SECRETSECRETSECRET"

    private fun reply(name: String, code: Int = 200) = HttpReply(code, sample(name))

    private fun journalOf(transport: AiTransport, config: AiConfig, entries: MutableList<JournalEntry> = mutableListOf()) =
        runBlocking { CloudModelProbe(transport) { entries += it }.probe(config) } to entries

    private fun orConfig(model: String = orModel) = cfg(model = model, key = key)

    /** OpenRouter: /key, /models, затем два запроса к модели. */
    private fun orRoutes(
        keyReply: HttpReply = reply("openrouter_key_ok.json"),
        image: HttpReply = reply("openrouter_color_red.json"),
        textOnly: HttpReply = reply("openrouter_text_4.json"),
        tools: HttpReply = reply("openrouter_tool_call.json"),
    ) = RoutedTransport { method, url, body ->
        when {
            method == "GET" && url.endsWith("/key") -> keyReply
            method == "GET" && url.endsWith("/models") -> reply("openrouter_models.json")
            "get_time" in body && "\"tools\"" in body -> tools
            "image_url" in body -> image
            else -> textOnly
        }
    }

    @Test
    fun `openrouter all ok takes two model requests`() {
        val t = orRoutes()
        val (r, journal) = journalOf(t, orConfig())
        assertEquals(OK, r.keyAccepted); assertEquals(OK, r.modelKnown); assertEquals(OK, r.textWorks)
        assertEquals(OK, r.imageWorks); assertEquals(OK, r.toolsWork)
        assertNotNull(r.latencyMs)
        assertTrue(r.summary, r.summary.startsWith("Всё работает"))
        // Текст и картинка — одним запросом, инструменты — вторым
        assertEquals(2, t.posts.size)
        assertEquals(2, t.gets.size)
        assertTrue("image_url" in t.posts[0].body)
        assertFalse("tools" in t.posts[0].body)
        assertTrue("\"tools\"" in t.posts[1].body)
        // tool_choice не шлём: часть моделей отвечает на него 400
        assertFalse("tool_choice" in t.posts[1].body)
        // Каталог открытый: ключ в него не уходит
        assertTrue(t.gets.first { it.url.endsWith("/models") }.headers.isEmpty())
        // Каждое обращение в журнале, операция — «Проверка модели»
        assertEquals(4, journal.size)
        assertTrue(journal.all { it.operation == "Проверка модели" && it.kind == JournalKind.MODEL_REQUEST })
        val chat = journal.filter { it.inputTokens != null }
        assertEquals(2, chat.size)
        assertEquals(280, chat[0].inputTokens)
    }

    @Test
    fun `picture in request is never base64 in journal and key never there`() {
        val (_, journal) = journalOf(orRoutes(), orConfig())
        val all = journal.joinToString("\n") { "${it.request}|${it.response}|${it.error}" }
        assertTrue("[фото" in all)
        assertFalse("iVBOR" in all)
        assertFalse(key in all)
    }

    @Test
    fun `openrouter 401 on key stops without model requests`() {
        val t = orRoutes(keyReply = reply("openrouter_401.json", 401))
        val (r, _) = journalOf(t, orConfig())
        assertEquals(FAIL, r.keyAccepted)
        assertEquals(NC, r.textWorks); assertEquals(NC, r.imageWorks); assertEquals(NC, r.toolsWork)
        assertEquals(0, t.posts.size)
        assertEquals("Ключ не принят — проверьте ключ в настройках.", r.summary)
    }

    @Test
    fun `openrouter unknown model by catalog stops without model requests`() {
        val t = orRoutes()
        val (r, _) = journalOf(t, orConfig("google/no-such-model:free"))
        assertEquals(OK, r.keyAccepted); assertEquals(FAIL, r.modelKnown)
        assertEquals(0, t.posts.size)
        assertTrue(r.summary.startsWith("Служба не знает эту модель"))
    }

    @Test
    fun `openrouter catalog says no image so picture is not sent`() {
        val t = orRoutes()
        val (r, _) = journalOf(t, orConfig("apodex/apodex-1.1-mini:free"))
        assertEquals(FAIL, r.imageWorks); assertEquals(OK, r.textWorks); assertEquals(OK, r.toolsWork)
        assertTrue(t.posts.none { "image_url" in it.body })
        assertEquals(2, t.posts.size)
        assertTrue(r.summary, r.summary.contains("не читает фото — для распознавания страниц выберите другую"))
    }

    @Test
    fun `openrouter catalog says no tools so tool request is skipped`() {
        val t = orRoutes()
        val (r, _) = journalOf(t, orConfig("nvidia/nemotron-3.5-content-safety:free"))
        assertEquals(FAIL, r.toolsWork); assertEquals(OK, r.imageWorks)
        assertEquals(1, t.posts.size)
        assertTrue(r.summary.contains("не вызывает инструменты"))
    }

    @Test
    fun `no tool support 404 from service is FAIL for tools only`() {
        val t = orRoutes(tools = reply("openrouter_400_notools.json", 404))
        val (r, _) = journalOf(t, orConfig())
        assertEquals(FAIL, r.toolsWork); assertEquals(OK, r.textWorks); assertEquals(OK, r.keyAccepted)
        assertTrue(r.summary, r.summary.startsWith("Модель отвечает, но не вызывает инструменты"))
    }

    @Test
    fun `no tool support 400 function calling is FAIL`() {
        val t = orRoutes(tools = reply("openrouter_400_tools_param.json", 400))
        val (r, _) = journalOf(t, orConfig())
        assertEquals(FAIL, r.toolsWork)
    }

    @Test
    fun `model answered text without tool call is FAIL with explanation`() {
        val t = orRoutes(tools = reply("openrouter_tool_text_only.json"))
        val (r, _) = journalOf(t, orConfig())
        assertEquals(FAIL, r.toolsWork)
        assertTrue(r.summary, "модель не вызвала инструмент" in r.summary)
    }

    @Test
    fun `model does not name the colour so image FAIL but text OK`() {
        val t = orRoutes(image = reply("openrouter_color_blind.json"))
        val (r, _) = journalOf(t, orConfig())
        assertEquals(OK, r.textWorks); assertEquals(FAIL, r.imageWorks); assertEquals(OK, r.toolsWork)
    }

    @Test
    fun `image rejected by service gives image FAIL and a separate text request`() {
        val t = orRoutes(image = reply("openrouter_404_noimage.json", 404))
        val (r, _) = journalOf(t, orConfig())
        assertEquals(FAIL, r.imageWorks); assertEquals(OK, r.textWorks); assertEquals(OK, r.toolsWork)
        assertEquals(3, t.posts.size)
        assertEquals(OK, r.modelKnown)
    }

    @Test
    fun `429 daily limit is NOT_CHECKED and not a verdict about tools`() {
        val t = orRoutes(tools = reply("openrouter_429_daily.json", 429))
        val (r, _) = journalOf(t, orConfig())
        assertEquals(NC, r.toolsWork); assertEquals(OK, r.textWorks)
        assertTrue(r.summary, ErrorTexts.DAILY_LIMIT in r.summary)
    }

    @Test
    fun `429 on first model request leaves everything after it NOT_CHECKED but key accepted`() {
        val t = orRoutes(image = HttpReply(429, """{"error":{"message":"Rate limit exceeded: per-min","code":429}}"""))
        val (r, _) = journalOf(t, orConfig())
        assertEquals(OK, r.keyAccepted); assertEquals(NC, r.textWorks); assertEquals(NC, r.imageWorks); assertEquals(NC, r.toolsWork)
        assertTrue(r.summary, ErrorTexts.TOO_OFTEN in r.summary)
        assertEquals(1, t.posts.size)
    }

    @Test
    fun `network failure gives readable summary and never throws`() {
        val t = RoutedTransport { _, _, _ -> AiException(AiException.Kind.NETWORK, "Нет интернета. Проверьте подключение и попробуйте ещё раз.") }
        val (r, _) = journalOf(t, orConfig())
        assertEquals(NC, r.textWorks)
        assertTrue(r.summary, r.summary.contains("Нет интернета"))
    }

    @Test
    fun `blank key is FAIL without any request`() {
        val t = orRoutes()
        val (r, _) = journalOf(t, orConfig().copy(apiKey = ""))
        assertEquals(FAIL, r.keyAccepted)
        assertEquals(0, t.calls.size)
    }

    // ---- Anthropic --------------------------------------------------------------------------

    private fun anthropicRoutes(
        model: HttpReply = reply("anthropic_model_ok.json"),
        image: HttpReply = reply("anthropic_color_red.json"),
        tools: HttpReply = reply("anthropic_tool_use.json"),
    ) = RoutedTransport { method, url, body ->
        when {
            method == "GET" -> model
            "get_time" in body -> tools
            else -> image
        }
    }

    private val an = cfg(protocol = AiProtocol.ANTHROPIC, model = "claude-haiku-4-5", key = "sk-ant-api03-" + "SECRETSECRET")

    @Test
    fun `anthropic all ok uses models endpoint for key and capabilities`() {
        val t = anthropicRoutes()
        val (r, _) = journalOf(t, an)
        assertEquals(listOf(OK, OK, OK, OK, OK), listOf(r.keyAccepted, r.modelKnown, r.textWorks, r.imageWorks, r.toolsWork))
        assertEquals("https://api.anthropic.com/v1/models/claude-haiku-4-5", t.gets.single().url)
        assertEquals("sk-ant-api03-" + "SECRETSECRET", t.gets.single().headers["x-api-key"])
        assertEquals(2, t.posts.size)
        assertTrue("\"input_schema\"" in t.posts[1].body)
        assertTrue("\"type\":\"image\"" in t.posts[0].body)
    }

    @Test
    fun `anthropic 401 is key FAIL`() {
        val (r, _) = journalOf(anthropicRoutes(model = reply("anthropic_401.json", 401)), an)
        assertEquals(FAIL, r.keyAccepted)
        assertEquals("Ключ не принят — проверьте ключ в настройках.", r.summary)
    }

    @Test
    fun `anthropic 404 model is known FAIL with key accepted`() {
        val t = anthropicRoutes(model = reply("anthropic_404_model.json", 404))
        val (r, _) = journalOf(t, an)
        assertEquals(OK, r.keyAccepted); assertEquals(FAIL, r.modelKnown)
        assertEquals(0, t.posts.size)
    }

    @Test
    fun `anthropic capabilities without image skip the picture`() {
        val t = anthropicRoutes(model = reply("anthropic_model_noimage.json"))
        val (r, _) = journalOf(t, an)
        assertEquals(FAIL, r.imageWorks); assertEquals(OK, r.textWorks)
        assertTrue(t.posts.none { "\"type\":\"image\"" in it.body })
    }

    // ---- Прочие OpenAI-совместимые ----------------------------------------------------------

    @Test
    fun `generic service key accepted by models list and model absent from list is decided by request`() {
        val t = RoutedTransport { method, _, body ->
            when {
                method == "GET" -> reply("openai_models_list.json")
                "get_time" in body -> reply("openrouter_tool_call.json")
                else -> reply("openrouter_color_red.json")
            }
        }
        val c = cfg(model = "claude-sonnet-4-20250514", key = "k-secret-1234", baseUrl = AiPresets.AIAI_BASE_URL)
        val (r, _) = journalOf(t, c)
        assertEquals(OK, r.keyAccepted); assertEquals(OK, r.textWorks); assertEquals(OK, r.toolsWork)
        assertEquals("https://api.aiai.by/v1/models", t.gets.single().url)
    }

    @Test
    fun `generic service 401 on models list is key FAIL`() {
        val t = RoutedTransport { _, _, _ -> HttpReply(401, """{"error":{"message":"bad key"}}""") }
        val c = cfg(model = "m", key = "k-secret-1234", baseUrl = AiPresets.AIAI_BASE_URL)
        val (r, _) = journalOf(t, c)
        assertEquals(FAIL, r.keyAccepted)
        assertEquals(0, t.posts.size)
    }

    // ---- Защита: ключ в журнале и в тексте для экрана ---------------------------------------

    @Test
    fun `key echoed by service in error text is cut from journal and summary`() {
        val leaky = HttpReply(400, """{"error":{"message":"Bad request for key $key and Bearer abcdefghijklmnop"}}""")
        val t = orRoutes(image = leaky)
        val (r, journal) = journalOf(t, orConfig())
        val all = journal.joinToString("\n") { "${it.request}|${it.response}|${it.error}" } + r.summary
        assertFalse(all, key in all)
        assertFalse("abcdefghijklmnop" in all)
        assertTrue(SecretScrubber.MASK in all)
    }

    @Test
    fun `probe image is a valid small png`() {
        val b = ProbeImage.red.bytes
        assertEquals(0x89, b[0].toInt() and 0xFF)
        assertEquals("PNG", String(b, 1, 3, Charsets.US_ASCII))
        assertTrue(b.size < 300)
        assertEquals("image/png", ProbeImage.red.mimeType)
    }

    @Test
    fun `probe png decodes with ImageIO when available`() {
        val img = runCatching { javax.imageio.ImageIO.read(java.io.ByteArrayInputStream(ProbeImage.red.bytes)) }.getOrNull()
        if (img != null) {
            assertEquals(ProbeImage.SIZE, img.width)
            assertEquals(0xFF0000, img.getRGB(3, 3) and 0xFFFFFF)
        }
    }
}
