package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.book.TextbookMatch
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.history.HistoryStore
import by.semya.domashka.core.homework.AnswerMode
import by.semya.domashka.core.homework.HomeworkChecker
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskFlow
import by.semya.domashka.core.homework.TaskFlowState
import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.homework.TaskSource
import by.semya.domashka.core.homework.TaskStep
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.speech.SpeechInput
import by.semya.domashka.speech.SpeechOutput
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** Куда дошёл ребёнок: предмет → источник → (книга → страница) → задание. */
enum class HomeworkStage { SUBJECT, SOURCE, BOOKS, PAGE, TASK }

/** Чем занят экран, пока ребёнок ждёт. */
enum class HomeworkBusy { NONE, LOADING_BOOKS, LOADING_PAGE, FINDING_TASK, CHECKING_ANSWER, CHECKING_NOTEBOOK }

data class HomeworkUiState(
    val stage: HomeworkStage = HomeworkStage.SUBJECT,
    val subject: Subject? = null,
    val language: Language = Language.RU,
    val books: List<BookInfo> = emptyList(),
    /** Учебник, по которому в прошлый раз делали задания по этому предмету. */
    val suggestedBookId: String? = null,
    val book: BookInfo? = null,
    val pageNumber: String = "",
    val pageError: UiText? = null,
    val busy: HomeworkBusy = HomeworkBusy.NONE,
    /** Состояние заданий; null, пока страница не выбрана. */
    val flow: TaskFlowState? = null,
    /** Что услышал микрофон в последний раз — чтобы ребёнок видел, как его поняли. */
    val heard: String = "",
    /** Ответ помощника на последнее действие ребёнка (на языке учебника). */
    val reply: String? = null,
    val listening: Boolean = false,
    val partial: String = "",
    val speaking: Boolean = false,
    val voiceNotice: UiText? = null,
    val notice: UiText? = null,
    val canTryAnyway: Boolean = false,
    val error: UiError? = null,
    /** Страницу учебника можно посмотреть картинкой (есть фото или страница PDF). */
    val canViewPage: Boolean = false,
    /** Страница файла PDF (с 0) для просмотра страницами; null — страницу покажет само задание (фото). */
    val viewPdfPage: Int? = null,
    /** Текст задания из дневника («Задано: …»), если режим открыт из дневника. */
    val diaryNote: String? = null,
) {
    val canPostpone: Boolean get() = flow?.canPostpone == true && busy == HomeworkBusy.NONE
    /** Незаконченное задание: ссылка JARVIS не должна снимать экран (см. ActiveTask). */
    val taskInProgress: Boolean get() = stage == HomeworkStage.TASK && flow?.finished == false
    val bookId: String? get() = book?.id
}

/**
 * Режим «Домашнее задание». Предмет и страница → задание читается вслух → устный ответ →
 * запись в тетрадь → фото тетради → итог (критерии 2–8 задачи 2026-10-07-domashka-zadaniya).
 * Шаги ведёт [TaskFlow]; здесь — микрофон, голос, модель и запись в историю.
 * Состояние шагов лежит в [SavedStateHandle] строкой ([TaskFlow.encode]): поворот и
 * «убийство» процесса возвращают ребёнка на тот же шаг. Страница учебника подгружается
 * заново по книге и номеру; фото страницы после «убийства» процесса не сохраняется — тогда
 * просят сфотографировать страницу ещё раз.
 */
class HomeworkViewModel(
    private val savedState: SavedStateHandle,
    private val checker: HomeworkChecker,
    private val speechInput: SpeechInput,
    speechOutput: SpeechOutput,
    private val historyStore: HistoryStore,
    private val settings: SettingsSource,
    private val shelf: BookShelf,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    journal: JournalSink = JournalSink.NONE,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    /** Фото страницы на диске: переживает перезапуск процесса; null — не сохраняется. */
    private val stash: PageStash? = null,
    /** Дневник: режим открыт кнопкой «Проверить» (аргумент [HomeworkArgs.DIARY_ID]); null — без дневника. */
    private val diaryStore: DiaryStore? = null,
    /** Признак «идёт задание» для ссылки JARVIS; null — не ведётся. */
    private val activeTask: ActiveTask? = null,
    /** Ученики: проверка запоминает, чей это дневник, на момент открытия (см. [pupilId]). */
    private val pupils: by.semya.domashka.core.pupil.PupilStore? = null,
    /** Дневник и история КОНКРЕТНОГО ученика по id; null — [diaryStore] и [historyStore] как есть (старые тесты). */
    private val diaryOf: ((String) -> DiaryStore)? = null,
    private val historyOf: ((String) -> HistoryStore)? = null,
) : ViewModel() {

    private val log = JournalWriter(journal, clock, newId)

    /** Запись дневника, с которой открыт режим; null — обычный вход. */
    private var diaryId: String? = savedState.get<String>(HomeworkArgs.DIARY_ID)
        ?.takeIf { it.isNotBlank() && savedState.get<Boolean>(KEY_DIARY_DROPPED) != true }
    /**
     * Ученик, чьё задание проверяется: берётся при первом открытии и хранится рядом с [diaryId]. Если
     * ученика переключат посреди проверки, отметка «проверено» и запись истории всё равно уйдут ему.
     */
    private val pupilId: String? = (savedState.get<String>(KEY_PUPIL_ID) ?: pupils?.selected?.value?.id)
        .also { if (it != null) savedState[KEY_PUPIL_ID] = it }

    private fun diaryForPupil(): DiaryStore? = pupilId?.let { diaryOf?.invoke(it) } ?: diaryStore

    private fun historyForPupil(): HistoryStore = pupilId?.let { historyOf?.invoke(it) } ?: historyStore
    private var diaryPage: String = ""
    private var diarySubject: Subject? = null
    /** Название предмета записи дневника — для подбора учебника по предмету OTHER («Человек и мир»). */
    private var diarySubjectName: String? = null

    /** Предмет, выбранный вручную до того, как запись дневника прочитана. Переживает пересоздание процесса. */
    private var chosenSubject: Subject?
        get() = savedState.get<String>(KEY_CHOSEN_SUBJECT)?.let { n -> Subject.entries.firstOrNull { it.name == n } }
        set(value) { savedState[KEY_CHOSEN_SUBJECT] = value?.name }
    private val voice = VoicePlayer(speechOutput)

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<HomeworkUiState> = _state

    private enum class Input { NONE, READ, ORAL }

    private var inputMode = Input.NONE
    private val chunks = mutableListOf<String>()
    private var forced = false
    private var speakJob: Job? = null
    private var lastSpoken = ""
    private var retryAction: (() -> Unit)? = null

    /** Страница, на которой ищется задание. null — ещё не выбрана или ждёт повторной загрузки. */
    private var source: TaskSource? = null
    private var runId: String = savedState.get<String>(KEY_RUN) ?: newId()
    private var pendingNotebook: PageImage? = null

    /** Снимок тетради, пришедший, пока страница ещё загружается после перезапуска: отправится сразу после. */
    private var queuedNotebook: (suspend () -> PageImage)? = null

    init {
        viewModelScope.launch { speechInput.events.collect(::onSpeech) }
        viewModelScope.launch {
            _state
                .map { Persisted(it.stage, it.subject, it.language, it.pageNumber, it.flow, it.reply, it.heard) }
                .distinctUntilChanged()
                .collect(::persistState)
        }
        viewModelScope.launch {
            _state
                .map { it.taskInProgress }
                .distinctUntilChanged()
                .collect { activeTask?.inProgress = it }
        }
        restore()
        diaryId?.let(::loadDiaryEntry)
    }

    // ---- из дневника -------------------------------------------------------------

    /**
     * Запись дневника: подсказка «Задано: …» на всех шагах; при первом открытии — сразу предмет,
     * учебник (тот, по которому занимались по этому предмету) и страница. Номер страницы только
     * подставляется: «Дальше» нажимает ребёнок — так он успевает увидеть и поправить страницу,
     * а модель не вызывается без его намерения.
     */
    private fun loadDiaryEntry(id: String) {
        val store = diaryForPupil() ?: return
        viewModelScope.launch {
            val entry = try {
                store.load().firstOrNull { it.id == id }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_TASK_RESULT, e.message ?: e.javaClass.simpleName)
                null
            } ?: return@launch
            val picked = chosenSubject
            if (picked != null && picked != entry.subject) {
                // ребёнок успел выбрать другой предмет: запись дневника к этой проверке не относится
                diaryId = null
                savedState[KEY_DIARY_DROPPED] = true
                return@launch
            }
            diarySubject = entry.subject
            diarySubjectName = entry.subjectName
            diaryPage = entry.page?.let { DIGITS.find(it)?.value }?.take(4).orEmpty()
            _state.update { it.copy(diaryNote = entry.hint()) }
            if (savedState.get<Boolean>(KEY_DIARY_APPLIED) == true) return@launch
            savedState[KEY_DIARY_APPLIED] = true
            val s = _state.value
            if (s.stage == HomeworkStage.SUBJECT && s.subject == null) startFromDiary(entry)
        }
    }

    private fun DiaryEntry.hint(): String = text.trim().ifEmpty { subjectName }

    private suspend fun startFromDiary(entry: DiaryEntry) {
        val subject = entry.subject
        _state.update {
            it.copy(
                stage = HomeworkStage.SOURCE, subject = subject, language = languageFor(subject),
                book = null, suggestedBookId = null, pageNumber = "", pageError = null, notice = null, error = null,
                busy = HomeworkBusy.LOADING_BOOKS,
            )
        }
        savedState[KEY_BOOK_ID] = null
        savedState[KEY_PHOTO] = null
        val all = try {
            withContext(io) { shelf.list() }
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
            emptyList()
        }
        val suggested = suggestedBook(subject, all)
        if (suggested == null) {
            // Учебника по предмету ещё не было — обычный выбор источника; страницу подставим при выборе книги
            _state.update { it.copy(busy = HomeworkBusy.NONE) }
            return
        }
        savedState[KEY_BOOK_ID] = suggested.id
        _state.update {
            it.copy(
                busy = HomeworkBusy.NONE, books = listOf(suggested) + all.filter { b -> b.id != suggested.id },
                suggestedBookId = suggested.id, book = suggested, language = suggested.language,
                stage = HomeworkStage.PAGE, pageNumber = diaryPage,
            )
        }
    }

    /** Проверка закончена с итогом «выполнено» (в том числе с ошибками): запись дневника — «проверено». */
    private fun markDiaryChecked(outcome: TaskOutcome) {
        val id = diaryId ?: return
        val store = diaryForPupil() ?: return
        if (savedState.get<Boolean>(KEY_DIARY_CHECKED) == true) return
        savedState[KEY_DIARY_CHECKED] = true
        viewModelScope.launch {
            try {
                withContext(NonCancellable + io) { store.setChecked(id, true, outcome) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                savedState[KEY_DIARY_CHECKED] = false
                log.error(JournalWriter.OP_TASK_RESULT, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(notice = UiText.Res(R.string.error_save_diary_mark)) }
            }
        }
    }

    // ---- восстановление -----------------------------------------------

    private fun initialState(): HomeworkUiState {
        val subject = savedState.get<String>(KEY_SUBJECT)?.let { name -> Subject.entries.firstOrNull { it.name == name } }
        val stage = savedState.get<String>(KEY_STAGE)
            ?.let { name -> HomeworkStage.entries.firstOrNull { it.name == name } }
            ?: HomeworkStage.SUBJECT
        val flow = savedState.get<String>(KEY_FLOW)?.let(TaskFlow::decode)
        if (subject == null || (stage == HomeworkStage.TASK && flow == null)) return HomeworkUiState()
        return HomeworkUiState(
            stage = stage,
            subject = subject,
            language = Language.from(savedState.get<String>(KEY_LANGUAGE)),
            pageNumber = savedState.get<String>(KEY_PAGE).orEmpty(),
            flow = flow.takeIf { stage == HomeworkStage.TASK },
            reply = savedState.get<String>(KEY_REPLY),
            heard = savedState.get<String>(KEY_HEARD).orEmpty(),
        )
    }

    private fun restore() {
        val s = _state.value
        val bookId = savedState.get<String>(KEY_BOOK_ID)
        when (s.stage) {
            HomeworkStage.SUBJECT, HomeworkStage.SOURCE -> Unit
            HomeworkStage.BOOKS, HomeworkStage.PAGE -> loadBooks(restoreBookId = bookId.takeIf { s.stage == HomeworkStage.PAGE })
            HomeworkStage.TASK -> {
                val flow = s.flow ?: return
                val photo = savedState.get<String>(KEY_PHOTO)
                if (bookId != null) {
                    reloadTaskPage(bookId, flow)
                } else if (photo != null && stash != null) {
                    reloadPhotoPage(photo, flow)
                } else {
                    photoLost(flow)
                }
            }
        }
    }

    /** Фото страницы не пережило перезапуск: незаконченное задание — в историю, страницу — снова. */
    private fun photoLost(flow: TaskFlowState) {
        if (!flow.finished) recordResult(TaskFlow.abandon(flow))
        queuedNotebook = null
        _state.update {
            it.copy(
                stage = HomeworkStage.SOURCE, flow = null, reply = null, heard = "", busy = HomeworkBusy.NONE,
                notice = UiText.Res(R.string.homework_photo_lost),
            )
        }
    }

    private fun reloadPhotoPage(path: String, flow: TaskFlowState) {
        _state.update { it.copy(busy = HomeworkBusy.LOADING_PAGE, error = null) }
        viewModelScope.launch {
            val image = try {
                withContext(io) { stash?.load(path) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                null
            }
            if (image == null) return@launch photoLost(flow)
            source = TaskSource("", image, null, flow.subject, flow.language)
            _state.update { it.copy(busy = HomeworkBusy.NONE, canViewPage = true) }
            runQueuedNotebook()
        }
    }

    private fun runQueuedNotebook() {
        queuedNotebook?.let {
            queuedNotebook = null
            onNotebookPhoto(it)
        }
    }

    private data class Persisted(
        val stage: HomeworkStage,
        val subject: Subject?,
        val language: Language,
        val page: String,
        val flow: TaskFlowState?,
        val reply: String?,
        val heard: String,
    )

    private fun persistState(p: Persisted) {
        savedState[KEY_STAGE] = p.stage.name
        savedState[KEY_SUBJECT] = p.subject?.name
        savedState[KEY_LANGUAGE] = p.language.name
        savedState[KEY_PAGE] = p.page
        savedState[KEY_FLOW] = p.flow?.let(TaskFlow::encode)
        savedState[KEY_REPLY] = p.reply
        savedState[KEY_HEARD] = p.heard
    }

    // ---- предмет и источник ---------------------------------------------

    private fun languageFor(subject: Subject): Language = when (subject) {
        Subject.BELARUSIAN -> Language.BE
        Subject.RUSSIAN -> Language.RU
        else -> settings.settings.value.defaultLanguage
    }

    fun chooseSubject(subject: Subject) {
        val language = languageFor(subject)
        _state.update {
            it.copy(
                stage = HomeworkStage.SOURCE, subject = subject, language = language,
                book = null, suggestedBookId = null, pageNumber = "", pageError = null, notice = null, error = null,
            )
        }
        savedState[KEY_BOOK_ID] = null
        savedState[KEY_PHOTO] = null
        detachDiaryIfOtherSubject(subject)
    }

    /**
     * Ребёнок вручную выбрал не тот предмет, с которого открыт режим: проверка уже не про запись
     * дневника, отмечать её «проверенной» нельзя. Подсказка «Задано: …» тоже снимается.
     * (У учебника предмета нет, поэтому смена книги запись не отвязывает.)
     */
    private fun detachDiaryIfOtherSubject(subject: Subject) {
        chosenSubject = subject
        val was = diarySubject ?: return
        if (diaryId == null || was == subject) return
        diaryId = null
        diarySubject = null
        diaryPage = ""
        savedState[KEY_DIARY_DROPPED] = true
        _state.update { it.copy(diaryNote = null) }
    }

    /** Язык страницы, сфотографированной без учебника. */
    fun chooseLanguage(language: Language) {
        _state.update { it.copy(language = language) }
    }

    /** «Учебник»: список «Моих книг». */
    fun chooseTextbook() {
        _state.update { it.copy(stage = HomeworkStage.BOOKS, notice = null, error = null) }
        loadBooks(restoreBookId = null)
    }

    fun reloadBooks() = loadBooks(restoreBookId = null)

    private fun loadBooks(restoreBookId: String?) {
        val subject = _state.value.subject ?: return
        _state.update { it.copy(busy = HomeworkBusy.LOADING_BOOKS, error = null) }
        viewModelScope.launch {
            try {
                val all = withContext(io) { shelf.list() }
                val suggested = suggestedBook(subject, all)
                val ordered = if (suggested == null) all else listOf(suggested) + all.filter { it.id != suggested.id }
                val restored = restoreBookId?.let { id -> all.firstOrNull { it.id == id } }
                _state.update {
                    it.copy(
                        busy = HomeworkBusy.NONE,
                        books = ordered,
                        suggestedBookId = suggested?.id,
                        book = restored,
                        stage = if (restoreBookId != null && restored == null) HomeworkStage.BOOKS else it.stage,
                        language = restored?.language ?: it.language,
                    )
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update {
                    it.copy(busy = HomeworkBusy.NONE, error = UiError(e.fileErrorText(R.string.library_load_failed)))
                }
                retryAction = { loadBooks(restoreBookId) }
            }
        }
    }

    /** Учебник, по которому в прошлый раз делали задания по этому предмету (по истории). */
    /**
     * Учебник для предмета: по предмету и классу ученика ([TextbookMatch.candidates]), первым — тот, по
     * которому ученик уже делал задания. Учебник другого класса не предлагается (задача 2026-10-22).
     */
    private suspend fun suggestedBook(subject: Subject, books: List<BookInfo>): BookInfo? {
        val title = try {
            historyForPupil().loadTasks().firstOrNull { it.subject == subject && it.bookTitle != null }?.bookTitle
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            null
        }
        val pupil = pupils?.pupils?.value?.firstOrNull { it.id == pupilId } ?: pupils?.selected?.value
        val grade = pupil?.className?.let(TextbookMatch::pupilGrade)
        val name = diarySubjectName ?: subject.title
        val picked = TextbookMatch.candidates(books, subject, name, grade, title).firstOrNull()
        // Без учеников (старые тесты) — прежнее поведение: только учебник из истории
        return if (pupils == null) books.firstOrNull { it.title == title } else picked
    }

    fun chooseBook(id: String) {
        val book = _state.value.books.firstOrNull { it.id == id } ?: return
        savedState[KEY_BOOK_ID] = id
        _state.update {
            it.copy(
                stage = HomeworkStage.PAGE, book = book, language = book.language,
                // Из дневника: страница задания подставляется, пока предмет тот же
                pageNumber = if (diarySubject != null && diarySubject == it.subject) diaryPage else "",
                pageError = null,
            )
        }
    }

    fun onPageNumber(text: String) {
        _state.update { it.copy(pageNumber = text.filter(Char::isDigit).take(4), pageError = null) }
    }

    /** «Дальше» на странице учебника: страница по печатному номеру → задание. */
    fun openPage() {
        val s = _state.value
        val book = s.book ?: return
        val subject = s.subject ?: return
        if (s.busy != HomeworkBusy.NONE) return
        val number = s.pageNumber.toIntOrNull()
        if (number == null) {
            _state.update { it.copy(pageError = UiText.Res(R.string.book_page_enter_number)) }
            return
        }
        _state.update { it.copy(busy = HomeworkBusy.LOADING_PAGE, pageError = null, error = null) }
        viewModelScope.launch {
            try {
                val page = loadBookPage(book.id, number.toString(), subject)
                source = page.source
                beginTask(page.source, book.title, number.toString(), page.pdfPage)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update {
                    it.copy(busy = HomeworkBusy.NONE, pageError = e.fileErrorText(R.string.book_page_failed))
                }
            }
        }
    }

    private class LoadedPage(val source: TaskSource, val pdfPage: Int?)

    /**
     * Страница по печатному номеру: текст отрывков с этим номером и вопросы учебника под ним
     * (в них и стоят задания), плюс картинка страницы PDF, если она есть.
     */
    private suspend fun loadBookPage(bookId: String, label: String, subject: Subject): LoadedPage {
        val book = withContext(io) { shelf.open(bookId) }
        val pieces = book.chapters.flatMap { it.fragments }.filter { it.pageLabel?.trim() == label }
        if (pieces.isEmpty()) {
            throw UiIOException(
                UiText.Res(R.string.book_page_missing, listOf(label.toIntOrNull() ?: 0)),
                "В книге нет отрывков страницы «$label»",
            )
        }
        val text = buildList {
            pieces.forEach { add(it.text.trim()) }
            pieces.flatMap { it.questions }.filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }
                ?.let { add(it.joinToString("\n")) }
        }.filter { it.isNotEmpty() }.joinToString("\n\n")
        val pdfPage = pieces.firstNotNullOfOrNull { it.pdfPage }
        val image = if (pdfPage == null) null else try {
            withContext(io) { shelf.pdfPageImage(bookId, pdfPage) }
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
            if (text.isBlank()) throw UiIOException(e.fileErrorText(R.string.book_page_failed), e.message ?: e.javaClass.simpleName)
            null
        }
        if (text.isBlank() && image == null) {
            throw UiIOException(UiText.Res(R.string.homework_page_empty), "Страница «$label»: нет ни текста, ни картинки")
        }
        return LoadedPage(TaskSource(text, image, label, subject, book.info.language), pdfPage)
    }

    /** После перезапуска процесса: страница та же, задание то же — подгружаем только страницу. */
    private fun reloadTaskPage(bookId: String, flow: TaskFlowState) {
        _state.update { it.copy(busy = HomeworkBusy.LOADING_PAGE, error = null) }
        viewModelScope.launch {
            try {
                val label = flow.pageLabel ?: error("нет номера страницы")
                val page = loadBookPage(bookId, label, flow.subject)
                source = page.source
                _state.update {
                    it.copy(busy = HomeworkBusy.NONE, canViewPage = page.source.pageImage != null, viewPdfPage = page.pdfPage)
                }
                runQueuedNotebook()
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(busy = HomeworkBusy.NONE, error = UiError(e.fileErrorText(R.string.book_page_failed))) }
                retryAction = { reloadTaskPage(bookId, flow) }
            }
        }
    }

    /** «Сфотографировать страницу» (или выбранное фото): [load] читает снимок для модели вне главного потока. */
    fun onPagePhoto(load: suspend () -> PageImage) {
        val s = _state.value
        val subject = s.subject ?: return
        // Снимок тетради страницей не считается: страница принимается только при выборе источника
        if (s.stage != HomeworkStage.SOURCE && s.stage != HomeworkStage.BOOKS) return
        if (s.busy != HomeworkBusy.NONE) return
        _state.update { it.copy(busy = HomeworkBusy.LOADING_PAGE, error = null, notice = null) }
        viewModelScope.launch {
            try {
                val image = readPhoto(load)
                val page = TaskSource("", image, null, subject, s.language)
                source = page
                savedState[KEY_PHOTO] = try {
                    withContext(io) { stash?.save(image) }
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                    null
                }
                savedState[KEY_BOOK_ID] = null
                _state.update { it.copy(book = null) }
                beginTask(page, bookTitle = null, pageLabel = null, pdfPage = null)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(busy = HomeworkBusy.NONE, error = UiError(e.fileErrorText(R.string.error_unknown))) }
                retryAction = { onPagePhoto(load) }
            }
        }
    }

    fun onCameraUnavailable() {
        _state.update { it.copy(notice = UiText.Res(R.string.homework_camera_unavailable)) }
    }

    /** Страница выбрана — начинается задание: читать вслух. */
    private fun beginTask(page: TaskSource, bookTitle: String?, pageLabel: String?, pdfPage: Int?) {
        val subject = page.subject
        runId = newId()
        savedState[KEY_RUN] = runId
        pendingNotebook = null
        val flow = TaskFlow.start(subject, page.language, bookTitle, pageLabel)
        _state.update {
            it.copy(
                stage = HomeworkStage.TASK, busy = HomeworkBusy.NONE, flow = flow, heard = "", reply = null,
                notice = null, error = null, canTryAnyway = false,
                canViewPage = page.pageImage != null, viewPdfPage = pdfPage,
            )
        }
        log.lessonEvent(
            JournalWriter.OP_TASK_START,
            buildString {
                append(subject.title)
                if (bookTitle != null) append(", «").append(bookTitle).append("»")
                append(if (pageLabel != null) ", страница $pageLabel" else ", по фото страницы")
                append(", язык: ").append(page.language.title)
            },
        )
        say(HomeworkVoice.readTask(page.language))
    }

    /** «Следующее задание» с той же страницы. */
    fun nextTask() {
        val s = _state.value
        val flow = s.flow ?: return
        val page = source ?: return
        if (!flow.finished || s.busy != HomeworkBusy.NONE) return
        beginTask(page, flow.bookTitle, flow.pageLabel, s.viewPdfPage)
    }

    // ---- шаг «прочитай задание» и «ответь вслух» ------------------------

    /** Нажат микрофон (разрешение выдано): чтение задания или устный ответ — по шагу. */
    fun startListening() = listen(force = false)

    /** «Попробовать всё равно»: телефон не знает язык, но служба распознавания может его уметь. */
    fun startListeningAnyway() = listen(force = true)

    private fun listen(force: Boolean) {
        val s = _state.value
        val flow = s.flow ?: return
        val mode = when (flow.step) {
            TaskStep.READ_TASK -> Input.READ
            TaskStep.ORAL -> Input.ORAL
            else -> return
        }
        if (inputMode != Input.NONE || s.busy != HomeworkBusy.NONE) return
        inputMode = mode
        viewModelScope.launch {
            _state.update { it.copy(notice = null, error = null, canTryAnyway = false) }
            val support = if (force) LanguageSupport.UNKNOWN else try {
                speechInput.support(flow.language)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                LanguageSupport.UNKNOWN
            }
            if (support == LanguageSupport.NOT_SUPPORTED) {
                inputMode = Input.NONE
                _state.update { it.copy(notice = notSupported(flow.language), canTryAnyway = true) }
                return@launch
            }
            forced = force
            stopSpeech()
            chunks.clear()
            _state.update { it.copy(listening = true, partial = "") }
            // Чтение задания — несколько фраз с паузами; ответ — одна фраза
            speechInput.start(flow.language, continuous = mode == Input.READ)
        }
    }

    private fun notSupported(language: Language) = UiText.Res(
        if (language == Language.BE) R.string.homework_not_supported_be else R.string.homework_not_supported_ru,
    )

    /** «Я закончил»: ребёнок договорил раньше паузы. */
    fun stopListening() {
        if (inputMode != Input.NONE) speechInput.stop()
    }

    /** Ответ напечатан — запасной путь, если речь не распознаётся. */
    fun submitText(text: String) {
        val value = text.trim()
        val s = _state.value
        val flow = s.flow ?: return
        if (value.isEmpty() || s.busy != HomeworkBusy.NONE) return
        if (inputMode != Input.NONE) {
            inputMode = Input.NONE
            speechInput.stop()
            _state.update { it.copy(listening = false, partial = "") }
        }
        when (flow.step) {
            TaskStep.READ_TASK -> identify(value)
            TaskStep.ORAL -> checkOral(value)
            else -> Unit
        }
    }

    private fun onSpeech(event: SpeechEvent) {
        if (inputMode == Input.NONE) return
        when (event) {
            SpeechEvent.Listening -> _state.update { it.copy(listening = true) }
            is SpeechEvent.Partial -> _state.update { it.copy(partial = event.text) }
            is SpeechEvent.Chunk -> {
                chunks += event.text
                _state.update { it.copy(partial = "") }
            }
            is SpeechEvent.Failed -> {
                inputMode = Input.NONE
                log.error(JournalWriter.OP_SPEECH_ERROR, event.message)
                val wasForced = forced
                forced = false
                val language = _state.value.flow?.language ?: _state.value.language
                _state.update {
                    it.copy(
                        listening = false,
                        partial = "",
                        notice = if (wasForced) notSupported(language) else it.notice,
                        error = UiError(UiText.Raw(event.message), canRetry = false),
                    )
                }
            }
            SpeechEvent.Stopped -> {
                val mode = inputMode
                inputMode = Input.NONE
                val text = chunks.joinToString(" ").trim().ifBlank { _state.value.partial.trim() }
                _state.update { it.copy(listening = false, partial = "") }
                when {
                    text.isBlank() -> _state.update { it.copy(notice = UiText.Res(R.string.answer_not_heard)) }
                    mode == Input.READ -> identify(text)
                    mode == Input.ORAL -> checkOral(text)
                }
            }
        }
    }

    /**
     * Пока шла проверка, ребёнок мог отложить задание или уйти, а то и начать другое: ответ модели
     * к тому шагу уже не относится и отбрасывается.
     */
    private fun isStale(flow: TaskFlowState, startRun: String): Boolean {
        val cur = _state.value.flow
        return runId != startRun || cur == null || cur.step != flow.step
    }

    private fun dropStale() {
        retryAction = null
        _state.update { it.copy(busy = HomeworkBusy.NONE) }
    }

    private fun identify(reading: String) {
        val page = source ?: return
        val flow = _state.value.flow ?: return
        if (flow.step != TaskStep.READ_TASK) return
        val startRun = runId
        stopSpeech()
        _state.update { it.copy(busy = HomeworkBusy.FINDING_TASK, error = null, notice = null, heard = reading) }
        retryAction = { identify(reading) }
        viewModelScope.launch {
            try {
                val task = withContext(io) { checker.identifyTask(page, reading) }
                if (isStale(flow, startRun)) return@launch dropStale()
                val next = TaskFlow.onTaskIdentified(_state.value.flow!!, task)
                retryAction = null
                _state.update { it.copy(busy = HomeworkBusy.NONE, flow = next, reply = task.reply) }
                if (task.readCorrectly) {
                    log.lessonEvent(
                        JournalWriter.OP_TASK_FOUND,
                        listOfNotNull(task.number, task.instruction.takeIf { it.isNotBlank() }).joinToString(". "),
                    )
                    say(
                        task.reply,
                        if (task.mode == AnswerMode.WRITE_ONLY) HomeworkVoice.writeOnly(next.language)
                        else HomeworkVoice.answerAloud(next.language),
                    )
                } else {
                    say(task.reply)
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (isStale(flow, startRun)) dropStale() else modelFailed(e)
            }
        }
    }

    private fun checkOral(answer: String) {
        val page = source ?: return
        val flow = _state.value.flow ?: return
        val task = flow.task ?: return
        if (flow.step != TaskStep.ORAL) return
        val startRun = runId
        stopSpeech()
        _state.update { it.copy(busy = HomeworkBusy.CHECKING_ANSWER, error = null, notice = null, heard = answer) }
        retryAction = { checkOral(answer) }
        viewModelScope.launch {
            try {
                val check = withContext(io) {
                    checker.checkOral(page, task, answer, flow.nextOralAttempt, flow.oralAnswers)
                }
                if (isStale(flow, startRun)) return@launch dropStale()
                val next = TaskFlow.onOral(_state.value.flow!!, answer, check)
                retryAction = null
                _state.update { it.copy(busy = HomeworkBusy.NONE, flow = next, reply = check.reply) }
                say(check.reply)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (isStale(flow, startRun)) dropStale() else modelFailed(e)
            }
        }
    }

    // ---- запись в тетрадь и проверка тетради ------------------------------

    /** «Я записал — сфотографировать»: дальше экран открывает камеру. */
    fun onWritten() {
        val flow = _state.value.flow ?: return
        stopSpeech()
        _state.update { it.copy(flow = TaskFlow.onWritten(flow), notice = null, error = null) }
    }

    /** «Я исправил — сфотографировать». */
    fun onFixed() {
        val flow = _state.value.flow ?: return
        stopSpeech()
        pendingNotebook = null
        _state.update { it.copy(flow = TaskFlow.onFixed(flow), notice = null, error = null) }
    }

    /** Фото тетради готово к отправке: [load] читает снимок (до 2000 px) вне главного потока. */
    fun onNotebookPhoto(load: suspend () -> PageImage) {
        val s = _state.value
        val flow = s.flow ?: return
        val task = flow.task ?: return
        if (flow.step != TaskStep.PHOTO) return
        val page = source
        if (page == null) {
            // Страница ещё грузится после перезапуска: снимок держим и отправим сразу после неё
            if (s.busy == HomeworkBusy.LOADING_PAGE) queuedNotebook = load
            return
        }
        if (s.busy != HomeworkBusy.NONE) return
        val startRun = runId
        stopSpeech()
        _state.update { it.copy(busy = HomeworkBusy.CHECKING_NOTEBOOK, error = null, notice = null) }
        retryAction = { onNotebookPhoto(load) }
        viewModelScope.launch {
            try {
                // Снимок читается один раз: «Повторить» после сбоя сети не требует новой съёмки
                val image = pendingNotebook ?: readPhoto(load).also { pendingNotebook = it }
                val check = withContext(io) { checker.checkNotebook(page, task, image, flow.acceptedOral) }
                if (isStale(flow, startRun)) return@launch dropStale()
                val next = TaskFlow.onNotebook(_state.value.flow!!, check)
                retryAction = null
                pendingNotebook = null
                _state.update { it.copy(busy = HomeworkBusy.NONE, flow = next, reply = check.reply) }
                if (next.finished) {
                    recordResult(next)
                    say(check.reply)
                } else {
                    say(check.reply, HomeworkVoice.fix(next.language))
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                if (isStale(flow, startRun)) dropStale() else modelFailed(e)
            }
        }
    }

    /** Чтение снимка вне главного потока; нехватка памяти — понятный текст, а не падение. */
    private suspend fun readPhoto(load: suspend () -> PageImage): PageImage = try {
        withContext(io) { load() }
    } catch (e: OutOfMemoryError) {
        throw UiIOException(UiText.Res(R.string.homework_photo_too_big), "Снимок не поместился в память")
    }

    // ---- отложить, итог, выход ----------------------------------------------

    /** «Отложить — разберём со взрослым». */
    fun postpone() {
        val flow = _state.value.flow ?: return
        // Во время проверки ответ модели ещё придёт и перепишет шаг — сперва дождаться его
        if (!flow.canPostpone || _state.value.busy != HomeworkBusy.NONE) return
        stopAll()
        val next = TaskFlow.postpone(flow)
        _state.update { it.copy(flow = next, busy = HomeworkBusy.NONE, error = null, notice = null, reply = null, heard = "") }
        retryAction = null
        recordResult(next)
        say(HomeworkVoice.postponed(next.language))
    }

    /**
     * Назад. true — экран остался и шагнул назад по выбору; false — с экрана пора уходить
     * (незаконченное задание при этом уже записано в историю).
     */
    fun onBack(): Boolean {
        when (_state.value.stage) {
            HomeworkStage.SUBJECT -> return false
            HomeworkStage.SOURCE -> _state.update { it.copy(stage = HomeworkStage.SUBJECT, notice = null, error = null) }
            HomeworkStage.BOOKS -> _state.update { it.copy(stage = HomeworkStage.SOURCE, error = null) }
            HomeworkStage.PAGE -> {
                savedState[KEY_BOOK_ID] = null
                _state.update { it.copy(stage = HomeworkStage.BOOKS, pageError = null) }
            }
            HomeworkStage.TASK -> {
                leave()
                return false
            }
        }
        return true
    }

    /** Уход с экрана: речь и микрофон — стоп; незаконченное задание — в историю. */
    fun leave() {
        stopAll()
        val flow = _state.value.flow ?: return
        if (!flow.finished) {
            val next = TaskFlow.abandon(flow)
            _state.update { it.copy(flow = next) }
            recordResult(next)
        }
    }

    /** Итог в историю для родителя и в журнал; запись переживает уход с экрана. */
    private fun recordResult(flow: TaskFlowState) {
        val record = TaskFlow.toRecord(flow, runId, clock()) ?: return
        if (record.outcome == TaskOutcome.DONE || record.outcome == TaskOutcome.DONE_WITH_MISTAKES) markDiaryChecked(record.outcome)
        log.lessonEvent(
            JournalWriter.OP_TASK_RESULT,
            "${flow.subject.title}${flow.pageLabel?.let { ", страница $it" }.orEmpty()}: ${outcomeWords(record.outcome)}; " +
                "устных ответов: ${record.oralAnswers.size}",
        )
        viewModelScope.launch {
            try {
                withContext(NonCancellable + io) { historyForPupil().addTask(record) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_TASK_RESULT, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(notice = UiText.Res(R.string.error_save_task)) }
            }
        }
    }

    private fun outcomeWords(outcome: TaskOutcome) = when (outcome) {
        TaskOutcome.DONE -> "выполнено"
        TaskOutcome.DONE_WITH_MISTAKES -> "с ошибками"
        TaskOutcome.POSTPONED -> "отложено"
        TaskOutcome.ABANDONED -> "не закончено"
    }

    // ---- ошибки ------------------------------------------------------------

    private fun modelFailed(e: Exception) {
        log.error(JournalWriter.OP_TASK_RESULT, e.message ?: e.javaClass.simpleName)
        val noKey = e is AiException && e.kind == AiException.Kind.NO_KEY
        // Ребёнку 7 лет трудно читать ошибку: коротко говорим, что делать
        val language = _state.value.flow?.language ?: _state.value.language
        when {
            noKey -> speak(HomeworkVoice.noKey(language))
            e is AiException && e.kind == AiException.Kind.NETWORK -> speak(HomeworkVoice.noNetwork(language))
        }
        _state.update {
            it.copy(
                busy = HomeworkBusy.NONE,
                error = UiError(if (e is AiException) e.toUiText() else e.fileErrorText(R.string.error_unknown), canRetry = !noKey),
            )
        }
    }

    /** «Повторить»: то же действие с тем же шагом. */
    fun retry() {
        val action = retryAction ?: return
        if (_state.value.error == null) return
        _state.update { it.copy(error = null) }
        action()
    }

    fun onMicDenied() {
        _state.update { it.copy(notice = UiText.Res(R.string.mic_denied)) }
    }

    /** Страница для просмотра картинкой, если она получена фото. */
    fun pagePreview(): PageImage? = source?.pageImage

    // ---- голос -------------------------------------------------------------

    /** Сказать вслух на языке учебника; текст при этом всегда виден на экране. */
    private fun say(vararg parts: String) {
        val text = parts.filter { it.isNotBlank() }.joinToString(" ")
        if (text.isBlank()) return
        lastSpoken = text
        speak(text)
    }

    /** «Послушать ещё раз». */
    fun repeat() {
        if (lastSpoken.isNotBlank()) speak(lastSpoken)
    }

    private fun speak(text: String) {
        val language = _state.value.flow?.language ?: _state.value.language
        stopSpeech()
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

    /** Кнопка «Тише». */
    fun stopSpeaking() = stopSpeech()

    private fun stopAll() {
        stopSpeech()
        if (inputMode != Input.NONE) {
            inputMode = Input.NONE
            speechInput.stop()
        }
        _state.update { it.copy(listening = false, partial = "") }
    }

    override fun onCleared() {
        activeTask?.inProgress = false
        speechInput.stop()
        voice.stop()
        speechInput.release()
        voice.release()
    }

    private companion object {
        const val KEY_STAGE = "hw_stage"
        const val KEY_SUBJECT = "hw_subject"
        const val KEY_LANGUAGE = "hw_language"
        const val KEY_BOOK_ID = "hw_book"
        const val KEY_PAGE = "hw_page"
        const val KEY_FLOW = "hw_flow"
        const val KEY_RUN = "hw_run"
        const val KEY_PHOTO = "hw_photo"
        const val KEY_REPLY = "hw_reply"
        const val KEY_HEARD = "hw_heard"
        const val KEY_DIARY_APPLIED = "hw_diary_applied"
        const val KEY_DIARY_CHECKED = "hw_diary_checked"
        const val KEY_DIARY_DROPPED = "hw_diary_dropped"
        const val KEY_PUPIL_ID = "hw_pupil_id"
        const val KEY_CHOSEN_SUBJECT = "hw_chosen_subject"
        val DIGITS = Regex("\\d+")
    }
}

/**
 * Что говорит голос на каждом шаге — на языке учебника, как запасные фразы в core
 * (HomeworkPrompts.Texts). Надписи на экране — в strings.xml.
 */
object HomeworkVoice {
    fun readTask(l: Language) = if (l == Language.BE) "Прачытай заданне ўслых." else "Прочитай задание вслух."

    fun answerAloud(l: Language) = if (l == Language.BE) "Адкажы ўслых." else "Ответь вслух."

    fun writeOnly(l: Language) =
        if (l == Language.BE) "Выканай заданне пісьмова ў сшытку, а потым сфатаграфуй." else "Выполни задание письменно в тетради, а потом сфотографируй."

    fun fix(l: Language) =
        if (l == Language.BE) "Выпраў у сшытку і сфатаграфуй яшчэ раз." else "Исправь в тетради и сфотографируй ещё раз."

    fun noNetwork(l: Language) =
        if (l == Language.BE) "Няма інтэрнэту. Папрасі дарослага праверыць сувязь." else "Нет интернета. Попроси взрослого проверить связь."

    fun noKey(l: Language) =
        if (l == Language.BE) "Папрасі дарослага ўвесці ключ у наладах." else "Попроси взрослого ввести ключ в настройках."

    fun postponed(l: Language) =
        if (l == Language.BE) "Добра, адкладзем. Разбярэм разам з дарослым." else "Хорошо, отложим. Разберём вместе со взрослым."
}

/** Аргументы маршрута режима «Домашнее задание» (они же ключи SavedStateHandle). */
object HomeworkArgs {
    /** Id записи дневника, с которой открыта проверка; нет аргумента — обычный вход. */
    const val DIARY_ID = "diaryId"
}
