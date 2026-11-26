package by.semya.domashka.speech

import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import kotlinx.coroutines.flow.Flow

// Зона dannye. Контракт задан архитектором; ui работает только с интерфейсами.

/** Что слышит распознаватель. */
sealed interface SpeechEvent {
    /** Микрофон открыт, можно говорить. */
    data object Listening : SpeechEvent

    /** Текущий незавершённый фрагмент — для живого показа на экране. */
    data class Partial(val text: String) : SpeechEvent

    /** Итоговый фрагмент одного сеанса распознавателя (между паузами). */
    data class Chunk(val text: String) : SpeechEvent

    /** Остановка с понятным текстом: нет разрешения, нет службы, язык не поддерживается. */
    data class Failed(val message: String) : SpeechEvent

    /** Слушание закончено (после stop() — когда пришёл последний Chunk). */
    data object Stopped : SpeechEvent
}

/**
 * Системный SpeechRecognizer. Создание, вызовы и уничтожение — на главном
 * потоке (требование Android); реализация переключается сама.
 */
interface SpeechInput {
    val events: Flow<SpeechEvent>

    /** Громкость голоса 0..1 — пульс сферы, пока она слушает (сборка 35). По умолчанию тишина. */
    val level: kotlinx.coroutines.flow.StateFlow<Float> get() = SILENT

    companion object {
        val SILENT: kotlinx.coroutines.flow.StateFlow<Float> = kotlinx.coroutines.flow.MutableStateFlow(0f)
    }

    /**
     * Поддерживает ли распознаватель язык занятия. На Android 13+ —
     * SpeechRecognizer.checkRecognitionSupport (API 33); ниже —
     * RecognizerIntent.getVoiceDetailsIntent + EXTRA_SUPPORTED_LANGUAGES.
     * Не ответил — UNKNOWN.
     */
    suspend fun support(language: Language): LanguageSupport

    /**
     * @param continuous true — чтение: после паузы распознаватель
     *   перезапускается (решает core ListeningPolicy), пока не вызван stop();
     *   false — одна фраза (ответ на вопрос, вопрос в «Спросить»).
     */
    fun start(language: Language, continuous: Boolean)

    /** Закончить: дождаться последнего Chunk, затем Stopped. */
    fun stop()

    /** Освободить распознаватель (ViewModel.onCleared). */
    fun release()
}

/** Синтез речи — системный TextToSpeech. */
interface SpeechOutput {
    /**
     * Есть ли голос для языка: TextToSpeech.isLanguageAvailable(Locale).
     * Для be-BY голоса на телефоне может не быть — тогда экран показывает
     * текст без озвучки (решение — за ui).
     */
    suspend fun support(language: Language): LanguageSupport

    /** Произнести и вернуться по окончании; отмена корутины прерывает речь. */
    suspend fun speak(text: String, language: Language)

    fun stop()

    fun release()

    /**
     * Голоса телефона для языка (задача v2, критерий 1). Пусто — голосов нет
     * или движок не запустился.
     */
    suspend fun voices(language: Language): List<VoiceOption> = emptyList()

    /**
     * Почему выбранный в настройках голос для языка не применён (удалён,
     * сетевой без сети); null — применён или выбран голос по умолчанию.
     */
    fun voiceProblem(language: Language): String? = null
}

/** Голос синтеза для выбора в настройках. */
data class VoiceOption(
    /** Voice.name — сохраняется в Settings.voiceRu/voiceBe. */
    val id: String,
    /** Понятное название: «Голос 1 (женский)», «Голос 2, нужен интернет». */
    val title: String,
    val needsNetwork: Boolean,
)
