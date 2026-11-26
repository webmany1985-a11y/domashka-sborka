package by.semya.domashka.core.ai

import by.semya.domashka.core.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiPresetsTest {
    @Test
    fun `по умолчанию OpenRouter с бесплатными моделями`() {
        val d = AiPresets.DEFAULT
        assertEquals(AiPresets.OPENROUTER_BASE_URL, d.baseUrl)
        assertEquals(AiProtocol.OPENAI_COMPATIBLE, d.protocol)
        assertEquals("google/gemma-4-31b-it:free", d.visionModel)
        assertEquals("google/gemma-4-26b-a4b-it:free", d.chatModel)
        assertTrue(d.models.all(AiPresets::isOpenRouterFree))
    }

    @Test
    fun `настройки по умолчанию`() {
        val s = Settings()
        assertEquals("Иван", s.childName)
        assertEquals(AiPresets.OPENROUTER.title, s.serviceTitle)
        assertEquals(AiPresets.OPENROUTER.visionModel, s.visionModel)
        assertEquals(AiPresets.OPENROUTER.chatModel, s.chatModel)
        assertEquals(by.semya.domashka.core.Language.RU, s.defaultLanguage)
    }

    @Test
    fun `на OpenRouter ограничения только бесплатными нет`() {
        assertEquals(
            listOf("openrouter/free", "anthropic/claude-haiku-5.5", "a:free"),
            AiPresets.visibleModels(AiPresets.OPENROUTER_BASE_URL + "/", listOf("openrouter/free", "anthropic/claude-haiku-5.5", "a:free")),
        )
        assertEquals(listOf("x"), AiPresets.visibleModels(AiPresets.AIAI_BASE_URL, listOf("x")))
    }

    @Test
    fun `ключ не попадает в toString`() {
        val c = AiConfig(AiProtocol.ANTHROPIC, "u", "sk-secret", "m")
        assertTrue("sk-secret" !in c.toString())
    }
}
