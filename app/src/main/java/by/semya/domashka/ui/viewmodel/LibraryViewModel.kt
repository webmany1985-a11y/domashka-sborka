package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.book.TextbookMatch
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LibraryUiState(
    val loading: Boolean = true,
    val books: List<BookInfo> = emptyList(),
    /** Идёт разбор выбранного файла («Загружаю книгу…»). */
    val importing: Boolean = false,
    val error: UiText? = null,
    /** Книга, удаление которой ждёт подтверждения. */
    val confirmDelete: BookInfo? = null,
    /** Незавершённые загрузки учебников — блок «Загружаются» над списком. */
    val downloading: List<DownloadItem> = emptyList(),
    /** Загрузка, отмена которой ждёт подтверждения. */
    val confirmCancel: DownloadItem? = null,
    /** Выбранный ученик и его класс (из профиля); null — не известен. */
    val pupilName: String? = null,
    val pupilGrade: Int? = null,
    /** Показывать только учебники класса ученика (и книги без класса). */
    val onlyPupil: Boolean = true,
    /** Книга, класс которой правится. */
    val gradeFor: BookInfo? = null,
) {
    /** Отбор работает, только если класс ученика известен. */
    val filterActive: Boolean get() = onlyPupil && pupilGrade != null

    /** Книги на экране: при отборе — класса ученика и без известного класса. */
    val shownBooks: List<BookInfo>
        get() = if (!filterActive) books else books.filter { b -> TextbookMatch.gradeOf(b).let { it == null || it == pupilGrade } }
}

/** «Мои книги» (критерии 3, 5, 6): список, загрузка файла, удаление с подтверждением. */
class LibraryViewModel(
    private val shelf: BookShelf,
    private val downloads: TextbookDownloads,
    journal: JournalSink = JournalSink.NONE,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    clock: () -> Long = System::currentTimeMillis,
    /** Выбранный ученик — для отбора учебников по его классу; null — без отбора. */
    private val pupils: PupilStore? = null,
) : ViewModel() {

    private val log = JournalWriter(journal, clock)

    private val _state = MutableStateFlow(LibraryUiState())
    val state: StateFlow<LibraryUiState> = _state

    init {
        load()
        pupils?.let { store ->
            viewModelScope.launch {
                store.selected.collect { p ->
                    _state.update { it.copy(pupilName = p.name, pupilGrade = TextbookMatch.pupilGrade(p.className)) }
                }
            }
        }
        // Окончившаяся загрузка — книга появляется в списке сама
        viewModelScope.launch {
            var done = emptySet<String>()
            combine(downloads.states, downloads.titles) { states, titles -> states to titles }.collect { (states, titles) ->
                val nowDone = states.filterValues { it is TextbookDownloadState.Done }.keys
                val finished = (nowDone - done).isNotEmpty()
                done = nowDone
                _state.update { s ->
                    val items = unfinishedDownloads(states, titles)
                    s.copy(downloading = items, confirmCancel = s.confirmCancel?.takeIf { c -> items.any { it.entryId == c.entryId } })
                }
                if (finished) load()
            }
        }
    }

    /** Сверка с системным загрузчиком: докачанное, пока приложение было закрыто, попадёт в список. */
    fun refresh() {
        viewModelScope.launch {
            try {
                downloads.refresh()
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /** «Отменить» в блоке «Загружаются»: идущую — после вопроса, сорвавшуюся — сразу. */
    fun askCancelDownload(entryId: String) {
        val item = _state.value.downloading.firstOrNull { it.entryId == entryId } ?: return
        if (item.state is TextbookDownloadState.Failed) cancelDownload(entryId) else _state.update { it.copy(confirmCancel = item) }
    }

    fun dismissCancelDownload() {
        _state.update { it.copy(confirmCancel = null) }
    }

    fun confirmCancelDownload() {
        val item = _state.value.confirmCancel ?: return
        _state.update { it.copy(confirmCancel = null) }
        cancelDownload(item.entryId)
    }

    private fun cancelDownload(entryId: String) {
        viewModelScope.launch {
            try {
                downloads.cancel(entryId)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(error = UiText.Res(R.string.library_cancel_download_failed)) }
            }
        }
    }

    /** Список; зовётся и при возврате на экран — место в книге могло сдвинуться. */
    fun load() {
        viewModelScope.launch {
            try {
                val books = withContext(io) { shelf.list() }
                _state.update { it.copy(loading = false, books = books.sortedByDescending(BookInfo::addedAt), error = null) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(loading = false, error = UiText.Res(R.string.library_load_failed)) }
            }
        }
    }

    /** Выбран файл ([uri] — строка адреса). Сбой разбора — понятный текст, без падения. */
    fun import(uri: String) {
        if (_state.value.importing) return
        _state.update { it.copy(importing = true, error = null) }
        viewModelScope.launch {
            try {
                withContext(io) { shelf.import(uri) }
                val books = withContext(io) { shelf.list() }
                _state.update { it.copy(importing = false, books = books.sortedByDescending(BookInfo::addedAt)) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                // Текст IOException из разбора уже написан для человека
                _state.update { it.copy(importing = false, error = e.fileErrorText(R.string.library_import_failed)) }
            }
        }
    }

    /** Не удалось открыть выбор файла на телефоне. */
    fun onPickerUnavailable() {
        _state.update { it.copy(error = UiText.Res(R.string.library_picker_unavailable)) }
    }

    fun askDelete(id: String) {
        _state.update { s -> s.copy(confirmDelete = s.books.firstOrNull { it.id == id }) }
    }

    fun cancelDelete() {
        _state.update { it.copy(confirmDelete = null) }
    }

    fun confirmDelete() {
        val book = _state.value.confirmDelete ?: return
        _state.update { it.copy(confirmDelete = null) }
        viewModelScope.launch {
            try {
                withContext(io) { shelf.delete(book.id) }
                _state.update { s -> s.copy(books = s.books.filterNot { it.id == book.id }) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(error = UiText.Res(R.string.library_delete_failed)) }
            }
        }
    }

    fun setOnlyPupil(on: Boolean) {
        _state.update { it.copy(onlyPupil = on) }
    }

    fun askGrade(id: String) {
        _state.update { s -> s.copy(gradeFor = s.books.firstOrNull { it.id == id }) }
    }

    fun dismissGrade() {
        _state.update { it.copy(gradeFor = null) }
    }

    /** Класс выбран вручную; null — «по названию». */
    fun setGrade(grade: Int?) {
        val book = _state.value.gradeFor ?: return
        _state.update { it.copy(gradeFor = null) }
        viewModelScope.launch {
            try {
                withContext(io) { shelf.setGrade(book.id, grade) }
                _state.update { s -> s.copy(books = s.books.map { if (it.id == book.id) it.copy(grade = grade) else it }) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                log.error(JournalWriter.OP_BOOK_ERROR, e.message ?: e.javaClass.simpleName)
                _state.update { it.copy(error = UiText.Res(R.string.library_grade_failed)) }
            }
        }
    }
}
