package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.diary.GradeBook
import by.semya.domashka.core.diary.SchoolCalendar
import by.semya.domashka.core.diary.SchoolYearCalendar
import by.semya.domashka.core.diary.Timetable
import by.semya.domashka.core.diary.TimetableBell
import by.semya.domashka.core.diary.TimetableDay
import by.semya.domashka.core.eschools.EschoolsException
import by.semya.domashka.core.eschools.SchoolsSync
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Разделы «Расписания» — как в e-schools (снимки пользователя 22.10.2026). */
enum class ScheduleSection { MENU, BELLS, CALENDAR, LESSONS, SUBJECTS }

data class ScheduleUiState(
    val loading: Boolean = true,
    val section: ScheduleSection = ScheduleSection.MENU,
    val pupils: List<Pupil> = emptyList(),
    val pupilId: String? = null,
    val today: String = "",
    val bells: List<TimetableBell> = emptyList(),
    val calendar: SchoolYearCalendar? = null,
    /** Расписание уроков класса: понедельник недели, по которой оно взято, и дни. */
    val classWeekMonday: String? = null,
    val classWeek: List<TimetableDay> = emptyList(),
    val subjects: List<String> = emptyList(),
    /** Все записи ученика — для страницы дня (свои уроки, отмены, правка времени). */
    val entries: List<DiaryEntry> = emptyList(),
    val canSync: Boolean = false,
    val syncing: Boolean = false,
    val message: UiText? = null,
    val error: UiError? = null,
) {
    val pupil: Pupil? get() = pupils.firstOrNull { it.id == pupilId }
    val pupilName: String? get() = pupil?.name
    val className: String? get() = pupil?.className?.takeIf { it.isNotBlank() }
    /** Уроков ещё не загружали — в разделах звонков, уроков и предметов подсказка «Обновить из schools.by». */
    val nothingLoaded: Boolean get() = classWeek.isEmpty()
}

/**
 * «Расписание» выбранного ученика (задача 2026-10-22-domashka-raspisanie-uchebniki): разделы как в e-schools —
 * «Расписание звонков», «Расписание четвертей и каникул», «Расписание уроков», «Список всех учебных
 * предметов». Звонки, уроки и предметы — из уроков, загруженных с schools.by; четверти и каникулы —
 * [SchoolCalendar].
 */
class ScheduleViewModel(
    private val pupils: PupilStore,
    private val diaryOf: (pupilId: String) -> DiaryStore,
    private val sync: SchoolsSync? = null,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val today: () -> String = { LocalDate.now().toString() },
) : ViewModel() {

    private val _state = MutableStateFlow(
        ScheduleUiState(
            today = today(),
            canSync = sync != null,
            calendar = SchoolCalendar.of(GradeBook.schoolYearOf(LocalDate.parse(today()))),
        ),
    )
    val state: StateFlow<ScheduleUiState> = _state

    private var entries: List<DiaryEntry> = emptyList()

    init {
        viewModelScope.launch { pupils.pupils.collect { list -> _state.update { it.copy(pupils = list) } } }
        viewModelScope.launch {
            pupils.selected.collect { p ->
                _state.update { it.copy(pupilId = p.id, loading = true, message = null, error = null) }
                load(p.id)
            }
        }
    }

    fun open(section: ScheduleSection) = _state.update { it.copy(section = section, message = null) }

    /** Назад внутри раздела: true — вернулись в меню; false — пора уходить с экрана. */
    fun onBack(): Boolean {
        if (_state.value.section == ScheduleSection.MENU) return false
        _state.update { it.copy(section = ScheduleSection.MENU) }
        return true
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

    /** «Обновить из schools.by»: уроки текущей недели выбранного ученика. */
    fun refreshFromSchools() {
        val s = sync ?: return
        val pupilId = _state.value.pupilId ?: return
        if (_state.value.syncing) return
        _state.update { it.copy(syncing = true, message = null, error = null) }
        viewModelScope.launch {
            try {
                val r = s.syncWeek(pupilId, _state.value.today)
                _state.update { it.copy(syncing = false, message = UiText.Res(R.string.schedule_sync_result, listOf(r.lessons))) }
                if (pupilId == _state.value.pupilId) load(pupilId)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                val text = if (e is EschoolsException) UiText.Raw(e.message ?: "") else UiText.Res(R.string.schedule_sync_failed)
                _state.update { it.copy(syncing = false, error = UiError(text)) }
            }
        }
    }

    private fun load(pupilId: String) {
        viewModelScope.launch {
            val list = try {
                withContext(io) { diaryOf(pupilId).load() }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(loading = false, error = UiError(UiText.Res(R.string.schedule_load_failed))) }
                return@launch
            }
            if (pupilId != _state.value.pupilId) return@launch
            entries = list
            val week = Timetable.classWeek(list, _state.value.today)
            _state.update {
                it.copy(
                    loading = false,
                    bells = Timetable.bells(list),
                    classWeekMonday = week?.first,
                    classWeek = week?.second.orEmpty(),
                    subjects = Timetable.subjects(list),
                    entries = list,
                )
            }
        }
    }
}
