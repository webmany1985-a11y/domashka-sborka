package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.history.HistoryStore
import by.semya.domashka.core.homework.TaskRecord
import by.semya.domashka.core.lesson.LessonRecord
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Разделы истории родителя. */
enum class HistoryTab { LESSONS, TASKS }

data class HistoryUiState(
    val loading: Boolean = true,
    val lessons: List<LessonRecord> = emptyList(),
    val selected: LessonRecord? = null,
    val tab: HistoryTab = HistoryTab.LESSONS,
    /** Домашние задания, новые первыми. */
    val tasks: List<TaskRecord> = emptyList(),
    val selectedTask: TaskRecord? = null,
    val error: UiText? = null,
)

/** [pupils] — выбранный ученик: при его смене история перечитывается (у каждого своя). null — одна история. */
class HistoryViewModel(private val historyStore: HistoryStore, private val pupils: PupilStore? = null) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state

    init {
        if (pupils == null) {
            load()
        } else {
            viewModelScope.launch {
                pupils.selected.map { it.id }.distinctUntilChanged().collect {
                    _state.update { s -> s.copy(selected = null, selectedTask = null) }
                    load()
                }
            }
        }
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val lessons = historyStore.load()
                val tasks = historyStore.loadTasks()
                _state.update { it.copy(loading = false, lessons = lessons, tasks = tasks) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(loading = false, error = UiText.Res(R.string.history_error)) }
            }
        }
    }

    fun open(id: String) {
        _state.update { s -> s.copy(selected = s.lessons.firstOrNull { it.id == id }) }
    }

    fun close() {
        _state.update { it.copy(selected = null, selectedTask = null) }
    }

    fun showTab(tab: HistoryTab) {
        _state.update { it.copy(tab = tab, selected = null, selectedTask = null) }
    }

    fun openTask(id: String) {
        _state.update { s -> s.copy(selectedTask = s.tasks.firstOrNull { it.id == id }) }
    }
}
