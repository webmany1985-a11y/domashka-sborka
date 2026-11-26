package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.ai.PoemText
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.poem.PoemEvent
import by.semya.domashka.core.poem.PoemRules
import by.semya.domashka.core.poem.PoemTracker
import by.semya.domashka.core.poem.PoemWord
import by.semya.domashka.core.poem.PoemWords
import by.semya.domashka.core.reading.ListeningPolicy
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.speech.SpeechInput
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class PoemStage { LOADING, NEED_PHOTO, READY, LISTENING, DONE }

/** Строка стихотворения на экране: слова с индексами в общем порядке. */
data class PoemLine(val words: List<Pair<Int, PoemWord>>)

data class PoemUiState(
    val stage: PoemStage = PoemStage.LOADING,
    val subjectName: String = "",
    val task: String = "",
    val title: String = "",
    val lines: List<PoemLine> = emptyList(),
    /** Сколько слов уже рассказано (следующее ожидаемое). */
    val position: Int = 0,
    /** Слова с ошибкой или подсказкой — выделяются. */
    val flagged: Set<Int> = emptySet(),
    /** Показать весь текст (подглядеть); иначе — только рассказанное. */
    val showText: Boolean = false,
    /** Последняя правка или подсказка — крупно на экране. */
    val prompt: String? = null,
    /** Что сейчас слышно (промежуточный текст распознавателя). */
    val heard: String = "",
    val speaking: Boolean = false,
    val mistakes: Int = 0,
    val hints: Int = 0,
    val result: String? = null,
    val error: String? = null,
)

/**
 * «Стихотворение наизусть» (сборка 75). Текст — со страницы учебника по заданию дневника (не нашлась —
 * фото страницы), стихотворение выделяет модель ([findPoem]). Слушание непрерывное: распознаватель
 * перезапускается после каждой паузы и после речи телефона, место в стихотворении хранит [PoemTracker].
 * Ошибка или пропуск — слушание на время останавливается, телефон говорит правильное слово, слушание
 * продолжается; пауза дольше [PoemRules.hintAfterMs] — подсказка; «начал сначала» — прогресс с начала.
 */
class PoemViewModel(
    private val savedState: SavedStateHandle,
    private val loadEntry: suspend (String) -> DiaryEntry?,
    private val findPage: suspend (DiaryEntry) -> FoundTaskPage?,
    private val pageImage: suspend (bookId: String, pdfPage: Int) -> PageImage?,
    private val findPoem: suspend (task: String, language: Language, pageText: String?, image: PageImage?) -> PoemText,
    private val speechInput: SpeechInput,
    /** Произнести и дождаться конца речи. */
    private val speak: suspend (String, Language) -> Unit,
    private val stopVoice: () -> Unit = {},
    private val rules: PoemRules = PoemRules(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Шаг проверки паузы; в тестах — вручную через [checkPause]. */
    private val tickMs: Long = 500,
) : ViewModel() {
    private val diaryId: String = savedState.get<String>(DiaryCheckViewModel.ARG_DIARY_ID).orEmpty()
    private val _state = MutableStateFlow(PoemUiState())
    val state: StateFlow<PoemUiState> = _state.asStateFlow()

    private var language = Language.RU
    private var entry: DiaryEntry? = null
    private var poem: PoemText? = null
    private var tracker: PoemTracker? = null

    /** Слушание идёт (ребёнок не нажал «Стоп» и стихотворение не закончено). */
    private var active = false
    /** Распознаватель останавливается, чтобы телефон сказал [queue]. */
    private var pausing = false
    private val queue = mutableListOf<String>()
    private var ticker: Job? = null

    init {
        viewModelScope.launch { speechInput.events.collect(::onSpeech) }
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val e = try {
            withContext(io) { loadEntry(diaryId) }
        } catch (x: Exception) {
            x.rethrowIfCancelled()
            null
        }
        if (e == null) {
            _state.update { it.copy(stage = PoemStage.NEED_PHOTO, error = "Задание не найдено в дневнике — сфотографируй страницу со стихотворением.") }
            return
        }
        entry = e
        language = DiaryCheckViewModel.languageOf(e)
        _state.update { it.copy(subjectName = e.subjectName, task = e.text.trim()) }
        val found = try {
            withContext(io) { findPage(e) }
        } catch (x: Exception) {
            x.rethrowIfCancelled()
            null
        }
        if (found == null) {
            _state.update { it.copy(stage = PoemStage.NEED_PHOTO, error = null) }
            return
        }
        val image = if ((found.text?.trim()?.length ?: 0) < 40) {
            try {
                withContext(io) { pageImage(found.bookId, found.pdfPage) }
            } catch (x: Exception) {
                x.rethrowIfCancelled()
                null
            }
        } else null
        extract(found.text, image)
    }

    private suspend fun extract(text: String?, image: PageImage?) {
        _state.update { it.copy(stage = PoemStage.LOADING, error = null) }
        try {
            val p = withContext(io) { findPoem(_state.value.task, language, text, image) }
            poem = p
            _state.update { it.copy(stage = PoemStage.READY, title = p.title, lines = linesOf(p.text), error = null) }
        } catch (x: Exception) {
            x.rethrowIfCancelled()
            _state.update {
                it.copy(stage = PoemStage.NEED_PHOTO, error = (x.message ?: "Не получилось найти стихотворение.") + " Можно сфотографировать страницу.")
            }
        }
    }

    /** Фото страницы со стихотворением. */
    fun onPagePhoto(load: suspend () -> PageImage) {
        if (_state.value.stage != PoemStage.NEED_PHOTO) return
        _state.update { it.copy(stage = PoemStage.LOADING, error = null) }
        viewModelScope.launch {
            val image = try {
                withContext(io) { load() }
            } catch (x: Exception) {
                x.rethrowIfCancelled()
                _state.update { it.copy(stage = PoemStage.NEED_PHOTO, error = x.message ?: "Фото не открылось.") }
                return@launch
            }
            extract(null, image)
        }
    }

    fun toggleText() = _state.update { it.copy(showText = !it.showText) }

    /** «Рассказывать» (разрешение на микрофон уже есть) и «Ещё раз» после конца. */
    fun start() {
        val p = poem ?: return
        if (active) return
        val t = PoemTracker(p.text, clock(), rules)
        tracker = t
        active = true
        pausing = false
        queue.clear()
        _state.update {
            it.copy(stage = PoemStage.LISTENING, position = 0, flagged = emptySet(), prompt = null, heard = "", mistakes = 0, hints = 0, result = null, error = null)
        }
        speechInput.start(language, continuous = true)
        ticker?.cancel()
        if (tickMs > 0) {
            ticker = viewModelScope.launch {
                while (isActive) {
                    delay(tickMs)
                    checkPause()
                }
            }
        }
    }

    /** Проверка паузы: подсказка следующего слова. */
    fun checkPause() {
        val t = tracker ?: return
        if (!active || pausing || _state.value.speaking) return
        t.tick(clock())?.let { handle(listOf(it)) }
    }

    /** «Стоп»: слушание прекращается, место сохраняется до «Рассказывать». */
    fun stop() {
        if (!active) return
        active = false
        queue.clear()
        pausing = false
        ticker?.cancel()
        stopVoice()
        speechInput.stop()
        _state.update { it.copy(stage = PoemStage.READY, speaking = false, heard = "") }
    }

    fun onMicDenied() = _state.update { it.copy(error = "Нужен доступ к микрофону — разреши его, чтобы рассказать стихотворение.") }

    private fun onSpeech(event: SpeechEvent) {
        val t = tracker ?: return
        when (event) {
            SpeechEvent.Listening -> Unit
            is SpeechEvent.Partial -> {
                _state.update { it.copy(heard = event.text) }
                if (active) handle(t.onPartial(event.text, clock()))
            }
            is SpeechEvent.Chunk -> {
                _state.update { it.copy(heard = "") }
                if (active) handle(t.onFinal(event.text, clock()))
            }
            is SpeechEvent.Failed -> {
                // Долгая тишина или сбой сети распознавателя — слушание не прерывается, если ребёнок не нажал «Стоп»
                if (active && (event.message == ListeningPolicy.MSG_GAVE_UP || event.message == ListeningPolicy.MSG_RECOGNIZER_FAULT)) {
                    resume()
                } else if (active) {
                    active = false
                    ticker?.cancel()
                    _state.update { it.copy(stage = PoemStage.READY, error = event.message) }
                }
            }
            SpeechEvent.Stopped -> if (active) resume()
        }
    }

    /** Распознаватель остановился: сказать накопленное, затем слушать дальше с того же места. */
    private fun resume() {
        val t = tracker ?: return
        val say = queue.joinToString(". ")
        queue.clear()
        pausing = false
        viewModelScope.launch {
            if (say.isNotEmpty()) {
                _state.update { it.copy(speaking = true) }
                try {
                    speak(say, language)
                } catch (x: Exception) {
                    x.rethrowIfCancelled()
                } finally {
                    _state.update { it.copy(speaking = false) }
                }
            }
            t.touch(clock())
            if (active && !t.finished) {
                t.newSession()
                speechInput.start(language, continuous = true)
            }
        }
    }

    private fun handle(events: List<PoemEvent>) {
        val t = tracker ?: return
        if (events.isEmpty()) return
        var prompt = _state.value.prompt
        var needPause = false
        for (e in events) {
            when (e) {
                is PoemEvent.Correct -> prompt = null
                is PoemEvent.Wrong -> {
                    queue += correctWord(e.expected); prompt = "Правильно: «${e.expected}»"; needPause = true
                }
                is PoemEvent.Skipped -> {
                    queue += skippedWord(e.expected); prompt = "Пропущено: «${e.expected}»"; needPause = true
                }
                is PoemEvent.Hint -> {
                    queue += hintWords(e.text); prompt = "Подсказка: «${e.text}»"; needPause = true
                }
                PoemEvent.Restarted -> prompt = "Начал сначала — слушаю"
                is PoemEvent.Finished -> {
                    val text = finishedText(e)
                    _state.update { it.copy(result = text) }
                    queue += text
                    active = false
                    ticker?.cancel()
                    needPause = true
                }
            }
        }
        _state.update {
            it.copy(
                position = t.position, flagged = t.flagged, mistakes = t.mistakes, hints = t.hints, prompt = prompt,
                stage = if (t.finished) PoemStage.DONE else it.stage,
            )
        }
        if (needPause && !pausing) {
            pausing = true
            speechInput.stop()
            if (!active) {
                // Конец: слушание больше не нужно, итог — голосом
                val say = queue.joinToString(". ")
                queue.clear()
                viewModelScope.launch {
                    _state.update { it.copy(speaking = true) }
                    try {
                        speak(say, language)
                    } catch (x: Exception) {
                        x.rethrowIfCancelled()
                    } finally {
                        _state.update { it.copy(speaking = false) }
                    }
                }
            }
        }
    }

    private fun correctWord(w: String) = if (language == Language.BE) "Правільна — $w" else "Правильно — $w"
    private fun skippedWord(w: String) = if (language == Language.BE) "Прапусціў — $w" else "Пропустил — $w"
    private fun hintWords(w: String) = if (language == Language.BE) "Падказка: $w" else "Подсказка: $w"

    private fun finishedText(e: PoemEvent.Finished): String {
        val be = language == Language.BE
        val clean = e.mistakes == 0 && e.hints == 0
        return when {
            clean && be -> "Малайчына! Верш расказаны без памылак."
            clean -> "Молодец! Стихотворение рассказано без ошибок."
            be -> "Верш расказаны да канца. Памылак: ${e.mistakes}, падказак: ${e.hints}. Паспрабуй яшчэ раз."
            else -> "Стихотворение рассказано до конца. Ошибок: ${e.mistakes}, подсказок: ${e.hints}. Попробуй ещё раз."
        }
    }

    override fun onCleared() {
        active = false
        ticker?.cancel()
        stopVoice()
        speechInput.stop()
        speechInput.release()
    }

    companion object {
        fun linesOf(text: String): List<PoemLine> {
            var i = 0
            return text.lines().filter { it.isNotBlank() }.map { line ->
                PoemLine(PoemWords.split(line).map { w -> (i++) to w })
            }
        }
    }
}
