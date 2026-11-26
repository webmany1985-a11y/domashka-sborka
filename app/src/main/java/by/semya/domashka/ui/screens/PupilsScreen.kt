package by.semya.domashka.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.PupilForm
import by.semya.domashka.ui.viewmodel.PupilRow
import by.semya.domashka.ui.viewmodel.PupilsUiState
import by.semya.domashka.ui.viewmodel.PupilsViewModel

/** Все действия экрана «Ученики» — чтобы превью и тесты подставляли пустые. */
data class PupilsCallbacks(
    val onAdd: () -> Unit = {},
    val onEdit: (String) -> Unit = {},
    val onSelect: (String) -> Unit = {},
    val onAskDelete: (String) -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    val onCancelDelete: () -> Unit = {},
    val onName: (String) -> Unit = {},
    val onClassName: (String) -> Unit = {},
    val onLogin: (String) -> Unit = {},
    val onPassword: (String) -> Unit = {},
    val onSave: () -> Unit = {},
    val onCloseForm: () -> Unit = {},
    val onDismissMessage: () -> Unit = {},
    val onBack: () -> Unit = {},
)

/** «Ученики»: список с выбором, добавление, изменение и удаление (последнего нельзя). */
@Composable
fun PupilsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: PupilsViewModel = viewModel { PupilsViewModel(container.pupilStore, container.pupilSecrets) }
    val state by vm.state.collectAsStateWithLifecycle()
    val leave = { if (!vm.onBack()) onBack() }
    BackHandler(onBack = leave)
    PupilsContent(
        state,
        PupilsCallbacks(
            onAdd = vm::startAdd, onEdit = vm::startEdit, onSelect = vm::select,
            onAskDelete = vm::askDelete, onConfirmDelete = vm::confirmDelete, onCancelDelete = vm::cancelDelete,
            onName = vm::onName, onClassName = vm::onClassName, onLogin = vm::onLogin, onPassword = vm::onPassword,
            onSave = vm::save, onCloseForm = vm::closeForm, onDismissMessage = vm::dismissMessage, onBack = leave,
        ),
    )
}

@Composable
fun PupilsContent(state: PupilsUiState, cb: PupilsCallbacks) {
    val form = state.form
    ScreenFrame(
        title = stringResource(
            when {
                form == null -> R.string.pupils_title
                form.id == null -> R.string.pupils_new_title
                else -> R.string.pupils_edit_title
            },
        ),
        onBack = cb.onBack,
    ) {
        if (form != null) FormPart(form, state, cb) else ListPart(state, cb)
    }
    if (state.confirmDeleteId != null) {
        AlertDialog(
            onDismissRequest = cb.onCancelDelete,
            title = { Text(stringResource(R.string.pupils_delete_title)) },
            text = { Text(stringResource(R.string.pupils_delete_text)) },
            confirmButton = {
                TextButton(cb.onConfirmDelete, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.pupils_delete)) }
            },
            dismissButton = {
                TextButton(cb.onCancelDelete, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.pupils_cancel)) }
            },
        )
    }
}

@Composable
private fun ListPart(state: PupilsUiState, cb: PupilsCallbacks) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        state.message?.let { NoticeCard(it) { SmallTextButton(stringResource(R.string.pupils_close), cb.onDismissMessage) } }
        Text(stringResource(R.string.pupils_hint), style = MaterialTheme.typography.bodyLarge)
        state.rows.forEach { row -> PupilCard(row, row.pupil.id == state.selectedId, state.canDelete, cb) }
        BigButton(stringResource(R.string.pupils_add), cb.onAdd)
    }
}

@Composable
private fun PupilCard(row: PupilRow, selected: Boolean, canDelete: Boolean, cb: PupilsCallbacks) {
    val p = row.pupil
    Card(
        Modifier.fillMaxWidth(),
        colors = if (selected) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                listOf(p.name, p.className).filter { it.isNotBlank() }.joinToString(", "),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            val login = if (p.schoolsLogin.isBlank()) stringResource(R.string.pupils_row_no_login)
            else stringResource(R.string.pupils_row_login, p.schoolsLogin)
            val password = stringResource(if (row.hasPassword) R.string.pupils_row_password_saved else R.string.pupils_row_password_none)
            Text("$login · $password", style = MaterialTheme.typography.bodyMedium)
            if (selected) Text(stringResource(R.string.pupils_selected), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!selected) SmallTextButton(stringResource(R.string.pupils_select), { cb.onSelect(p.id) })
                SmallTextButton(stringResource(R.string.pupils_edit), { cb.onEdit(p.id) })
                if (canDelete) SmallTextButton(stringResource(R.string.pupils_delete), { cb.onAskDelete(p.id) })
            }
        }
    }
}

@Composable
private fun FormPart(form: PupilForm, state: PupilsUiState, cb: PupilsCallbacks) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = form.name,
            onValueChange = cb.onName,
            modifier = Modifier.fillMaxWidth(),
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp),
            label = { Text(stringResource(R.string.pupils_name)) },
            singleLine = true,
        )
        OutlinedTextField(
            value = form.className,
            onValueChange = cb.onClassName,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.pupils_class)) },
            singleLine = true,
        )
        OutlinedTextField(
            value = form.login,
            onValueChange = cb.onLogin,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.pupils_login)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
        )
        val eye1 = rememberSecret()
        OutlinedTextField(
            value = form.password,
            onValueChange = cb.onPassword,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.pupils_password)) },
            singleLine = true,
            visualTransformation = eye1.transformation, trailingIcon = eye1.icon,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = {
                Text(stringResource(if (form.hasSavedPassword) R.string.pupils_password_saved else R.string.pupils_password_none))
            },
        )
        form.error?.let { Text(it.asString(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error) }
        BigButton(stringResource(R.string.pupils_save), cb.onSave, enabled = !state.busy)
        OutlinedButton(cb.onCloseForm, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Text(stringResource(R.string.pupils_cancel), fontSize = 18.sp)
        }
    }
}

private val SampleRows = listOf(
    PupilRow(Pupil("1", "Иван", "3 «Б»", "ivan.login"), hasPassword = true),
    PupilRow(Pupil("2", "Анна", "6 «А»"), hasPassword = false),
)

@Preview(name = "Ученики, светлая", showBackground = true, widthDp = 360, heightDp = 700)
@Composable
private fun PupilsLight() = DomashkaTheme(darkTheme = false) {
    PupilsContent(PupilsUiState(rows = SampleRows, selectedId = "1"), PupilsCallbacks())
}

@Preview(name = "Ученики, тёмная", showBackground = true, widthDp = 360, heightDp = 700)
@Composable
private fun PupilsDark() = DomashkaTheme(darkTheme = true) {
    PupilsContent(PupilsUiState(rows = SampleRows, selectedId = "2"), PupilsCallbacks())
}

@Preview(name = "Ученик, форма", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun PupilFormPreview() = DomashkaTheme(darkTheme = false) {
    PupilsContent(
        PupilsUiState(
            rows = SampleRows, selectedId = "1",
            form = PupilForm("1", "Иван", "3 «Б»", "ivan.login", hasSavedPassword = true, error = UiText.Res(R.string.pupils_need_name)),
        ),
        PupilsCallbacks(),
    )
}
