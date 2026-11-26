package by.semya.domashka.ui.viewmodel

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.ai.AnswerCache
import by.semya.domashka.core.ai.HomeworkAssistant
import by.semya.domashka.core.book.PdfPageMap
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PagesUiState(
    val loading: Boolean = true,
    /** Старый учебник разбирается заново, чтобы связать печатные номера со страницами файла. */
    val preparing: Boolean = false,
    /** Печатные номера страниц известны; иначе подпись и переход идут по номеру в файле. */
    val labelsKnown: Boolean = false,
    val error: UiText? = null,
    val title: String = "",
    val pageCount: Int = 0,
    /** Страница в файле, с 0. */
    val page: Int = 0,
    /** Печатный номер текущей страницы; null — не известен. */
    val label: String? = null,
    /** Для текущей страницы известен отрывок книги: можно «Читать эту страницу». */
    val canRead: Boolean = false,
    val jumpOpen: Boolean = false,
    val jumpText: String = "",
    val jumpError: UiText? = null,
    /** Просьба экрану прокрутить листалку к странице; экран отвечает [PagesViewModel.scrollHandled]. */
    val scrollTo: Int? = null,
    /** «Ответ» для родителя (сборка 54): текст ответа ИИ под страницей; null — окно закрыто. */
    val answer: String? = null,
    val answerBusy: Boolean = false,
    val answerError: UiText? = null,
    /** Подпись страницы, к которой относится ответ («с. 57»). */
    val answerFor: String? = null,
    /** Ответ взят из сохранённых (сборка 66): когда он был получен; null — только что от ИИ. */
    val answerSavedAt: Long? = null,
)

/**
 * Просмотр PDF-книги страницами. Аргументы навигации `id` и `page` (-1 — с места, где остановились)
 * приходят в [SavedStateHandle]; ключ `page` затем хранит текущую страницу, поэтому поворот экрана
 * и возврат после «убийства» процесса оставляют читателя на той же странице.
 */
class PagesViewModel(
    private val savedState: SavedStateHandle,
    private val shelf: BookShelf,
    private val opener: PdfPagesOpener,
    journal: JournalSink = JournalSink.NONE,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    clock: () -> Long = System::currentTimeMillis,
    /** Модель для «Ответа» — та же, что у сферы и вопросов; null — кнопки нет. */
    private val assistant: HomeworkAssistant? = null,
    /** Сохранённые ответы по заданию (сборка 66); null — не хранятся. */
    private val answerCache: AnswerCache? = null,
) : ViewModel() {

    private val bookId: String = savedState.get<String>(KEY_ID).orEmpty()
    private val log = JournalWriter(journal, clock)

    private val _state = MutableStateFlow(PagesUiState())
    val state: StateFlow<PagesUiState> = _state

    private var pages: PdfPages? = null
    private var map = PdfPageMap(emptyList())
    private var cleared = false
    /** Последняя страница просмотра: пишется по одной, лишние по пути отбрасываются (conflated). */
    private val places = Channel<Int>(Channel.CONFLATED)
    private val placeWriter = CoroutineScope(SupervisorJob() + io)
    private val failedLogged = HashSet<Int>()

    init {
        // Писарь живёт дольше экрана: канал закрывается в close(), и последняя страница дописывается
        placeWriter.launch {
            for (page in places) {
                try {
                    shelf.setViewPage(bookId, page)
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    // место не записалось — просмотр продолжается, а след остаётся в журнале
                    log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                }
            }
        }
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, preparing = false, error = null) }
        viewModelScope.launch {
            try {
                var book = withContext(io) { shelf.open(bookId) }
                val file = withContext(io) { shelf.pdfFile(bookId) }
                if (file == null) {
                    _state.update { it.copy(loading = false, preparing = false, error = UiText.Res(R.string.pages_file_missing)) }
                    return@launch
                }
                if (withContext(io) { shelf.pagesNeedPreparing(bookId) }) {
                    // книга скачана до просмотра: один раз связываем печатные номера со страницами файла
                    _state.update { it.copy(preparing = true) }
                    try {
                        if (withContext(io) { shelf.preparePages(bookId) }) book = withContext(io) { shelf.open(bookId) }
                    } catch (e: Exception) {
                        e.rethrowIfCancelled()
                        log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                    }
                }
                val opened = opener.open(file)
                if (cleared) {
                    opened.close()
                    return@launch
                }
                pages?.close()
                pages = opened
                map = PdfPageMap(book.chapters)
                val last = (opened.pageCount - 1).coerceAtLeast(0)
                val fromArg = (savedState.get<Int>(KEY_PAGE) ?: -1).takeIf { it >= 0 }
                // где остановились при просмотре; нет — у страницы места занятия
                val start = (fromArg ?: book.info.viewPage ?: pageOfPosition(book.info.lastChapter, book.info.lastFragment))
                    .coerceIn(0, last)
                savedState[KEY_PAGE] = start
                _state.update {
                    it.copy(
                        loading = false,
                        preparing = false,
                        labelsKnown = (0 until opened.pageCount).any { p -> map.labelOfPage(p) != null },
                        title = book.info.title,
                        pageCount = opened.pageCount,
                        page = start,
                        label = map.labelOfPage(start),
                        canRead = map.fragmentOfPage(start) != null,
                        scrollTo = start,
                    )
                }
                log.lessonEvent(JournalWriter.OP_TEXTBOOK_VIEWED, book.info.title)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(loading = false, preparing = false, error = e.fileErrorText(R.string.pages_open_failed)) }
            }
        }
    }

    /** Место «остановились»: в только что открытой книге (глава 0, отрывок 0) — обложка. */
    private fun pageOfPosition(chapter: Int, fragment: Int): Int =
        if (chapter == 0 && fragment == 0) 0 else map.pageOfFragment(chapter, fragment) ?: 0

    /** Листалка остановилась на странице [page] (читатель перелистнул): запоминаем место. */
    fun onPage(page: Int) {
        val s = _state.value
        if (s.pageCount == 0 || page !in 0 until s.pageCount || page == s.page) return
        show(page, scroll = false)
    }

    /** Экран выполнил просьбу [PagesUiState.scrollTo]. */
    fun scrollHandled() {
        _state.update { it.copy(scrollTo = null) }
    }

    private fun show(page: Int, scroll: Boolean) {
        savedState[KEY_PAGE] = page
        _state.update {
            it.copy(
                page = page,
                label = map.labelOfPage(page),
                canRead = map.fragmentOfPage(page) != null,
                scrollTo = if (scroll) page else it.scrollTo,
            )
        }
        rememberPlace(page)
    }

    /** Страница просмотра запоминается отдельно от места занятия: «Продолжить» у ребёнка не сдвигается. */
    private fun rememberPlace(page: Int) {
        places.trySend(page)
    }

    // ---- переход по номеру ----

    fun openJump() {
        _state.update { it.copy(jumpOpen = true, jumpText = "", jumpError = null) }
    }

    fun closeJump() {
        _state.update { it.copy(jumpOpen = false, jumpError = null) }
    }

    fun onJumpText(text: String) {
        _state.update { it.copy(jumpText = text.filter(Char::isDigit).take(4), jumpError = null) }
    }

    /** По печатному номеру, если у книги они есть, иначе по номеру страницы в файле. */
    fun jump() {
        val s = _state.value
        val number = s.jumpText.toIntOrNull()
        if (number == null) {
            _state.update { it.copy(jumpError = UiText.Res(R.string.book_page_enter_number)) }
            return
        }
        val target: Int?
        if (s.labelsKnown) {
            target = map.pageOfLabel(number)
            if (target == null) {
                _state.update { it.copy(jumpError = UiText.Res(R.string.book_page_missing, listOf(number))) }
                return
            }
        } else {
            if (number !in 1..s.pageCount) {
                _state.update { it.copy(jumpError = UiText.Res(R.string.pages_jump_out_of_file, listOf(s.pageCount))) }
                return
            }
            target = number - 1
        }
        _state.update { it.copy(jumpOpen = false, jumpError = null) }
        show(target, scroll = true)
    }

    // ---- чтение страницы ----

    /** «Читать эту страницу»: адрес отрывка текущей страницы; null — для неё отрывок не известен. */
    fun readTarget(): ReadTarget? {
        val address = map.fragmentOfPage(_state.value.page) ?: return null
        return ReadTarget(address.chapter, address.fragment)
    }

    // ---- рисование ----

    /** Страница картинкой; null — не нарисовалась (экран покажет «Страница не открылась» и «Повторить»). */
    suspend fun render(page: Int, widthPx: Int): Bitmap? {
        val source = pages ?: return null
        return try {
            source.render(page, widthPx)
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            if (failedLogged.add(page)) log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
            null
        }
    }

    /** Экран ушёл в фон: нарисованные страницы сбрасываются, файл остаётся открытым. */
    fun trim() {
        pages?.trim()
    }

    /** Уход с экрана: файл и память страниц освобождаются. Повторный вызов безвреден. */
    fun close() {
        cleared = true
        pages?.close()
        pages = null
        places.close()
    }

    override fun onCleared() = close()

    companion object {
        /** Ключи SavedStateHandle: имена аргументов маршрута [by.semya.domashka.ui.navigation.Routes.PAGES]. */
        const val KEY_ID = "id"
        const val KEY_PAGE = "page"
    }

    // ---- «Ответ» для родителя ---------------------------------------------------------------

    val canAnswer: Boolean get() = assistant != null

    /**
     * ПИН родителя принят: ответ ИИ на задание [task] по текущей странице — снимок страницы уходит модели.
     * Ответ на это задание уже сохранён (то же задание, учебник, страница, не старше 14 дней) — он показывается
     * сразу, без нового запроса. [fresh] — «Решить заново»: запрос к ИИ, новый ответ заменяет сохранённый.
     */
    fun requestAnswer(task: String, fresh: Boolean = false) {
        val ai = assistant ?: return
        val s = _state.value
        if (s.answerBusy || s.pageCount == 0) return
        val page = s.page
        val label = s.label
        _state.update { it.copy(answerBusy = true, answerError = null, answer = null, answerSavedAt = null, answerFor = label ?: (page + 1).toString()) }
        viewModelScope.launch {
            try {
                if (!fresh) {
                    val saved = try {
                        answerCache?.get(bookId, page, task)
                    } catch (e: Exception) {
                        e.rethrowIfCancelled()
                        null
                    }
                    if (saved != null) {
                        _state.update { it.copy(answerBusy = false, answer = saved.answer, answerSavedAt = saved.savedAt) }
                        return@launch
                    }
                }
                val image = withContext(io) { shelf.pdfPageImage(bookId, page) }
                val text = ai.parentAnswer(task, image, label)
                _state.update { it.copy(answerBusy = false, answer = text) }
                try {
                    answerCache?.put(bookId, page, task, text)
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    log.error(JournalWriter.OP_BOOK_ERROR, "Ответ не сохранён: " + (e.message ?: e.javaClass.simpleName))
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, "Ответ: " + (e.message ?: e.javaClass.simpleName))
                _state.update { it.copy(answerBusy = false, answerError = e.toUiText()) }
            }
        }
    }

    fun closeAnswer() = _state.update { it.copy(answer = null, answerError = null, answerBusy = false, answerFor = null, answerSavedAt = null) }
}
