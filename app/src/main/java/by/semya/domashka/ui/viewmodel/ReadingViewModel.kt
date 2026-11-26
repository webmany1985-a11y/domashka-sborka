package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.ai.AnswerVerdict
import by.semya.domashka.core.ai.HomeworkAssistant
import by.semya.domashka.core.ai.PageContent
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.ai.TaskContext
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.history.HistoryStore
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.core.lesson.QuestionResult
import by.semya.domashka.core.lesson.LessonRecord
import by.semya.domashka.core.lesson.QuestionFlow
import by.semya.domashka.core.lesson.QuestionFlowState
import by.semya.domashka.core.lesson.QuestionSource
import by.semya.domashka.core.lesson.QuestionStep
import by.semya.domashka.core.lesson.QuestionTransition
import by.semya.domashka.core.reading.ReadingAligner
import by.semya.domashka.core.reading.ReadingResult
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.speech.SpeechInput
import by.semya.domashka.speech.SpeechOutput
import by.semya.domashka.ui.LessonSession
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** Шаги занятия: страница → правка текста → чтение → результат → вопросы → итог. */
enum class ReadingStep { PHOTO, EDIT, READING, RESULT, QUESTIONS, DONE }

/** Откуда взят отрывок: книга из «Моих книг». Номера — с нуля, на экране прибавляется единица. */
data class BookRef(
    val title: String,
    val chapter: Int,
    val chapterTitle: String,
    val fragment: Int,
    val fragmentCount: Int,
    val hasNext: Boolean,
    /** Печатные страницы учебника: «12» или «12–13»; null — у отрывка номера нет. */
    val pages: String? = null,
)

data class ReadingUiState(
    val step: ReadingStep = ReadingStep.PHOTO,
    val childName: String = "",
    // страница и текст
    val recognizing: Boolean = false,
    val text: String = "",
    val language: Language = Language.RU,
    val pageQuestions: List<String> = emptyList(),
    /** Словарные пояснения учебника: показываются под текстом, в сверку не входят. */
    val glossary: List<String> = emptyList(),
    /** Текст, который ребёнок или родитель только что скопировал кнопкой «Копировать»; на экране — «Скопировано». */
    val copiedText: String? = null,
    /** Занятие по отрывку книги; null — фото или набранный текст. */
    val book: BookRef? = null,
    val bookLoading: Boolean = false,
    // чтение
    val listening: Boolean = false,
    val partial: String = "",
    val finishing: Boolean = false,
    /** «Проверка чтения» (литература, 2 класс): скорость на ходу и сравнение с нормой. */
    val check: Boolean = false,
    /** Сколько слов текста уже пройдено — они подсвечиваются по мере чтения. */
    val liveReached: Int = 0,
    /** Скорость на ходу, слов в минуту; 0 — ещё не считается. */
    val liveWpm: Int = 0,
    /** Конец подсвеченной части текста (индекс знака). */
    val liveEnd: Int = 0,
    /** Норма для [check]: «норма 2 класса, 1 полугодие — 40–50». */
    val normNote: String? = null,
    /** Итог сравнения с нормой после чтения. */
    val normLine: String? = null,
    // результат
    val result: ReadingResult? = null,
    val feedback: String? = null,
    val feedbackLoading: Boolean = false,
    // вопросы
    val questionsLoading: Boolean = false,
    val flow: QuestionFlowState? = null,
    /** Номер показанного вопроса: после верного ответа поток уже ушёл вперёд, а на экране ещё старый. */
    val shownIndex: Int = 0,
    val answerListening: Boolean = false,
    val answerPartial: String = "",
    val spokenAnswer: String = "",
    val checking: Boolean = false,
    val lastStep: QuestionStep? = null,
    // общее
    val speaking: Boolean = false,
    /** Подсказка ребёнку или родителю: нет голоса, не расслышал, нет доступа к микрофону. */
    val notice: UiText? = null,
    val voiceNotice: UiText? = null,
    /** Телефон ответил «язык не поддерживается», но служба может уметь — даём попробовать. */
    val canTryAnyway: Boolean = false,
    val error: UiError? = null,
    val saved: Boolean = false,
) {
    /** На последний ответ получен вердикт, поток ушёл дальше — ждём «Следующий вопрос». */
    val answerSettled: Boolean
        get() = lastStep is QuestionStep.Praise || lastStep is QuestionStep.MoveOn

    val shownQuestion: String? get() = flow?.questions?.getOrNull(shownIndex)
}

/**
 * Всё занятие чтения в одной ViewModel: поворот экрана состояния не теряет.
 * Зависимости — интерфейсы; сверка и шаг вопросов подставляются параметрами,
 * чтобы тесты не зависели от чужих реализаций.
 */
class ReadingViewModel(
    private val savedState: SavedStateHandle,
    private val assistant: HomeworkAssistant,
    private val speechInput: SpeechInput,
    speechOutput: SpeechOutput,
    private val historyStore: HistoryStore,
    private val settings: SettingsSource,
    private val session: LessonSession,
    private val aligner: (String, List<String>, Long) -> ReadingResult = ReadingAligner::align,
    private val questionStep: (QuestionFlowState, String, AnswerVerdict) -> QuestionTransition =
        QuestionFlow::onAnswer,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Сколько ждать последний фрагмент после «Я дочитал», прежде чем подвести итог без него. */
    private val finishWaitMs: Long = FINISH_WAIT_MS,
    /** «Мои книги»; null — книг в этой сборке нет (старые тесты, превью). */
    private val library: BookShelf? = null,
    journal: JournalSink = JournalSink.NONE,
    /** Буфер обмена для кнопки «Копировать» у пояснений; null — копирования нет (старые тесты, превью). */
    private val copier: TextCopier? = null,
    /** Ученики: имя ребёнка в отзыве и приветствии — выбранного ученика. null — имя из настроек (старые тесты). */
    private val pupils: by.semya.domashka.core.pupil.PupilStore? = null,
) : ViewModel() {

    private fun currentChildName(): String = pupils?.selected?.value?.name ?: settings.settings.value.childName

    private val log = JournalWriter(journal, clock)
    private var book: Book? = null

    private val voice = VoicePlayer(speechOutput)

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<ReadingUiState> = _state

    private enum class InputMode { NONE, READING, ANSWER }

    private var inputMode = InputMode.NONE
    private val readingChunks = mutableListOf<String>()
    private val answerChunks = mutableListOf<String>()
    private var readingStartedAt = 0L
    private var readingDurationMs = 0L
    private var lessonStartedAt = 0L
    private var pendingImage: PageImage? = null
    private var retryAction: (() -> Unit)? = null
    private var speakJob: Job? = null
    /** Запуск после «Попробовать всё равно»: сбой тогда — окончательное сообщение о языке. */
    private var forced = false

    init {
        viewModelScope.launch {
            if (pupils != null) pupils.selected.collect { p -> _state.update { it.copy(childName = p.name) } }
            else settings.settings.collect { s -> _state.update { it.copy(childName = s.childName) } }
        }
        viewModelScope.launch { speechInput.events.collect(::onSpeech) }
        // Экран открыт из «Моих книг»: адрес отрывка пришёл аргументами навигации
        val bookId = savedState.get<String>(KEY_BOOK_ID)
        if (library != null && bookId != null) {
            val chapter = savedState.get<Int>(KEY_CHAPTER) ?: 0
            val fragment = savedState.get<Int>(KEY_FRAGMENT) ?: 0
            // После «убийства» процесса текст уже восстановлен — только подгружаем книгу для «Следующего отрывка»
            openBook(bookId, chapter, fragment, show = _state.value.text.isBlank())
        }
    }

    private val checkMode: Boolean = savedState.get<Boolean>(KEY_CHECK) == true

    private fun norm(): by.semya.domashka.core.reading.ReadingNorm.Range {
        val st = settings.settings.value
        val n = by.semya.domashka.core.reading.ReadingNorm
        return n.forDate(today(), n.parse(st.readingNormH1) ?: n.DEFAULT_H1, n.parse(st.readingNormH2) ?: n.DEFAULT_H2)
    }

    private fun today(): java.time.LocalDate =
        java.time.Instant.ofEpochMilli(clock()).atZone(java.time.ZoneId.systemDefault()).toLocalDate()

    private fun normNote(): String? = if (!checkMode) null else
        "Норма 2 класса, ${by.semya.domashka.core.reading.ReadingNorm.half(today())} полугодие — ${norm()} слов в минуту"

    /** Подсветка прочитанного и скорость на ходу: по услышанному целиком и текущему кусочку. */
    private fun updateLive(partial: String) {
        val s = _state.value
        if (s.step != ReadingStep.READING) return
        val heard = readingChunks + listOfNotNull(partial.takeIf { it.isNotBlank() })
        val live = runCatching {
            by.semya.domashka.core.reading.ReadingNorm.live(s.text, heard, clock() - readingStartedAt)
        }.getOrNull() ?: return
        _state.update { it.copy(liveReached = maxOf(it.liveReached, live.reached), liveWpm = live.wpm, liveEnd = maxOf(it.liveEnd, live.reachedEnd)) }
    }

    private fun initialState(): ReadingUiState {
        // После «убийства» процесса возвращаем хотя бы правку текста
        val text = savedState.get<String>(KEY_TEXT).orEmpty()
        val language = Language.from(savedState.get<String>(KEY_LANGUAGE))
        val check = savedState.get<Boolean>(KEY_CHECK) == true
        return if (text.isBlank()) ReadingUiState(childName = currentChildName(), check = check)
        else ReadingUiState(
            check = check,
            step = ReadingStep.EDIT,
            childName = currentChildName(),
            text = text,
            language = language,
            pageQuestions = savedState.get<ArrayList<String>>(KEY_PAGE_QUESTIONS).orEmpty(),
            glossary = savedState.get<ArrayList<String>>(KEY_GLOSSARY).orEmpty(),
        )
    }

    // ---- книга ----------------------------------------------------------

    private fun openBook(id: String, chapter: Int, fragment: Int, show: Boolean) {
        val shelf = library ?: return
        if (show) _state.update { it.copy(bookLoading = true, error = null, notice = null) }
        retryAction = { openBook(id, chapter, fragment, show) }
        viewModelScope.launch {
            try {
                val opened = withContext(io) { shelf.open(id) }
                book = opened
                retryAction = null
                _state.update { it.copy(bookLoading = false) }
                if (show) openFragment(chapter, fragment) else refreshBookRef(chapter, fragment)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(bookLoading = false, error = UiError(e.fileErrorText(R.string.book_open_failed))) }
            }
        }
    }

    private val lastChapter: Int get() = savedState.get<Int>(KEY_LAST_CHAPTER) ?: -1
    private val lastFragment: Int get() = savedState.get<Int>(KEY_LAST_FRAGMENT) ?: -1

    /** Отрывки книги от (c1, f1) до (c2, f2) включительно, в порядке книги; пустые страницы-сканы пропускаются, если отрывков больше одного. */
    private fun rangeOf(b: Book, c1: Int, f1: Int, c2: Int, f2: Int): List<BookFragment> {
        val all = mutableListOf<BookFragment>()
        for (c in c1..minOf(c2, b.chapters.lastIndex)) {
            val fragments = b.chapters[c].fragments
            val from = if (c == c1) f1 else 0
            val to = if (c == c2) minOf(f2, fragments.lastIndex) else fragments.lastIndex
            for (f in from..to) all += fragments[f]
        }
        return all.filter { it.text.isNotBlank() }.ifEmpty { listOfNotNull(b.chapters.getOrNull(c1)?.fragments?.getOrNull(f1)) }
    }

    /** «12» или «12–13» по номерам страниц отрывков; null — номеров нет. */
    private fun pagesLabel(pieces: List<BookFragment>): String? {
        val labels = pieces.mapNotNull { it.pageLabel?.trim()?.takeIf(String::isNotEmpty) }
        if (labels.isEmpty()) return null
        val first = labels.first()
        val last = labels.last()
        return if (first == last) first else "$first–$last"
    }

    private fun refreshBookRef(chapter: Int, fragment: Int) {
        val b = book ?: return
        val ch = b.chapters.getOrNull(chapter) ?: return
        val endChapter = if (lastChapter >= 0 && lastFragment >= 0) lastChapter else chapter
        val endFragment = if (lastChapter >= 0 && lastFragment >= 0) lastFragment else fragment
        val pieces = if (endChapter != chapter || endFragment != fragment) rangeOf(b, chapter, fragment, endChapter, endFragment) else listOfNotNull(ch.fragments.getOrNull(fragment))
        _state.update {
            it.copy(
                book = BookRef(
                    title = b.info.title,
                    chapter = chapter,
                    chapterTitle = ch.title,
                    fragment = fragment,
                    fragmentCount = ch.fragments.size,
                    hasNext = nextPosition(endChapter, endFragment) != null,
                    pages = pagesLabel(pieces),
                ),
            )
        }
    }

    /** Следующий отрывок после (chapter, fragment): в этой главе, иначе первый непустой в следующих. */
    private fun nextPosition(chapter: Int, fragment: Int): Pair<Int, Int>? {
        val b = book ?: return null
        if (fragment + 1 < (b.chapters.getOrNull(chapter)?.fragments?.size ?: 0)) return chapter to fragment + 1
        for (c in chapter + 1 until b.chapters.size) {
            if (b.chapters[c].fragments.isNotEmpty()) return c to 0
        }
        return null
    }

    /** Отрывок сразу на шаге «текст и язык»: без фото и без модели (кроме страницы PDF без текста). */
    private fun openFragment(chapter: Int, fragment: Int) {
        val b = book ?: return
        val piece: BookFragment? = b.chapters.getOrNull(chapter)?.fragments?.getOrNull(fragment)
        if (piece == null) {
            _state.update { it.copy(error = UiError(UiText.Res(R.string.book_fragment_missing), canRetry = false)) }
            return
        }
        val endChapter = lastChapter
        val endFragment = lastFragment
        // Несколько страниц подряд: отрывки от (chapter, fragment) до (endChapter, endFragment) включительно
        val pieces: List<BookFragment> = if (endChapter >= 0 && endFragment >= 0) rangeOf(b, chapter, fragment, endChapter, endFragment) else listOf(piece)
        savedState[KEY_CHAPTER] = chapter
        savedState[KEY_FRAGMENT] = fragment
        refreshBookRef(chapter, fragment)
        viewModelScope.launch {
            try {
                withContext(io) { library?.setPosition(b.info.id, chapter, fragment) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
            }
        }
        val pages = pagesLabel(pieces)
        if (pages != null) {
            log.lessonEvent(JournalWriter.OP_TEXTBOOK_PAGES, "${b.info.title}, страницы $pages")
        } else {
            log.lessonEvent(
                JournalWriter.OP_BOOK_FRAGMENT,
                "${b.info.title}, глава ${chapter + 1}, отрывок ${fragment + 1}",
            )
        }
        // Склеенный текст страниц и вопросы учебника со всех этих страниц, по порядку, без повторов
        val joined = pieces.map { it.text.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n")
        val bookQuestions = pieces.flatMap { it.questions }.filter { it.isNotBlank() }.distinct()
        val glossary = pieces.flatMap { it.glossary }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (joined.isNotBlank()) {
            savedState[KEY_TEXT] = joined
            savedState[KEY_PAGE_QUESTIONS] = ArrayList(bookQuestions)
            savedState[KEY_GLOSSARY] = ArrayList(glossary)
            savedState[KEY_LANGUAGE] = b.info.language.name
            _state.update {
                it.copy(
                    step = ReadingStep.EDIT,
                    recognizing = false,
                    text = joined,
                    language = b.info.language,
                    pageQuestions = bookQuestions,
                    glossary = glossary,
                    notice = null,
                    error = null,
                )
            }
        } else if (piece.pdfPage != null) {
            // Сканированная страница: картинка уходит модели, как фото
            recognize { pdfPageImage(b.info.id, piece.pdfPage!!) }
        } else {
            _state.update { it.copy(error = UiError(UiText.Res(R.string.book_fragment_missing), canRetry = false)) }
        }
    }

    private suspend fun pdfPageImage(id: String, page: Int): PageImage {
        try {
            return library!!.pdfPageImage(id, page)
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
            throw UiIOException(e.fileErrorText(R.string.book_page_failed), e.message ?: e.javaClass.simpleName)
        }
    }

    /** «Следующий отрывок» после занятия. */
    fun nextFragment() {
        val b = book ?: return
        val current = _state.value.book ?: return
        val hasRange = lastChapter >= 0 && lastFragment >= 0
        val next = nextPosition(if (hasRange) lastChapter else current.chapter, if (hasRange) lastFragment else current.fragment)
        if (next == null) {
            _state.update { it.copy(notice = UiText.Res(R.string.book_finished)) }
            return
        }
        stopAll()
        saveLesson()
        pendingImage = null
        lessonStartedAt = 0L
        readingChunks.clear()
        savedState[KEY_TEXT] = ""
        savedState.remove<ArrayList<String>>(KEY_PAGE_QUESTIONS)
        savedState.remove<ArrayList<String>>(KEY_GLOSSARY)
        _state.update { ReadingUiState(childName = it.childName, book = it.book) }
        // Следующий отрывок — один; диапазон прежних страниц не переносится
        savedState[KEY_LAST_CHAPTER] = -1
        savedState[KEY_LAST_FRAGMENT] = -1
        openFragment(next.first, next.second)
    }

    // ---- шаг 1. Страница ------------------------------------------------

    /**
     * Фото получено (камера или галерея). [load] читает и сжимает снимок —
     * вызывается не на главном потоке.
     */
    fun recognize(load: suspend () -> PageImage) {
        // Новый источник — новый снимок; кэш нужен только повтору после сбоя
        pendingImage = null
        startRecognize(load)
    }

    private fun startRecognize(load: suspend () -> PageImage) {
        _state.update { it.copy(recognizing = true, error = null, notice = null) }
        retryAction = { startRecognize(load) }
        viewModelScope.launch {
            try {
                val image = pendingImage ?: try {
                    withContext(io) { load() }.also { pendingImage = it }
                } catch (e: IOException) {
                    // Текст ошибки чтения файла уже написан для человека
                    fail(e, (e as? UiIOException)?.text ?: e.message?.takeIf { it.isNotBlank() }?.let { UiText.Raw(it) })
                    return@launch
                }
                showPage(withContext(io) { assistant.recognizePage(image) })
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                fail(e)
            }
        }
    }

    private fun showPage(page: PageContent) {
        pendingImage = null
        retryAction = null
        if (page.text.isBlank()) {
            _state.update {
                it.copy(recognizing = false, notice = UiText.Res(R.string.reading_page_empty))
            }
            return
        }
        val questions = page.questions.filter { q -> q.isNotBlank() }
        savedState[KEY_TEXT] = page.text
        savedState[KEY_LANGUAGE] = page.language.name
        savedState[KEY_PAGE_QUESTIONS] = ArrayList(questions)
        savedState[KEY_GLOSSARY] = ArrayList<String>()
        _state.update {
            it.copy(
                step = ReadingStep.EDIT,
                recognizing = false,
                text = page.text,
                language = page.language,
                pageQuestions = questions,
                glossary = emptyList(),
            )
        }
    }

    /** «Ввести текст»: без фото, пустое поле. */
    fun enterTextManually() {
        _state.update { it.copy(step = ReadingStep.EDIT, notice = null, error = null) }
    }

    fun onCameraUnavailable() {
        _state.update { it.copy(notice = UiText.Res(R.string.reading_camera_unavailable)) }
    }

    /** Назад к выбору страницы (текст и найденные вопросы сбрасываются). */
    fun newPage() {
        stopAll()
        pendingImage = null
        lessonStartedAt = 0L
        readingChunks.clear()
        savedState[KEY_TEXT] = ""
        savedState.remove<ArrayList<String>>(KEY_PAGE_QUESTIONS)
        savedState.remove<ArrayList<String>>(KEY_GLOSSARY)
        // Другое фото — это уже не книга
        book = null
        savedState.remove<String>(KEY_BOOK_ID)
        savedState.remove<Int>(KEY_LAST_CHAPTER)
        savedState.remove<Int>(KEY_LAST_FRAGMENT)
        _state.update {
            ReadingUiState(childName = it.childName, notice = null)
        }
    }

    // ---- шаг 2. Текст ---------------------------------------------------

    fun onTextChange(text: String) {
        savedState[KEY_TEXT] = text
        _state.update { it.copy(text = text, notice = null) }
    }

    fun onLanguageChange(language: Language) {
        savedState[KEY_LANGUAGE] = language.name
        _state.update { it.copy(language = language, notice = null, voiceNotice = null) }
    }

    // ---- шаг 3. Чтение вслух -------------------------------------------

    /** Нажато «Читаю» (разрешение на микрофон уже выдано). */
    fun startReading() = startReading(force = false)

    /** «Попробовать всё равно»: служба распознавания может уметь язык, о котором телефон не знает. */
    fun startReadingAnyway() = startReading(force = true)

    private fun startReading(force: Boolean) {
        val s = _state.value
        if (s.text.isBlank() || s.step == ReadingStep.READING) return
        viewModelScope.launch {
            _state.update { it.copy(notice = null, error = null, canTryAnyway = false) }
            if (!force && supportOf(s.language) == LanguageSupport.NOT_SUPPORTED) {
                _state.update {
                    it.copy(
                        notice = UiText.Res(
                            if (s.language == Language.BE) R.string.reading_not_supported_be
                            else R.string.reading_not_supported_ru,
                        ),
                        canTryAnyway = true,
                    )
                }
                return@launch
            }
            forced = force
            beginReading()
        }
    }

    private suspend fun supportOf(language: Language): LanguageSupport = try {
        speechInput.support(language)
    } catch (e: Exception) {
        e.rethrowIfCancelled()
        LanguageSupport.UNKNOWN
    }

    private fun beginReading() {
        stopSpeech()
        readingChunks.clear()
        readingStartedAt = clock()
        if (lessonStartedAt == 0L) markLessonStart(readingStartedAt)
        inputMode = InputMode.READING
        publishTask(emptyList())
        _state.update {
            it.copy(
                step = ReadingStep.READING,
                listening = false,
                partial = "",
                finishing = false,
                result = null,
                feedback = null,
                liveReached = 0,
                liveWpm = 0,
                liveEnd = 0,
                normNote = normNote(),
                normLine = null,
            )
        }
        speechInput.start(_state.value.language, continuous = true)
    }

    /** После сбоя микрофона во время чтения: продолжить, не теряя прочитанного. */
    private fun resumeReading() {
        _state.update { it.copy(error = null) }
        inputMode = InputMode.READING
        speechInput.start(_state.value.language, continuous = true)
    }

    /** «Я дочитал». */
    fun finishReading() {
        val s = _state.value
        if (s.step != ReadingStep.READING || s.finishing) return
        readingDurationMs = clock() - readingStartedAt
        _state.update { it.copy(finishing = true) }
        speechInput.stop()
        viewModelScope.launch {
            // Последний фрагмент мог не прийти (микрофон уже остановился)
            delay(finishWaitMs)
            finalizeReading()
        }
    }

    private fun markLessonStart(at: Long) {
        lessonStartedAt = at
        val s = _state.value
        val source = s.book?.let { "книга «${it.title}»" } ?: "страница или набранный текст"
        val words = s.text.split(Regex("\\s+")).count { it.isNotBlank() }
        log.lessonEvent(JournalWriter.OP_LESSON_START, "Язык: ${s.language.title}. Слов в тексте: $words. Источник: $source.")
    }

    private fun finalizeReading() {
        val s = _state.value
        if (s.step != ReadingStep.READING) return
        inputMode = InputMode.NONE
        val heard = readingChunks.toList()
        if (heard.all { it.isBlank() }) {
            _state.update {
                it.copy(
                    step = ReadingStep.EDIT,
                    listening = false,
                    finishing = false,
                    partial = "",
                    notice = UiText.Res(R.string.reading_nothing_heard),
                )
            }
            return
        }
        val result = aligner(s.text, heard, readingDurationMs)
        log.lessonEvent(
            JournalWriter.OP_READING_RESULT,
            "Слов в тексте: ${result.words.size}. Прочитано верно: ${result.readCount}, пропущено: ${result.skippedInsideCount}, " +
                "прочитано иначе: ${result.misreadCount}, не дочитано: ${result.notReachedCount}. Время: ${result.durationMs / 1000} с.",
        )
        val normLine = if (checkMode && result.wordsPerMinute > 0) {
            by.semya.domashka.core.reading.ReadingNorm.describe(result.wordsPerMinute, today(), norm())
        } else null
        if (normLine != null) log.lessonEvent(JournalWriter.OP_READING_RESULT, "Проверка чтения: $normLine")
        _state.update {
            it.copy(
                step = ReadingStep.RESULT,
                result = result,
                normLine = normLine,
                feedback = null,
                listening = false,
                finishing = false,
                partial = "",
            )
        }
        requestFeedback()
    }

    // ---- шаг 4. Результат и отзыв --------------------------------------

    private fun requestFeedback() {
        val s = _state.value
        val result = s.result ?: return
        _state.update { it.copy(feedbackLoading = true, error = null) }
        retryAction = ::requestFeedback
        viewModelScope.launch {
            try {
                val feedback = withContext(io) { assistant.readingFeedback(result, s.childName, s.language) }
                retryAction = null
                _state.update { it.copy(feedback = feedback, feedbackLoading = false) }
                speakAsync(feedback)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                fail(e)
            }
        }
    }

    /** «Ещё раз» с экрана результата: вернуться к тексту. */
    fun readAgain() {
        stopAll()
        _state.update {
            it.copy(step = ReadingStep.EDIT, result = null, feedback = null, error = null, notice = null)
        }
    }

    // ---- шаг 5. Вопросы -------------------------------------------------

    /** «К вопросам» (или «Пропустить проверку чтения»). */
    fun goToQuestions() {
        val s = _state.value
        if (s.text.isBlank() || s.questionsLoading) return
        stopAll()
        if (lessonStartedAt == 0L) markLessonStart(clock())
        if (s.pageQuestions.isNotEmpty()) {
            startQuestions(s.pageQuestions, QuestionSource.PAGE)
        } else {
            loadQuestions()
        }
    }

    private fun loadQuestions() {
        val s = _state.value
        _state.update { it.copy(questionsLoading = true, error = null, notice = null) }
        retryAction = ::loadQuestions
        viewModelScope.launch {
            try {
                val questions = withContext(io) { assistant.makeQuestions(s.text, s.language, QUESTION_COUNT) }
                    .filter { it.isNotBlank() }
                if (questions.isEmpty()) {
                    retryAction = ::loadQuestions
                    _state.update {
                        it.copy(
                            questionsLoading = false,
                            error = UiError(UiText.Res(R.string.questions_empty)),
                        )
                    }
                } else {
                    retryAction = null
                    startQuestions(questions, QuestionSource.GENERATED)
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                fail(e)
            }
        }
    }

    private fun startQuestions(questions: List<String>, source: QuestionSource) {
        val flow = QuestionFlow.start(questions, source)
        inputMode = InputMode.NONE
        publishTask(questions)
        _state.update {
            it.copy(
                step = ReadingStep.QUESTIONS,
                questionsLoading = false,
                flow = flow,
                shownIndex = 0,
                answerListening = false,
                answerPartial = "",
                spokenAnswer = "",
                lastStep = null,
                notice = null,
            )
        }
        speakShownQuestion()
    }

    fun repeatQuestion() {
        if (_state.value.answerListening) return
        speakShownQuestion()
    }

    private fun speakShownQuestion() {
        _state.value.shownQuestion?.let(::speakAsync)
    }

    /** «Ответить» (разрешение на микрофон выдано): одна фраза. */
    fun startAnswer() = startAnswer(force = false)

    fun startAnswerAnyway() = startAnswer(force = true)

    private fun startAnswer(force: Boolean) {
        val s = _state.value
        if (s.step != ReadingStep.QUESTIONS || s.checking || s.answerListening || s.answerSettled) return
        viewModelScope.launch {
            _state.update { it.copy(notice = null, error = null, canTryAnyway = false) }
            if (!force && supportOf(s.language) == LanguageSupport.NOT_SUPPORTED) {
                _state.update {
                    it.copy(
                        notice = UiText.Res(
                            if (s.language == Language.BE) R.string.answer_not_supported_be
                            else R.string.answer_not_supported_ru,
                        ),
                        canTryAnyway = true,
                    )
                }
                return@launch
            }
            forced = force
            stopSpeech()
            answerChunks.clear()
            inputMode = InputMode.ANSWER
            _state.update { it.copy(answerListening = true, answerPartial = "", spokenAnswer = "") }
            speechInput.start(s.language, continuous = false)
        }
    }

    /** Ребёнок закончил говорить раньше, чем распознаватель услышал паузу. */
    fun stopAnswer() {
        if (_state.value.answerListening) speechInput.stop()
    }

    private fun submitAnswer(answer: String) {
        val s = _state.value
        val flow = s.flow ?: return
        val question = flow.current ?: return
        _state.update { it.copy(spokenAnswer = answer, checking = true, error = null, answerPartial = "") }
        retryAction = { submitAnswer(answer) }
        viewModelScope.launch {
            try {
                val verdict = withContext(io) { assistant.checkAnswer(s.text, question, answer, flow.hintsUsed, s.language) }
                val transition = questionStep(flow, answer, verdict)
                retryAction = null
                _state.update {
                    it.copy(flow = transition.state, lastStep = transition.step, checking = false)
                }
                speakAsync(transition.step.reply())
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                fail(e)
            }
        }
    }

    /** «Следующий вопрос» (или «Закончить» после последнего). */
    fun nextQuestion() {
        val s = _state.value
        val flow = s.flow ?: return
        if (!s.answerSettled) return
        stopSpeech()
        if (flow.finished) {
            finishLesson()
        } else {
            _state.update {
                it.copy(shownIndex = flow.index, lastStep = null, spokenAnswer = "", answerPartial = "", notice = null)
            }
            speakShownQuestion()
        }
    }

    // ---- шаг 6. Итог и история -----------------------------------------

    private fun finishLesson() {
        val outcomes = _state.value.flow?.outcomes.orEmpty()
        log.lessonEvent(
            JournalWriter.OP_QUESTIONS_RESULT,
            "Вопросов: ${outcomes.size}. Верно с первого раза: ${outcomes.count { it.result == QuestionResult.CORRECT }}, " +
                "после подсказки: ${outcomes.count { it.result == QuestionResult.CORRECT_AFTER_HINT }}, " +
                "без ответа: ${outcomes.count { it.result == QuestionResult.NOT_ANSWERED }}.",
        )
        _state.update { it.copy(step = ReadingStep.DONE, lastStep = null) }
        saveLesson()
    }

    /**
     * Выход с экрана: останавливает микрофон и голос и сохраняет то, что есть
     * (если чтение было или на вопросы уже отвечали).
     */
    fun leave() {
        stopAll()
        saveLesson()
    }

    private fun saveLesson() {
        val s = _state.value
        if (s.saved) return
        val outcomes = s.flow?.outcomes.orEmpty()
        if (s.text.isBlank() || (s.result == null && outcomes.isEmpty())) return
        val record = LessonRecord(
            id = newId(),
            startedAt = lessonStartedAt.takeIf { it != 0L } ?: clock(),
            text = s.text,
            language = s.language,
            reading = s.result,
            feedback = s.feedback.orEmpty(),
            questionSource = s.flow?.source ?: QuestionSource.GENERATED,
            questions = outcomes,
        )
        _state.update { it.copy(saved = true) }
        viewModelScope.launch {
            // Выход с экрана отменяет viewModelScope — запись всё равно дописывается
            withContext(NonCancellable) {
                try {
                    historyStore.add(record)
                } catch (e: Exception) {
                    _state.update { it.copy(saved = false, error = UiError(UiText.Res(R.string.error_save))) }
                    retryAction = ::saveLesson
                }
            }
        }
    }

    // ---- общее ---------------------------------------------------------

    /** Нажато «Повторить» под сообщением об ошибке. */
    fun retry() {
        val action = retryAction ?: return
        _state.update { it.copy(error = null) }
        action()
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    /** Отказ в доступе к микрофону. */
    fun onMicDenied() {
        _state.update { it.copy(notice = UiText.Res(R.string.mic_denied)) }
    }

    private fun fail(e: Exception, text: UiText? = null) {
        _state.update {
            it.copy(
                recognizing = false,
                feedbackLoading = false,
                questionsLoading = false,
                checking = false,
                error = UiError(text ?: e.toUiText()),
            )
        }
    }

    private fun publishTask(questions: List<String>) {
        val s = _state.value
        session.set(TaskContext(text = s.text, questions = questions.ifEmpty { s.pageQuestions }, language = s.language))
    }

    // ---- голос ---------------------------------------------------------

    private fun speakAsync(text: String) {
        if (text.isBlank()) return
        stopSpeech()
        val language = _state.value.language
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

    private fun stopSpeech() {
        speakJob?.cancel()
        speakJob = null
        voice.stop()
        _state.update { if (it.speaking) it.copy(speaking = false) else it }
    }

    /** Кнопка «Тише»: оборвать озвучку. */
    fun stopSpeaking() = stopSpeech()

    /** «Копировать» у блока «Пояснения»: все пояснения — по одному на строку. */
    fun copyGlossary(label: String) {
        val text = _state.value.glossary.joinToString("\n")
        if (text.isBlank()) return
        if (copier?.copy(label, text) == true) {
            _state.update { it.copy(copiedText = text) }
        } else {
            _state.update { it.copy(notice = UiText.Res(R.string.copy_failed)) }
        }
    }

    private fun stopAll() {
        stopSpeech()
        if (inputMode != InputMode.NONE) {
            inputMode = InputMode.NONE
            speechInput.stop()
        }
        _state.update {
            it.copy(listening = false, answerListening = false, partial = "", answerPartial = "", finishing = false)
                .let { s -> if (s.step == ReadingStep.READING) s.copy(step = ReadingStep.EDIT) else s }
        }
    }

    // ---- события распознавателя ----------------------------------------

    private fun onSpeech(event: SpeechEvent) {
        when (inputMode) {
            InputMode.NONE -> Unit
            InputMode.READING -> onReadingEvent(event)
            InputMode.ANSWER -> onAnswerEvent(event)
        }
    }

    private fun onReadingEvent(event: SpeechEvent) {
        when (event) {
            SpeechEvent.Listening -> _state.update { it.copy(listening = true, error = null) }
            is SpeechEvent.Partial -> {
                _state.update { it.copy(partial = event.text) }
                updateLive(event.text)
            }
            is SpeechEvent.Chunk -> {
                readingChunks += event.text
                _state.update { it.copy(partial = "") }
                updateLive("")
            }
            is SpeechEvent.Failed -> {
                log.error(JournalWriter.OP_SPEECH_ERROR, event.message)
                if (forced && !_state.value.finishing && readingChunks.isEmpty()) {
                    // Попытка вопреки ответу телефона не удалась — теперь сообщение окончательное
                    forced = false
                    inputMode = InputMode.NONE
                    _state.update {
                        it.copy(
                            step = ReadingStep.EDIT,
                            listening = false,
                            partial = "",
                            notice = UiText.Res(
                                if (it.language == Language.BE) R.string.reading_not_supported_be
                                else R.string.reading_not_supported_ru,
                            ),
                            error = UiError(UiText.Raw(event.message), canRetry = false),
                        )
                    }
                    return
                }
                _state.update {
                    it.copy(listening = false, partial = "", error = UiError(UiText.Raw(event.message)))
                }
                if (_state.value.finishing) {
                    finalizeReading()
                } else {
                    retryAction = ::resumeReading
                }
            }
            SpeechEvent.Stopped -> {
                _state.update { it.copy(listening = false) }
                if (_state.value.finishing) finalizeReading()
            }
        }
    }

    private fun onAnswerEvent(event: SpeechEvent) {
        when (event) {
            SpeechEvent.Listening -> _state.update { it.copy(answerListening = true) }
            is SpeechEvent.Partial -> _state.update { it.copy(answerPartial = event.text) }
            is SpeechEvent.Chunk -> answerChunks += event.text
            is SpeechEvent.Failed -> {
                log.error(JournalWriter.OP_SPEECH_ERROR, event.message)
                inputMode = InputMode.NONE
                if (forced) {
                    forced = false
                    _state.update {
                        it.copy(
                            answerListening = false,
                            answerPartial = "",
                            notice = UiText.Res(
                                if (it.language == Language.BE) R.string.answer_not_supported_be
                                else R.string.answer_not_supported_ru,
                            ),
                            error = UiError(UiText.Raw(event.message), canRetry = false),
                        )
                    }
                } else {
                    _state.update {
                        it.copy(answerListening = false, answerPartial = "", error = UiError(UiText.Raw(event.message)))
                    }
                    retryAction = { startAnswer(force = false) }
                }
            }
            SpeechEvent.Stopped -> {
                inputMode = InputMode.NONE
                val partial = _state.value.answerPartial
                val answer = answerChunks.joinToString(" ").trim().ifBlank { partial.trim() }
                _state.update { it.copy(answerListening = false, answerPartial = "") }
                if (answer.isBlank()) {
                    _state.update { it.copy(notice = UiText.Res(R.string.answer_not_heard)) }
                } else {
                    submitAnswer(answer)
                }
            }
        }
    }

    override fun onCleared() {
        speechInput.stop()
        voice.stop()
        speechInput.release()
        voice.release()
    }

    private fun QuestionStep.reply(): String = when (this) {
        is QuestionStep.Praise -> reply
        is QuestionStep.Hint -> reply
        is QuestionStep.MoveOn -> reply
    }

    private companion object {
        const val KEY_TEXT = "text"
        const val KEY_LANGUAGE = "language"
        const val KEY_PAGE_QUESTIONS = "pageQuestions"
        const val KEY_GLOSSARY = "glossary"
        // Совпадают с именами аргументов маршрута READING_BOOK
        /** «Проверка чтения»: аргумент маршрута [by.semya.domashka.ui.navigation.Routes.READING_BOOK]. */
        const val KEY_CHECK = "check"
        const val KEY_BOOK_ID = "bookId"
        const val KEY_CHAPTER = "chapter"
        const val KEY_FRAGMENT = "fragment"
        /** Конец диапазона страниц учебника; -1 — один отрывок. */
        const val KEY_LAST_CHAPTER = "lastChapter"
        const val KEY_LAST_FRAGMENT = "lastFragment"
        const val QUESTION_COUNT = 3
        const val FINISH_WAIT_MS = 3_000L
    }
}
