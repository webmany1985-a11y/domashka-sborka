package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.catalog.TeachingLanguage
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookQuery
import by.semya.domashka.core.catalog.TextbookSourceException
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale

data class TextbookSearchUiState(
    val grade: Int = DEFAULT_GRADE,
    val language: TeachingLanguage = TeachingLanguage.ALL,
    /** Слово из названия; пусто — без поиска по названию. */
    val text: String = "",
    val loading: Boolean = true,
    val items: List<TextbookEntry> = emptyList(),
    /** Номер показанной страницы списка, с 0. */
    val page: Int = 0,
    val lastPage: Int = 0,
    val error: UiText? = null,
    /** Загрузки по id учебника — из [TextbookDownloads], переживают уход с экрана. */
    val downloads: Map<String, TextbookDownloadState> = emptyMap(),
    /** Учебник, отмена загрузки которого ждёт подтверждения. */
    val confirmCancel: TextbookEntry? = null,
    /** Не удалось даже поставить загрузку (нет связи с порталом и т. п.). */
    val downloadError: UiText? = null,
) {
    val canGoBack: Boolean get() = page > 0
    val canGoForward: Boolean get() = page < lastPage

    companion object {
        const val DEFAULT_GRADE = 2
        val GRADES = 1..11
    }
}

/** «МБ» с запятой по-русски: 3 250 000 байт → «3,1». */
fun megabytes(bytes: Long): String = String.format(Locale("ru"), "%.1f", bytes / (1024.0 * 1024.0))

/**
 * «Найти учебник»: поиск по классу, языку обучения и названию; скачивание — через
 * фоновые загрузки [TextbookDownloads]. Запрос и страница живут в ViewModel — переживают уход в книгу и возврат.
 */
class TextbookSearchViewModel(
    private val source: TextbookSource,
    private val downloads: TextbookDownloads,
    journal: JournalSink = JournalSink.NONE,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val log = JournalWriter(journal, clock)

    private val _state = MutableStateFlow(TextbookSearchUiState())
    val state: StateFlow<TextbookSearchUiState> = _state

    private var searchJob: Job? = null

    init {
        // Состояние загрузок живёт вне ViewModel: новый экран сразу видит идущие
        viewModelScope.launch {
            downloads.states.collect { map -> _state.update { it.copy(downloads = map) } }
        }
        search()
    }

    fun onGrade(grade: Int) {
        if (grade !in TextbookSearchUiState.GRADES || grade == _state.value.grade) return
        _state.update { it.copy(grade = grade, page = 0) }
        search()
    }

    fun onLanguage(language: TeachingLanguage) {
        if (language == _state.value.language) return
        _state.update { it.copy(language = language, page = 0) }
        search()
    }

    /** Набор слова; сам поиск — по «Найти» ([search]), чтобы не ходить в сеть на каждую букву. */
    fun onText(text: String) {
        _state.update { it.copy(text = text) }
    }

    /** «Найти»: с первой страницы списка. */
    fun submit() {
        _state.update { it.copy(page = 0) }
        search()
    }

    fun nextPage() {
        val s = _state.value
        if (!s.canGoForward || s.loading) return
        _state.update { it.copy(page = it.page + 1) }
        search()
    }

    fun previousPage() {
        val s = _state.value
        if (!s.canGoBack || s.loading) return
        _state.update { it.copy(page = it.page - 1) }
        search()
    }

    /** Повторить последний запрос (и после сбоя, и «обновить»). */
    fun search() {
        val s = _state.value
        val query = TextbookQuery(grade = s.grade, language = s.language, text = s.text.trim(), page = s.page)
        _state.update { it.copy(loading = true, error = null) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            try {
                val result = withContext(io) { source.search(query) }
                _state.update {
                    it.copy(loading = false, items = result.items, page = result.page, lastPage = result.lastPage, error = null)
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_TEXTBOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(loading = false, items = emptyList(), lastPage = 0, error = e.textbookErrorText()) }
            }
        }
    }

    // ---- скачивание -----------------------------------------------------------

    /** Сверка с системным загрузчиком; зовётся при открытии экрана. */
    fun refresh() {
        viewModelScope.launch {
            try {
                downloads.refresh()
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_TEXTBOOK_ERROR, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** «Скачать» и «Повторить». Загрузка идёт в фоне и не зависит от экрана. */
    fun download(entry: TextbookEntry) {
        _state.update { it.copy(downloadError = null) }
        viewModelScope.launch {
            try {
                downloads.start(entry)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_TEXTBOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(downloadError = e.textbookErrorText()) }
            }
        }
    }

    /** «Отменить» у идущей загрузки: сперва вопрос, недокачанное удалится. */
    fun askCancel(entry: TextbookEntry) {
        _state.update { it.copy(confirmCancel = entry) }
    }

    fun dismissCancel() {
        _state.update { it.copy(confirmCancel = null) }
    }

    fun confirmCancel() {
        val entry = _state.value.confirmCancel ?: return
        _state.update { it.copy(confirmCancel = null) }
        cancelNow(entry)
    }

    /** Убрать сорвавшуюся загрузку: удалять нечего, вопрос не нужен. */
    fun dismissFailed(entry: TextbookEntry) = cancelNow(entry)

    private fun cancelNow(entry: TextbookEntry) {
        viewModelScope.launch {
            try {
                downloads.cancel(entry.id)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_TEXTBOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(downloadError = e.textbookErrorText()) }
            }
        }
    }

    /** Текст сбоя: от портала — как есть; обрыв связи — понятная просьба; прочее — общая фраза. */
    private fun Throwable.textbookErrorText(): UiText = when {
        this is TextbookSourceException && !message.isNullOrBlank() -> UiText.Raw(message!!)
        this is IOException -> UiText.Res(R.string.textbook_no_network)
        else -> UiText.Res(R.string.textbook_failed)
    }
}
