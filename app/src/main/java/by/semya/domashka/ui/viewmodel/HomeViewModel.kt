package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.pupil.PupilStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** [childName] — имя выбранного ученика; [pupils] показываются переключателем, когда их больше одного. */
data class HomeUiState(
    val childName: String,
    val pupils: List<Pupil> = emptyList(),
    val selectedId: String? = null,
)

class HomeViewModel(private val pupils: PupilStore) : ViewModel() {
    val state: StateFlow<HomeUiState> = combine(pupils.pupils, pupils.selected) { all, selected ->
        HomeUiState(selected.name, all, selected.id)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        HomeUiState(pupils.selected.value.name, pupils.pupils.value, pupils.selected.value.id),
    )

    fun selectPupil(id: String) {
        viewModelScope.launch { pupils.select(id) }
    }
}
