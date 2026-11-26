package by.semya.domashka.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsStoreTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    // Шифрованное хранилище в Robolectric не нужно: до него дело не доходит
    private fun store() = SettingsStore(context, SecureStore.get(context))

    @Test
    fun defaults() {
        val s = store().settings.value
        assertEquals("Иван", s.childName)
        assertEquals(Language.RU, s.defaultLanguage)
        assertNull(s.pinHash)
    }

    @Test
    fun settingsSurviveRestart() {
        store().update {
            it.copy(
                childName = "Миша",
                defaultLanguage = Language.BE,
                serviceTitle = "aiai.by",
                protocol = AiProtocol.ANTHROPIC,
                baseUrl = "https://example.test/v1",
                visionModel = "vision-x",
                chatModel = "chat-y",
            )
        }
        val after = store().settings.value // новый экземпляр читает из SharedPreferences
        assertEquals("Миша", after.childName)
        assertEquals(Language.BE, after.defaultLanguage)
        assertEquals("aiai.by", after.serviceTitle)
        assertEquals(AiProtocol.ANTHROPIC, after.protocol)
        assertEquals("https://example.test/v1", after.baseUrl)
        assertEquals("vision-x", after.visionModel)
        assertEquals("chat-y", after.chatModel)
    }

    @Test
    fun keysAreFieldNamesAndNoSecrets() {
        store().update { it.copy(childName = "Ася") }
        val prefs = context.getSharedPreferences("domashka", Context.MODE_PRIVATE)
        assertEquals("Ася", prefs.getString("childName", null))
        assertFalse(prefs.all.keys.any { it.contains("api", ignoreCase = true) || it.contains("token", ignoreCase = true) })
    }

    @Test
    fun corruptValuesFallBackToDefaults() {
        context.getSharedPreferences("domashka", Context.MODE_PRIVATE).edit()
            .putString("protocol", "НЕИЗВЕСТНО").putString("defaultLanguage", "??").putString("childName", " ").commit()
        val s = store().settings.value
        assertEquals(AiProtocol.OPENAI_COMPATIBLE, s.protocol)
        assertEquals(Language.RU, s.defaultLanguage)
        assertEquals("Иван", s.childName)
    }

    @Test
    fun voiceSettingsDefaultAndSurviveRestart() {
        val d = store().settings.value
        assertNull(d.voiceRu)
        assertNull(d.voiceBe)
        assertEquals(0.9f, d.speechRate, 0f)
        assertEquals(1.0f, d.speechPitch, 0f)

        store().update { it.copy(voiceRu = "ru-ru-x-ruf-local", voiceBe = "be-by-x-bel-local", speechRate = 0.7f, speechPitch = 1.3f) }
        val after = store().settings.value
        assertEquals("ru-ru-x-ruf-local", after.voiceRu)
        assertEquals("be-by-x-bel-local", after.voiceBe)
        assertEquals(0.7f, after.speechRate, 0f)
        assertEquals(1.3f, after.speechPitch, 0f)

        // сброс на «по умолчанию» тоже сохраняется
        store().update { it.copy(voiceRu = null) }
        assertNull(store().settings.value.voiceRu)
        assertEquals("be-by-x-bel-local", store().settings.value.voiceBe)
    }

    @Test
    fun voiceSettingsKeysAreFieldNames() {
        store().update { it.copy(voiceRu = "v", speechRate = 1.1f) }
        val prefs = context.getSharedPreferences("domashka", Context.MODE_PRIVATE)
        assertEquals("v", prefs.getString("voiceRu", null))
        assertEquals(1.1f, prefs.getFloat("speechRate", 0f), 0f)
        assertTrue(prefs.contains("speechPitch"))
    }

    @Test
    fun corruptVoiceSettingsFallBackToDefaults() {
        context.getSharedPreferences("domashka", Context.MODE_PRIVATE).edit()
            .putString("speechRate", "быстро").putFloat("speechPitch", 99f).putString("voiceBe", " ").commit()
        val s = store().settings.value
        assertEquals(0.9f, s.speechRate, 0f)
        assertEquals(1.0f, s.speechPitch, 0f)
        assertNull(s.voiceBe)
    }
}
