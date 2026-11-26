package by.semya.domashka.core.ai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Образец openrouter-models-sample.json — выписка из живого ответа GET /api/v1/models
 * (21.10.2026, 468 моделей) плюс две записи, добавленные вручную (id synthetic/…) и запись без id.
 */
class ModelCatalogTest {
    private val models = ModelCatalog.parseOpenRouter(sample("openrouter-models-sample.json"))
    private fun m(id: String) = models.first { it.id == id }

    @Test
    fun `разбор образца - пустой id и модель без текста на выходе пропущены, порядок по id`() {
        assertFalse(models.any { it.id.isBlank() })
        assertNull(models.firstOrNull { it.id == "synthetic/image-only" })
        assertEquals(models.map { it.id }, models.map { it.id }.sorted())
        assertEquals(9, models.size)
    }

    @Test
    fun `бесплатные модели по умолчанию бесплатны и видят картинки`() {
        for (id in listOf("google/gemma-4-31b-it:free", "google/gemma-4-26b-a4b-it:free", "openrouter/free")) {
            val x = m(id)
            assertTrue(id, x.free)
            assertEquals(true, x.acceptsImages)
            assertEquals("бесплатно", ModelCatalog.priceLabel(x))
            assertFalse(ModelCatalog.noImages(x))
        }
    }

    @Test
    fun `цена за миллион токенов вход и выход`() {
        val haiku = m("anthropic/claude-haiku-5.5")
        assertFalse(haiku.free)
        assertEquals(0.1, haiku.promptPerMillion!!, 1e-9)
        assertEquals(0.5, haiku.completionPerMillion!!, 1e-9)
        assertEquals("$0,1 / $0,5 за 1 млн токенов", ModelCatalog.priceLabel(haiku))
        assertEquals("$0,3 / $1 за 1 млн токенов", ModelCatalog.priceLabel(m("reflection/beam-1.0-501b-a23b")))
        assertEquals("$2 / $10 за 1 млн токенов", ModelCatalog.priceLabel(m("synthetic/no-architecture")))
    }

    @Test
    fun `цена минус один у распределителя - неизвестна`() {
        val router = m("typesafe/jev-router")
        assertNull(router.promptPerMillion)
        assertFalse(router.free)
        assertEquals("цена не указана", ModelCatalog.priceLabel(router))
    }

    @Test
    fun `пометка не видит картинки только у моделей без image во входе`() {
        val textOnly = m("reflection/beam-1.0-501b-a23b")
        assertEquals(false, textOnly.acceptsImages)
        assertTrue(ModelCatalog.noImages(textOnly))
        assertFalse(ModelCatalog.noImages(m("anthropic/claude-haiku-5.5")))
        // перечень ничего не сказал о входе - не утверждаем, что картинок нет
        val unknown = m("synthetic/no-architecture")
        assertNull(unknown.acceptsImages)
        assertFalse(ModelCatalog.noImages(unknown))
    }

    @Test
    fun `инструменты читаются из supported_parameters`() {
        assertEquals(true, m("reflection/beam-1.0-501b-a23b").supportsTools)
        assertEquals(false, m("inference-net/schematron-v2-turbo").supportsTools)
        assertNull(m("synthetic/no-architecture").supportsTools)
    }

    @Test
    fun `поиск - все слова в любом порядке, без регистра, по названию и id`() {
        assertEquals(listOf("anthropic/claude-haiku-5.5"), ModelCatalog.search(models, "HAIKU claude").map { it.id })
        assertEquals(2, ModelCatalog.search(models, "gemma").size)
        assertEquals(models.size, ModelCatalog.search(models, "  ").size)
        assertTrue(ModelCatalog.search(models, "нет-такой").isEmpty())
        assertTrue(ModelCatalog.search(models, "gemma", onlyFree = true).all { it.free })
        assertEquals(1, ModelCatalog.search(models, "", limit = 1).size)
    }

    @Test
    fun `счётчики и испорченный ответ`() {
        val (all, free) = ModelCatalog.counts(models)
        assertEquals(models.size, all)
        assertEquals(models.count { it.free }, free)
        assertTrue(ModelCatalog.parseOpenRouter("не json").isEmpty())
        assertTrue(ModelCatalog.parseOpenRouter("""{"data":"x"}""").isEmpty())
    }

    @Test
    fun `сохранение на диск и чтение возвращают то же`() {
        val snap = CatalogSnapshot(123L, models)
        assertEquals(snap, ModelCatalog.fromJson(ModelCatalog.toJson(snap)))
        assertNull(ModelCatalog.fromJson("мусор"))
        assertNull(ModelCatalog.fromJson(ModelCatalog.toJson(CatalogSnapshot(1L, emptyList()))))
    }

    // ---- загрузка и копия на диске ---------------------------------------------

    private class GetTransport(val reply: Any) : AiTransport {
        var gets = 0
        var lastUrl = ""
        var lastHeaders: Map<String, String> = mapOf("x" to "y")
        override suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpReply = error("POST не нужен")
        override suspend fun getJson(url: String, headers: Map<String, String>): HttpReply {
            gets++; lastUrl = url; lastHeaders = headers
            if (reply is Throwable) throw reply
            return reply as HttpReply
        }
    }

    private fun tmp(): File = File.createTempFile("models", ".json").also { it.delete(); it.deleteOnExit() }

    @Test
    fun `загрузка пишет копию на диск и повторное открытие сети не трогает`() = runBlocking {
        val file = tmp()
        val net = GetTransport(HttpReply(200, sample("openrouter-models-sample.json")))
        val cat = OpenRouterModelCatalog(net, file, now = { 777L })
        assertNull(cat.cached())
        val first = cat.load(force = false)
        assertEquals(777L, first.loadedAtMs)
        assertEquals(models, first.models)
        assertEquals("https://openrouter.ai/api/v1/models", net.lastUrl)
        assertTrue("ключ в открытый запрос не шлётся", net.lastHeaders.isEmpty())
        assertTrue(file.isFile)

        val again = OpenRouterModelCatalog(net, file).load(force = false) // новый экземпляр = перезапуск
        assertEquals(first, again)
        assertEquals(1, net.gets)

        cat.load(force = true) // кнопка «Загрузить все модели»
        assertEquals(2, net.gets)
    }

    @Test
    fun `сбои загрузки - понятные ошибки, старая копия остаётся`() = runBlocking {
        val file = tmp()
        OpenRouterModelCatalog(GetTransport(HttpReply(200, sample("openrouter-models-sample.json"))), file).load(true)
        val before = file.readText()
        for ((reply, kind) in listOf(
            HttpReply(503, "") to AiException.Kind.SERVER,
            HttpReply(429, "") to AiException.Kind.RATE_LIMIT,
            HttpReply(200, "<html>") to AiException.Kind.FORMAT,
            AiException(AiException.Kind.NETWORK, "Нет интернета.") to AiException.Kind.NETWORK,
        )) {
            try {
                OpenRouterModelCatalog(GetTransport(reply), file).load(force = true)
                fail("ожидалась ошибка")
            } catch (e: AiException) {
                assertEquals(kind, e.kind)
                assertTrue(e.message!!.isNotBlank())
            }
        }
        assertEquals(before, file.readText())
        assertNotNull(OpenRouterModelCatalog(GetTransport(HttpReply(500, "")), file).cached())
    }

    // ---- выбранная платная модель уходит в запрос (критерий 2) ---------------------

    @Test
    fun `платная модель из перечня уходит в запросы - и для фото, и для беседы`() = runBlocking {
        val paidVision = "anthropic/claude-haiku-5.5"
        val paidChat = "reflection/beam-1.0-501b-a23b"
        assertFalse(m(paidVision).free)
        assertFalse(m(paidChat).free)
        val ok = HttpReply(200, """{"choices":[{"message":{"content":"{\"language\":\"ru\",\"text\":\"Текст\",\"questions\":[\"Что?\"]}"}}]}""")
        val t = FakeTransport(ok)
        val assistant = CloudHomeworkAssistant(t, pause = {}) { task ->
            cfg(model = if (task == AiTask.VISION) paidVision else paidChat)
        }
        runCatching { assistant.recognizePage(PageImage(byteArrayOf(1))) }
        runCatching { assistant.makeQuestions("Текст", by.semya.domashka.core.Language.RU) }
        val used = t.calls.map { Json.parseToJsonElement(it.body).jsonObject["model"]!!.jsonPrimitive.content }
        assertEquals(listOf(paidVision, paidChat), used.take(2))
    }
}
