package by.semya.domashka.sphere

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.ChatTurn
import by.semya.domashka.core.ai.HomeworkAssistant
import by.semya.domashka.core.ai.TaskContext
import by.semya.domashka.core.sphere.SphereTalk
import by.semya.domashka.core.sphere.SphereTalk.Decision
import by.semya.domashka.core.sphere.SphereTalk.Phase
import by.semya.domashka.core.sphere.SphereTalk.TapAction
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.speech.SpeechInput
import by.semya.domashka.speech.SpeechOutput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SphereState(
    val phase: Phase = Phase.IDLE,
    /** Что сейчас под сферой: услышанное или ответ. */
    val subtitle: String = "",
    /** Сказал ребёнок (последняя реплика) — мелко над ответом. */
    val asked: String = "",
    val error: String? = null,
)

/**
 * Говорящая сфера (задача 2026-10-29-domashka-novyj-vid): нажатие — слушать (конец фразы — 4 с тишины,
 * [SphereTalk]), вопрос — помощнику (Qwen), ответ — голосом; после ответа слушает дальше, тишина — одна
 * молчаливая попытка, потом сон. Нажатие во время ответа — замолчать. Сверки голоса нет.
 */
class SphereViewModel(
    private val assistant: HomeworkAssistant,
    private val speechInput: SpeechInput,
    private val speechOutput: SpeechOutput,
    private val childName: () -> String,
    private val language: () -> Language,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    private val _state = MutableStateFlow(SphereState())
    val state: StateFlow<SphereState> = _state
    /** Громкость голоса ребёнка — пульс сферы. */
    val micLevel: StateFlow<Float> = speechInput.level

    private val heard = StringBuilder()
    private var partial = ""
    private var heardAt: Long? = null
    private var windowAt = 0L
    private var retriesLeft = 0
    private var job: Job? = null

    init {
        viewModelScope.launch { speechInput.events.collect(::onSpeech) }
    }

    fun tap() {
        when (SphereTalk.tap(_state.value.phase, said())) {
            // «Слушаю» голосом и надписью — чтобы было понятно, когда говорить (пожелание пользователя 29.10.2026)
            TapAction.START -> {
                job?.cancel()
                _state.update { it.copy(phase = Phase.LISTEN, subtitle = "", error = null) }
                job = viewModelScope.launch {
                    runCatching { speechOutput.speak("Слушаю", language()) }
                    if (_state.value.phase == Phase.LISTEN) listen(followUp = false)
                }
            }
            TapAction.STOP_SPEAKING -> { job?.cancel(); speechOutput.stop(); _state.update { it.copy(phase = Phase.IDLE) } }
            TapAction.SEND_NOW -> send(said())
            TapAction.CANCEL -> { speechInput.stop(); job?.cancel(); _state.update { it.copy(phase = Phase.IDLE, subtitle = "") } }
            TapAction.IGNORE -> Unit
        }
    }

    /** Экран ушёл в фон: перестать слушать и говорить. */
    fun pause() {
        val ph = _state.value.phase
        if (ph == Phase.IDLE) return
        job?.cancel()
        if (ph == Phase.LISTEN) speechInput.stop()
        speechOutput.stop()
        _state.update { it.copy(phase = Phase.IDLE) }
    }

    /** Нет разрешения на микрофон. */
    fun micDenied() = _state.update { it.copy(error = "Разреши «Домашке» микрофон — иначе я не услышу.") }

    private fun said(): String = (heard.toString() + " " + partial).trim()

    private fun listen(followUp: Boolean) {
        job?.cancel()
        heard.clear(); partial = ""; heardAt = null
        windowAt = clock()
        if (!followUp) retriesLeft = SphereTalk.FOLLOW_UP_RETRIES
        _state.update { it.copy(phase = Phase.LISTEN, subtitle = if (followUp) it.subtitle else "", error = null) }
        // Одна фраза за раз (сборка 39): в непрерывном режиме распознаватель перезапускается после каждой паузы, и
        // микрофон включался по нескольку раз. Конец фразы — распознаватель (тишина) или 4 с тишины ниже.
        speechInput.start(language(), continuous = false)
        job = viewModelScope.launch {
            while (isActive && _state.value.phase == Phase.LISTEN) {
                delay(200)
                when (val d = SphereTalk.tick(clock(), windowAt, heardAt, said(), retriesLeft)) {
                    Decision.Wait -> Unit
                    is Decision.Send -> { send(d.text); return@launch }
                    // Пустое окно решает конец сеанса распознавателя ([onSpeech], Stopped)
                    Decision.Retry -> Unit
                    Decision.Sleep -> { speechInput.stop(); _state.update { it.copy(phase = Phase.IDLE) }; return@launch }
                }
            }
        }
    }

    private fun onSpeech(e: SpeechEvent) {
        if (_state.value.phase != Phase.LISTEN) return
        when (e) {
            is SpeechEvent.Partial -> { partial = e.text; heardAt = clock(); _state.update { it.copy(subtitle = said()) } }
            is SpeechEvent.Chunk -> { heard.append(' ').append(e.text); partial = ""; heardAt = clock(); _state.update { it.copy(subtitle = said()) } }
            is SpeechEvent.Failed -> phraseEnded(e.message)
            SpeechEvent.Stopped -> phraseEnded(null)
            SpeechEvent.Listening -> Unit
        }
    }

    /**
     * Распознаватель закончил сеанс: сказано — вопрос; тишина («не расслышал») — одна молчаливая повторная попытка,
     * потом сон. Сбой службы распознавания показывается, только когда попытки кончились.
     */
    private var endedAt = 0L

    private fun phraseEnded(error: String?) {
        if (_state.value.phase != Phase.LISTEN) return
        // «Не расслышал» приходит парой: сбой и следом конец сеанса — второе не считается
        if (clock() - endedAt < 1_500) return
        endedAt = clock()
        val t = said()
        when {
            t.isNotBlank() -> send(t)
            retriesLeft > 0 -> { retriesLeft--; windowAt = clock(); speechInput.start(language(), continuous = false) }
            else -> { job?.cancel(); _state.update { it.copy(phase = Phase.IDLE, error = error?.takeIf { e -> !e.contains("расслыш") }) } }
        }
    }

    private fun send(text: String) {
        speechInput.stop()
        job?.cancel()
        val now = clock()
        val history = Conversation.forModel(now) + ChatTurn(ChatTurn.Role.CHILD, text)
        Conversation.add(ChatTurn(ChatTurn.Role.CHILD, text), now)
        _state.update { it.copy(phase = Phase.THINK, asked = text, subtitle = "") }
        job = viewModelScope.launch {
            val reply = try {
                withContext(Dispatchers.IO) { assistant.chat(history, TaskContext(), childName(), language()) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update { it.copy(phase = Phase.IDLE, error = runCatching { e.message }.getOrNull() ?: "Помощник не ответил.") }
                return@launch
            }
            Conversation.add(ChatTurn(ChatTurn.Role.ASSISTANT, reply), clock())
            _state.update { it.copy(phase = Phase.SPEAK, subtitle = reply) }
            runCatching { speechOutput.speak(reply, language()) }
            if (_state.value.phase == Phase.SPEAK) listen(followUp = true)
        }
    }

    override fun onCleared() {
        job?.cancel()
        if (_state.value.phase == Phase.LISTEN) speechInput.stop()
        speechOutput.stop()
    }
}
