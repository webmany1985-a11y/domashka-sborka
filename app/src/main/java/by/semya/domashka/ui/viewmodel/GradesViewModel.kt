package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.book.TextbookMatch
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.diary.GradeBook
import by.semya.domashka.core.diary.GradePeriod
import by.semya.domashka.core.eschools.EschoolsException
import by.semya.domashka.core.eschools.SchoolsSync
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Ход загрузки оценок с schools.by: неделя [done] из [total]. */
data class GradesSyncProgress(val done: Int, val total: Int)

data class GradesUiState(
    val loading: Boolean = true,
    val pupils: List<Pupil> = emptyList(),
    val pupilId: String? = null,
    val schoolYear: Int = 0,
    /** 1–4 — четверть, null — год. */
    val quarter: Int? = null,
    val period: GradePeriod = GradePeriod(emptyList()),
    /** Для «Года»: средние по четвертям и их среднее. */
    val quarterAverages: List<Double?> = emptyList(),
    val averageOfQuarters: Double? = null,
    val canSync: Boolean = false,
    val progress: GradesSyncProgress? = null,
    val message: UiText? = null,
    val error: UiError? = null,
) {
    val pupilName: String? get() = pupils.firstOrNull { it.id == pupilId }?.name
}

/**
 * «Оценки» выбранного ученика (задача 2026-10-22-domashka-ocenki): отметки по предметам и средние за
 * четверть и год — из отметок уроков в дневнике ([GradeBook]). «Загрузить оценки за четверть / год» —
 * загрузка с schools.by всех недель периода по очереди.
 */
class GradesViewModel(
    private val pupils: PupilStore,
    private val diaryOf: (pupilId: String) -> DiaryStore,
    private val sync: SchoolsSync? = null,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> LocalDate = { LocalDate.now() },
) : ViewModel() {

    private val _state = MutableStateFlow(initial())
    val state: StateFlow<GradesUiState> = _state

    private var entries: List<DiaryEntry> = emptyList()
    private var syncJob: Job? = null

    private fun initial(): GradesUiState {
        val now = today()
        return GradesUiState(schoolYear = GradeBook.schoolYearOf(now), quarter = GradeBook.quarterOf(now), canSync = sync != null)
    }

    init {
        viewModelScope.launch { pupils.pupils.collect { list -> _state.update { it.copy(pupils = list) } } }
        viewModelScope.launch {
            pupils.selected.collect { p ->
                syncJob?.cancel()
                _state.update { it.copy(pupilId = p.id, loading = true, progress = null, message = null, error = null) }
                load(p.id)
            }
        }
    }

    /** 1–4 — четверть, null — год. */
    fun selectQuarter(q: Int?) {
        _state.update { it.copy(quarter = q) }
        show()
    }

    fun selectPupil(id: String) {
        viewModelScope.launch {
            try {
                pupils.select(id)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
            }
        }
    }

    fun reload() {
        _state.value.pupilId?.let(::load)
    }

    /** Загрузить с schools.by недели показанной четверти (или года) — от её начала до сегодня. */
    fun syncPeriod() {
        val s = sync ?: return
        val pupilId = _state.value.pupilId ?: return
        if (_state.value.progress != null) return
        val year = _state.value.schoolYear
        val q = _state.value.quarter
        val from = if (q == null) GradeBook.yearStart(year) else GradeBook.quarterStart(year, q)
        val end = when {
            q == null -> LocalDate.of(year + 1, 5, 31)
            else -> GradeBook.quarterEnd(year, q) ?: if (q == 4) LocalDate.of(year + 1, 5, 31) else GradeBook.quarterStart(year, q + 1).minusDays(1)
        }
        val to = minOf(today(), end)
        if (from.isAfter(today())) {
            _state.update { it.copy(message = UiText.Res(R.string.grades_sync_future)) }
            return
        }
        val weeks = GradeBook.mondays(from, to)
        _state.update { it.copy(progress = GradesSyncProgress(0, weeks.size), message = null, error = null) }
        syncJob = viewModelScope.launch {
            var lessons = 0
            for ((i, monday) in weeks.withIndex()) {
                try {
                    lessons += s.syncWeek(pupilId, monday.toString()).lessons
                } catch (e: Exception) {
                    e.rethrowIfCancelled()
                    val text = if (e is EschoolsException) UiText.Raw(e.message ?: "") else UiText.Res(R.string.grades_sync_failed)
                    _state.update { it.copy(progress = null, error = UiError(text)) }
                    if (pupilId == _state.value.pupilId) load(pupilId)
                    return@launch
                }
                _state.update { it.copy(progress = GradesSyncProgress(i + 1, weeks.size)) }
            }
            _state.update { it.copy(progress = null, message = UiText.Res(R.string.grades_sync_done, listOf(weeks.size, lessons))) }
            if (pupilId == _state.value.pupilId) load(pupilId)
        }
    }

    private fun load(pupilId: String) {
        viewModelScope.launch {
            val list = try {
                withContext(io) { diaryOf(pupilId).load() }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(loading = false, error = UiError(UiText.Res(R.string.grades_load_failed))) }
                return@launch
            }
            if (pupilId != _state.value.pupilId) return@launch
            entries = list
            show()
        }
    }

    private fun show() {
        val s = _state.value
        val grade = s.pupils.firstOrNull { it.id == s.pupilId }?.className?.let(TextbookMatch::pupilGrade)
        _state.update {
            it.copy(
                loading = false,
                period = GradeBook.period(entries, s.schoolYear, s.quarter, grade),
                quarterAverages = GradeBook.quarterAverages(entries, s.schoolYear, grade),
                averageOfQuarters = GradeBook.averageOfQuarters(entries, s.schoolYear, grade),
            )
        }
    }
}
