package by.semya.domashka.core.speech

import by.semya.domashka.core.speech.VoicePlan.EngineVoice
import by.semya.domashka.core.speech.VoicePlan.Resolution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePlanTest {
    // Набор в том виде, в каком Google TTS отдаёт русские голоса (имена — как у движка)
    private val voices = listOf(
        EngineVoice("ru-ru-x-ruc-local", "ru", false),
        EngineVoice("ru-ru-x-rud-network", "ru", true),
        EngineVoice("ru-RU-language", "ru", false), // повтор голоса по умолчанию
        EngineVoice("ru-ru-x-ruf-local", "ru", false),
        EngineVoice("ru-ru-x-rue-local", "ru", false, setOf(VoicePlan.FEATURE_NOT_INSTALLED)),
        EngineVoice("ru-ru-x-ruc-local", "ru", false), // дубликат
        EngineVoice("en-us-x-sfg-local", "en", false),
        EngineVoice("be-by-x-bel-local", "be", false),
    )

    @Test
    fun selectableDropsOtherLanguagesDuplicatesNotInstalledAndAlias() {
        val names = VoicePlan.selectable(voices, "ru").map { it.name }
        assertEquals(listOf("ru-ru-x-ruc-local", "ru-ru-x-ruf-local", "ru-ru-x-rud-network"), names)
    }

    @Test
    fun aliasKeptWhenItIsTheOnlyVoice() {
        val only = listOf(EngineVoice("ru-RU-language", "ru", false))
        assertEquals(listOf("ru-RU-language"), VoicePlan.selectable(only, "ru").map { it.name })
    }

    @Test
    fun choicesHaveHumanTitlesAndNetworkMark() {
        val c = VoicePlan.choices(voices, "ru")
        assertEquals(listOf("Голос 1", "Голос 2", "Голос 3, нужен интернет"), c.map { it.title })
        assertEquals(listOf(false, false, true), c.map { it.needsNetwork })
        assertEquals("ru-ru-x-rud-network", c[2].id)
        assertTrue(c.none { it.title.contains("ru-ru") })
    }

    @Test
    fun belarusianAndEmptyLanguage() {
        assertEquals(listOf("be-by-x-bel-local"), VoicePlan.selectable(voices, "be").map { it.name })
        assertEquals(emptyList<VoicePlan.Choice>(), VoicePlan.choices(voices, "uk"))
        assertEquals(emptyList<VoicePlan.Choice>(), VoicePlan.choices(emptyList(), "ru"))
    }

    @Test
    fun resolveUsesSelectedVoice() {
        assertEquals(Resolution.Use("ru-ru-x-ruf-local"), VoicePlan.resolve("ru-ru-x-ruf-local", voices, "ru"))
        assertEquals(Resolution.Use("ru-ru-x-rud-network"), VoicePlan.resolve("ru-ru-x-rud-network", voices, "ru"))
    }

    @Test
    fun resolveNoSelectionIsDefaultWithoutProblem() {
        assertEquals(Resolution.Default(null), VoicePlan.resolve(null, voices, "ru"))
        assertEquals(Resolution.Default(null), VoicePlan.resolve("", voices, "ru"))
    }

    @Test
    fun resolveExplainsWhyVoiceIsGone() {
        assertEquals(Resolution.Default(VoicePlan.MISSING), VoicePlan.resolve("ru-ru-x-удалён", voices, "ru"))
        assertEquals(Resolution.Default(VoicePlan.NOT_INSTALLED), VoicePlan.resolve("ru-ru-x-rue-local", voices, "ru"))
        assertEquals(Resolution.Default(VoicePlan.OTHER_LANGUAGE), VoicePlan.resolve("en-us-x-sfg-local", voices, "ru"))
        assertEquals(Resolution.Default(VoicePlan.MISSING), VoicePlan.resolve("x", emptyList(), "ru"))
    }

    @Test
    fun verifyAfterSetVoice() {
        assertEquals(null, VoicePlan.verify("a", 0, "a", false))
        assertEquals(VoicePlan.REFUSED, VoicePlan.verify("a", -1, "a", false))
        assertEquals(VoicePlan.REFUSED, VoicePlan.verify("a", 0, "b", false))
        assertEquals(VoicePlan.NOT_INSTALLED, VoicePlan.verify("a", 0, "a", true))
        assertEquals(null, VoicePlan.verify("a", 0, null, false))
    }

    @Test
    fun problemTextsAreRussianAndSaySoundsByDefault() {
        listOf(VoicePlan.MISSING, VoicePlan.NOT_INSTALLED, VoicePlan.OTHER_LANGUAGE, VoicePlan.REFUSED, VoicePlan.NO_NETWORK)
            .forEach { assertTrue(it, it.contains("по умолчанию")) }
    }

    @Test
    fun rateAndPitchAreClamped() {
        assertEquals(0.5f, VoicePlan.rate(0.1f))
        assertEquals(2.0f, VoicePlan.rate(9f))
        assertEquals(1f, VoicePlan.rate(Float.NaN))
        assertEquals(0.9f, VoicePlan.rate(0.9f))
        assertEquals(1.2f, VoicePlan.pitch(1.2f))
    }
}
