package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.pupil.PupilSecrets
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.core.pupil.PupilStoreException
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Строка списка учеников; [hasPassword] — пароль schools.by сохранён (сам пароль на экран не выводится). */
data class PupilRow(val pupil: Pupil, val hasPassword: Boolean)

/** Форма ученика. [id] = null — новый. Пароль живёт только здесь и только в памяти; пусто — не менять. */
data class PupilForm(
    val id: String? = null,
    val name: String = "",
    val className: String = "",
    val login: String = "",
    val password: String = "",
    val hasSavedPassword: Boolean = false,
    val error: UiText? = null,
)

data class PupilsUiState(
    val rows: List<PupilRow> = emptyList(),
    val selectedId: String? = null,
    val form: PupilForm? = null,
    /** Ученик, чьё удаление ждёт подтверждения. */
    val confirmDeleteId: String? = null,
    val busy: Boolean = false,
    val message: UiText? = null,
) {
    val canDelete: Boolean get() = rows.size > 1
}

/**
 * Раздел «Ученики» в разделе родителя: имя, класс, логин и пароль schools.by. Пароль уходит только
 * в [PupilSecrets] и назад на экран не возвращается.
 */
class PupilsViewModel(
    private val pupils: PupilStore,
    private val secrets: PupilSecrets,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow(PupilsUiState())
    val state: StateFlow<PupilsUiState> = _state

    init {
        viewModelScope.launch {
            combine(pupils.pupils, pupils.selected) { all, selected -> all to selected.id }.collect { (all, selectedId) ->
                val rows = rowsOf(all)
                _state.update { it.copy(rows = rows, selectedId = selectedId) }
            }
        }
    }

    private suspend fun rowsOf(all: List<Pupil>): List<PupilRow> =
        withContext(io) { all.map { PupilRow(it, !secrets.schoolsPassword(it.id).isNullOrEmpty()) } }

    private suspend fun refreshRows() {
        val rows = rowsOf(pupils.pupils.value)
        _state.update { it.copy(rows = rows) }
    }

    fun startAdd() = _state.update { it.copy(form = PupilForm(), message = null) }

    fun startEdit(id: String) {
        val row = _state.value.rows.firstOrNull { it.pupil.id == id } ?: return
        val p = row.pupil
        _state.update {
            it.copy(
                form = PupilForm(p.id, p.name, p.className, p.schoolsLogin, hasSavedPassword = row.hasPassword),
                message = null,
            )
        }
    }

    fun closeForm() = _state.update { it.copy(form = null) }

    private fun editForm(change: (PupilForm) -> PupilForm) =
        _state.update { s -> s.form?.let { s.copy(form = change(it).copy(error = null)) } ?: s }

    fun onName(v: String) = editForm { it.copy(name = v) }
    fun onClassName(v: String) = editForm { it.copy(className = v) }
    fun onLogin(v: String) = editForm { it.copy(login = v) }
    fun onPassword(v: String) = editForm { it.copy(password = v) }

    fun select(id: String) {
        viewModelScope.launch { pupils.select(id) }
    }

    fun save() {
        val f = _state.value.form ?: return
        if (_state.value.busy) return
        val name = f.name.trim()
        if (name.isEmpty()) {
            _state.update { st -> st.copy(form = st.form?.copy(error = UiText.Res(R.string.pupils_need_name))) }
            return
        }
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                val className = f.className.trim()
                val login = f.login.trim()
                val id: String
                var loginChanged = false
                if (f.id == null) {
                    id = pupils.add(name, className, login).id
                } else {
                    id = f.id
                    val old = pupils.pupils.value.firstOrNull { it.id == id }
                    loginChanged = old != null && old.schoolsLogin != login
                    pupils.update((old ?: Pupil(id, name)).copy(name = name, className = className, schoolsLogin = login))
                }
                val passwordOk = withContext(io) {
                    var ok = true
                    if (f.password.isNotEmpty()) {
                        ok = secrets.saveSchoolsPassword(id, f.password)
                        // новый пароль или логин — старая сессия не годится
                        secrets.saveSchoolsToken(id, null)
                    } else if (loginChanged) {
                        secrets.saveSchoolsToken(id, null)
                    }
                    ok
                }
                refreshRows()
                if (passwordOk) {
                    _state.update { it.copy(busy = false, form = null, message = UiText.Res(R.string.pupils_saved)) }
                } else {
                    // ученик записан, пароль нет: форму не закрываем, чтобы повторить
                    _state.update {
                        it.copy(
                            busy = false,
                            form = f.copy(id = id, password = "", hasSavedPassword = false, error = UiText.Res(R.string.pupils_password_failed)),
                        )
                    }
                }
            } catch (e: PupilStoreException) {
                _state.update { it.copy(busy = false, form = it.form?.copy(error = UiText.Raw(e.message ?: ""))) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(busy = false, form = it.form?.copy(error = UiText.Res(R.string.error_unknown))) }
            }
        }
    }

    fun askDelete(id: String) {
        if (!_state.value.canDelete) {
            _state.update { it.copy(message = UiText.Res(R.string.pupils_last_cannot_delete)) }
            return
        }
        _state.update { it.copy(confirmDeleteId = id) }
    }

    fun cancelDelete() = _state.update { it.copy(confirmDeleteId = null) }

    fun confirmDelete() {
        val id = _state.value.confirmDeleteId ?: return
        _state.update { it.copy(confirmDeleteId = null, form = null) }
        viewModelScope.launch {
            try {
                pupils.remove(id)
                withContext(io) { secrets.clear(id) }
                refreshRows()
            } catch (e: PupilStoreException) {
                _state.update { it.copy(message = UiText.Raw(e.message ?: "")) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                _state.update { it.copy(message = UiText.Res(R.string.error_unknown)) }
            }
        }
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** Назад. true — шаг назад внутри экрана; false — уйти с экрана. */
    fun onBack(): Boolean = when {
        _state.value.confirmDeleteId != null -> { cancelDelete(); true }
        _state.value.form != null -> { closeForm(); true }
        else -> false
    }
}
