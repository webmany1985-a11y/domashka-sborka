package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

enum class JournalFilter { ALL, MODEL, CHAT, ERRORS }

data class JournalUiState(
    val loading: Boolean = true,
    val entries: List<JournalEntry> = emptyList(),
    val filter: JournalFilter = JournalFilter.ALL,
    val selectedId: String? = null,
    val loadError: UiText? = null,
    val confirmClear: Boolean = false,
    val uploading: Boolean = false,
    /** Итог «Выгрузить в репозиторий» или сбой действия. */
    val message: UiText? = null,
    val messageIsError: Boolean = false,
    /** Файл для «Поделиться»: экран открывает системный выбор и сообщает [JournalViewModel.onShared]. */
    val shareFile: File? = null,
) {
    /** Записи под фильтром, новые сверху. */
    val visible: List<JournalEntry>
        get() = entries.filter { matches(it, filter) }

    val selected: JournalEntry? get() = entries.firstOrNull { it.id == selectedId }

    companion object {
        fun matches(entry: JournalEntry, filter: JournalFilter): Boolean = when (filter) {
            JournalFilter.ALL -> true
            JournalFilter.MODEL -> entry.kind == JournalKind.MODEL_REQUEST
            JournalFilter.CHAT -> entry.kind == JournalKind.CHAT_TURN
            JournalFilter.ERRORS -> entry.kind == JournalKind.ERROR || entry.error != null
        }
    }
}

/** «Для родителя → Журнал» (критерии 8, 9). */
class JournalViewModel(
    private val journal: JournalBook,
    private val uploader: JournalUpload,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(JournalUiState())
    val state: StateFlow<JournalUiState> = _state

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            try {
                val all = withContext(io) { journal.load() }
                // Новые сверху; при равном времени порядок записи сохраняется (сортировка устойчива)
                _state.update { it.copy(loading = false, entries = all.sortedByDescending(JournalEntry::at), loadError = null) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(loading = false, loadError = UiText.Res(R.string.journal_load_failed)) }
            }
        }
    }

    fun onFilter(filter: JournalFilter) {
        _state.update { it.copy(filter = filter, selectedId = null) }
    }

    fun open(id: String) {
        _state.update { it.copy(selectedId = id) }
    }

    fun close() {
        _state.update { it.copy(selectedId = null) }
    }

    fun askClear() {
        _state.update { it.copy(confirmClear = true) }
    }

    fun cancelClear() {
        _state.update { it.copy(confirmClear = false) }
    }

    fun confirmClear() {
        _state.update { it.copy(confirmClear = false) }
        viewModelScope.launch {
            try {
                withContext(io) { journal.clear() }
                _state.update { it.copy(entries = emptyList(), selectedId = null, message = UiText.Res(R.string.journal_cleared), messageIsError = false) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(message = UiText.Res(R.string.journal_clear_failed), messageIsError = true) }
            }
        }
    }

    /** «Поделиться»: готовит файл; системный выбор открывает экран. */
    fun share() {
        viewModelScope.launch {
            try {
                val file = withContext(io) { journal.exportFile() }
                _state.update { it.copy(shareFile = file, message = null) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(message = UiText.Res(R.string.journal_share_failed), messageIsError = true) }
            }
        }
    }

    fun onShared() {
        _state.update { it.copy(shareFile = null) }
    }

    fun onShareUnavailable() {
        _state.update { it.copy(shareFile = null, message = UiText.Res(R.string.journal_share_failed), messageIsError = true) }
    }

    fun upload() {
        if (_state.value.uploading) return
        _state.update { it.copy(uploading = true, message = null) }
        viewModelScope.launch {
            try {
                val result = withContext(io) { uploader.upload() }
                _state.update { it.copy(uploading = false, message = UiText.Raw(result), messageIsError = false) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                val text = if (!e.message.isNullOrBlank() && e is IOException) UiText.Raw(e.message!!)
                else UiText.Res(R.string.journal_upload_failed)
                _state.update { it.copy(uploading = false, message = text, messageIsError = true) }
            }
        }
    }
}
