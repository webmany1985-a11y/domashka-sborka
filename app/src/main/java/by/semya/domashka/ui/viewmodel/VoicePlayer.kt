package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.speech.SpeechOutput

/**
 * Озвучка поверх [SpeechOutput]: голос — дополнение, текст всегда виден на
 * экране, поэтому сбой синтезатора не превращается в ошибку для ребёнка.
 */
class VoicePlayer(private val output: SpeechOutput) {
    private val support = mutableMapOf<Language, LanguageSupport>()

    /** false — голоса для языка на телефоне нет (UNKNOWN считается «есть», пробуем). */
    suspend fun isAvailable(language: Language): Boolean {
        val known = support.getOrPut(language) {
            try {
                output.support(language)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                LanguageSupport.UNKNOWN
            }
        }
        return known != LanguageSupport.NOT_SUPPORTED
    }

    suspend fun speak(text: String, language: Language) {
        try {
            output.speak(text, language)
        } catch (e: Exception) {
            e.rethrowIfCancelled()
        }
    }

    fun stop() = output.stop()

    /**
     * Синтезатор — один на приложение (AppContainer), а release() у него
     * окончательный: после него голос молчал бы на всех следующих экранах.
     * Поэтому экран при уходе только останавливает речь.
     */
    fun release() = output.stop()
}
