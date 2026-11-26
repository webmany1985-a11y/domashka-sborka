package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.ai.ChatTurn
import by.semya.domashka.core.ai.HomeworkAssistant
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.speech.SpeechInput
import by.semya.domashka.speech.SpeechOutput
import by.semya.domashka.ui.LessonSession
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChatUiState(
    val turns: List<ChatTurn> = emptyList(),
    val listening: Boolean = false,
    val partial: String = "",
    val thinking: Boolean = false,
    val speaking: Boolean = false,
    val notice: UiText? = null,
    val voiceNotice: UiText? = null,
    val canTryAnyway: Boolean = false,
    val error: UiError? = null,
)

/** Беседа «Спросить» (критерии 7–8): вопрос голосом, ответ на экране и вслух. */
class ChatViewModel(
    private val assistant: HomeworkAssistant,
    private val speechInput: SpeechInput,
    speechOutput: SpeechOutput,
    private val settings: SettingsSource,
    private val session: LessonSession,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    journal: JournalSink = JournalSink.NONE,
    clock: () -> Long = System::currentTimeMillis,
    newId: () -> String = { java.util.UUID.randomUUID().toString() },
    /** Ученики: модель обращается к ребёнку по имени выбранного. null — имя из настроек (старые тесты). */
    private val pupils: by.semya.domashka.core.pupil.PupilStore? = null,
) : ViewModel() {

    private val log = JournalWriter(journal, clock, newId)
    private val voice = VoicePlayer(speechOutput)

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state

    private var listeningNow = false
    private val chunks = mutableListOf<String>()
    private var speakJob: Job? = null
    private var forced = false

    init {
        viewModelScope.launch { speechInput.events.collect(::onSpeech) }
        // Беседа общая со сферой на главном экране: её реплики видны здесь (сборка 35)
        _state.update { it.copy(turns = by.semya.domashka.sphere.Conversation.turns.value) }
    }

    /** Язык занятия, если оно было в этой сессии, иначе язык «Спросить» из настроек. */
    private fun language(): Language {
        val task = session.task.value
        return if (task.text.isNotBlank()) task.language else settings.settings.value.defaultLanguage
    }

    /** Нажат микрофон (разрешение выдано). */
    fun startListening() = startListening(force = false)

    /** «Попробовать всё равно»: телефон не знает язык, но служба распознавания может его уметь. */
    fun startListeningAnyway() = startListening(force = true)

    private fun startListening(force: Boolean) {
        val s = _state.value
        if (listeningNow || s.thinking) return
        viewModelScope.launch {
            _state.update { it.copy(notice = null, error = null, canTryAnyway = false) }
            val language = language()
            val support = if (force) LanguageSupport.UNKNOWN else try {
                speechInput.support(language)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                LanguageSupport.UNKNOWN
            }
            if (support == LanguageSupport.NOT_SUPPORTED) {
                _state.update {
                    it.copy(
                        notice = UiText.Res(
                            if (language == Language.BE) R.string.chat_not_supported_be
                            else R.string.chat_not_supported_ru,
                        ),
                        canTryAnyway = true,
                    )
                }
                return@launch
            }
            forced = force
            stopSpeaking()
            chunks.clear()
            listeningNow = true
            _state.update { it.copy(listening = true, partial = "") }
            speechInput.start(language, continuous = false)
        }
    }

    /** Ребёнок закончил говорить раньше паузы. */
    fun stopListening() {
        if (listeningNow) speechInput.stop()
    }

    /** Вопрос напечатан (запасной путь, если речь не распознаётся). */
    fun ask(text: String) {
        val question = text.trim()
        if (question.isEmpty() || _state.value.thinking) return
        stopSpeaking()
        _state.update { it.copy(turns = it.turns + ChatTurn(ChatTurn.Role.CHILD, question), notice = null) }
        by.semya.domashka.sphere.Conversation.add(ChatTurn(ChatTurn.Role.CHILD, question), System.currentTimeMillis())
        log.childSaid(question)
        requestReply()
    }

    private fun requestReply() {
        _state.update { it.copy(thinking = true, error = null) }
        val history = _state.value.turns
        val language = language()
        viewModelScope.launch {
            try {
                val name = pupils?.selected?.value?.name ?: settings.settings.value.childName
                val task = session.task.value
                val reply = withContext(io) { assistant.chat(history, task, name, language) }
                _state.update {
                    it.copy(turns = it.turns + ChatTurn(ChatTurn.Role.ASSISTANT, reply), thinking = false)
                }
                by.semya.domashka.sphere.Conversation.add(ChatTurn(ChatTurn.Role.ASSISTANT, reply), System.currentTimeMillis())
                log.assistantSaid(reply)
                speak(reply, language)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(thinking = false, error = UiError(e.toUiText())) }
            }
        }
    }

    fun retry() {
        if (_state.value.error == null) return
        if (_state.value.turns.lastOrNull()?.role == ChatTurn.Role.CHILD) requestReply()
        else _state.update { it.copy(error = null) }
    }

    fun onMicDenied() {
        _state.update { it.copy(notice = UiText.Res(R.string.mic_denied)) }
    }

    fun repeat(text: String) = speak(text, language())

    private fun speak(text: String, language: Language) {
        stopSpeaking()
        speakJob = viewModelScope.launch {
            if (!voice.isAvailable(language)) {
                _state.update {
                    it.copy(
                        voiceNotice = UiText.Res(
                            if (language == Language.BE) R.string.voice_not_supported_be
                            else R.string.voice_not_supported_ru,
                        ),
                    )
                }
                return@launch
            }
            _state.update { it.copy(speaking = true, voiceNotice = null) }
            try {
                voice.speak(text, language)
            } finally {
                _state.update { it.copy(speaking = false) }
            }
        }
    }

    /** Кнопка «Тише». */
    fun stopSpeaking() {
        speakJob?.cancel()
        speakJob = null
        voice.stop()
        _state.update { if (it.speaking) it.copy(speaking = false) else it }
    }

    private fun onSpeech(event: SpeechEvent) {
        if (!listeningNow) return
        when (event) {
            SpeechEvent.Listening -> _state.update { it.copy(listening = true) }
            is SpeechEvent.Partial -> _state.update { it.copy(partial = event.text) }
            is SpeechEvent.Chunk -> chunks += event.text
            is SpeechEvent.Failed -> {
                listeningNow = false
                log.error(JournalWriter.OP_SPEECH_ERROR, event.message)
                val wasForced = forced
                forced = false
                _state.update {
                    it.copy(
                        listening = false,
                        partial = "",
                        notice = if (wasForced) UiText.Res(
                            if (language() == Language.BE) R.string.chat_not_supported_be
                            else R.string.chat_not_supported_ru,
                        ) else it.notice,
                        error = UiError(UiText.Raw(event.message), canRetry = false),
                    )
                }
            }
            SpeechEvent.Stopped -> {
                listeningNow = false
                val text = chunks.joinToString(" ").trim().ifBlank { _state.value.partial.trim() }
                _state.update { it.copy(listening = false, partial = "") }
                if (text.isBlank()) _state.update { it.copy(notice = UiText.Res(R.string.answer_not_heard)) }
                else ask(text)
            }
        }
    }

    override fun onCleared() {
        speechInput.stop()
        voice.stop()
        speechInput.release()
        voice.release()
    }
}
