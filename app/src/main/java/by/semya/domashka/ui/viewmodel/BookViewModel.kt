package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BookUiState(
    val loading: Boolean = true,
    val book: Book? = null,
    /** Открытая глава; null — оглавление. */
    val chapter: Int? = null,
    val error: UiText? = null,
    /** Поля «Открыть страницу №…»: только цифры. [pageTo] пусто — одна страница. */
    val pageFrom: String = "",
    val pageTo: String = "",
    val pageError: UiText? = null,
) {
    /** У отрывков есть печатные номера страниц (учебник с портала). */
    val hasPages: Boolean
        get() = book?.chapters?.any { ch -> ch.fragments.any { it.pageLabel != null } } == true

    /**
     * Книга «страницами-картинками» (большой PDF, не разобранный текстом): у большинства отрывков
     * текст пуст и задана страница PDF. Чтение идёт по фото страниц — нужен интернет.
     */
    val pagesAsImages: Boolean
        get() {
            val all = book?.chapters?.flatMap { it.fragments }.orEmpty()
            return all.isNotEmpty() && all.count { it.text.isBlank() && it.pdfPage != null } * 2 > all.size
        }
}

/**
 * Что читать: от отрывка ([chapter], [fragment]) до [lastChapter], [lastFragment]
 * включительно. -1 — один отрывок.
 */
data class ReadTarget(val chapter: Int, val fragment: Int, val lastChapter: Int = -1, val lastFragment: Int = -1)

/** Книга: оглавление → глава → отрывки. Чтение отрывка открывает экран чтения по адресу (глава, отрывок). */
class BookViewModel(
    private val bookId: String,
    private val shelf: BookShelf,
    journal: JournalSink = JournalSink.NONE,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    private val log = JournalWriter(journal, clock)

    private val _state = MutableStateFlow(BookUiState())
    val state: StateFlow<BookUiState> = _state

    init {
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val book = withContext(io) { shelf.open(bookId) }
                _state.update { it.copy(loading = false, book = book) }
                if (_state.value.hasPages) log.lessonEvent(JournalWriter.OP_TEXTBOOK_OPENED, book.info.title)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(loading = false, error = e.fileErrorText(R.string.book_open_failed)) }
            }
        }
    }

    /** Тихое обновление при возврате с чтения: место в книге сдвинулось. Ошибку не показывает — список уже на экране. */
    fun refresh() {
        if (_state.value.book == null) return
        viewModelScope.launch {
            try {
                val info = withContext(io) { shelf.info(bookId) }
                _state.update { s -> s.copy(book = s.book?.copy(info = info)) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
            }
        }
    }

    fun openChapter(index: Int) {
        val book = _state.value.book ?: return
        if (index in book.chapters.indices) _state.update { it.copy(chapter = index) }
    }

    fun onPageFrom(text: String) {
        _state.update { it.copy(pageFrom = text.filter(Char::isDigit).take(4), pageError = null) }
    }

    fun onPageTo(text: String) {
        _state.update { it.copy(pageTo = text.filter(Char::isDigit).take(4), pageError = null) }
    }

    /**
     * «Читать страницы»: находит отрывки печатных страниц «с N по M» (M не задано — одна страница).
     * Нет такой страницы — [BookUiState.pageError] и null. Между первой и последней страницами
     * берутся все отрывки подряд, в том числе без номера.
     */
    fun resolvePages(): ReadTarget? {
        val s = _state.value
        val book = s.book ?: return null
        val from = s.pageFrom.toIntOrNull()
        if (from == null) {
            _state.update { it.copy(pageError = UiText.Res(R.string.book_page_enter_number)) }
            return null
        }
        val to = s.pageTo.toIntOrNull() ?: from
        if (to < from) {
            _state.update { it.copy(pageError = UiText.Res(R.string.book_page_order)) }
            return null
        }
        if (to - from + 1 > MAX_PAGES) {
            _state.update { it.copy(pageError = UiText.Res(R.string.book_page_too_many, listOf(MAX_PAGES))) }
            return null
        }
        val labelled = mutableListOf<Triple<Int, Int, Int>>() // глава, отрывок, номер страницы
        book.chapters.forEachIndexed { c, ch ->
            ch.fragments.forEachIndexed { f, fr ->
                fr.pageLabel?.trim()?.toIntOrNull()?.let { labelled += Triple(c, f, it) }
            }
        }
        val start = labelled.firstOrNull { it.third == from }
        val end = labelled.lastOrNull { it.third == to }
        val missing = when {
            start == null -> from
            end == null -> to
            else -> null
        }
        if (missing != null) {
            _state.update { it.copy(pageError = UiText.Res(R.string.book_page_missing, listOf(missing))) }
            return null
        }
        start!!; end!!
        val sameFragment = start.first == end.first && start.second == end.second
        if (!sameFragment && (end.first < start.first || (end.first == start.first && end.second < start.second))) {
            _state.update { it.copy(pageError = UiText.Res(R.string.book_page_order)) }
            return null
        }
        return if (sameFragment) ReadTarget(start.first, start.second)
        else ReadTarget(start.first, start.second, end.first, end.second)
    }

    fun backToContents() {
        _state.update { it.copy(chapter = null) }
    }

    companion object {
        /** Сколько печатных страниц подряд можно взять на одно занятие: больше не помещается в сохранённое состояние. */
        const val MAX_PAGES = 10

        /** Первые слова отрывка для списка: не больше [words] слов, с многоточием, если текст длиннее. */
        fun preview(text: String, words: Int = 10): String {
            val all = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            return if (all.size <= words) all.joinToString(" ") else all.take(words).joinToString(" ") + "…"
        }
    }
}
