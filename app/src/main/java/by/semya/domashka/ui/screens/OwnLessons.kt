package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import by.semya.domashka.core.book.TextbookMatch
import by.semya.domashka.core.diary.DayLesson
import by.semya.domashka.core.diary.DayLessons
import by.semya.domashka.core.diary.ExtraLesson
import by.semya.domashka.core.diary.FileLessonPlanStore
import by.semya.domashka.core.diary.LessonPlan
import by.semya.domashka.core.diary.TimeFix
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.viewmodel.CorePinChecker
import by.semya.domashka.ui.viewmodel.PinVault
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Свои уроки (задача 2026-10-29-domashka-novyj-vid): одно и то же в дневнике и расписании — оба берут
 * [FileLessonPlanStore] выбранного ученика. Дописать урок (разовый или каждую неделю) и поправить время урока
 * может ученик с 3 класса; в 1–2 классе — только родитель, после ПИН ([DayLessons.childMayEdit]).
 * Кнопки «урок отменён» нет: отмену показывает обновление из e-schools.
 */
object ParentUnlock {
    private const val VALID_MS = 10 * 60_000L
    @Volatile private var until = 0L
    fun active(): Boolean = System.currentTimeMillis() < until
    fun grant() { until = System.currentTimeMillis() + VALID_MS }
}

/** Что сейчас открыто: добавление урока на день или правка строки. */
sealed interface LessonEdit {
    data class Add(val date: String) : LessonEdit
    data class Time(val date: String, val row: DayLesson) : LessonEdit
}

/** Свои уроки выбранного ученика: текущее и хранилище. */
class PlanHandle(val store: FileLessonPlanStore?, val plan: State<LessonPlan?>, val grade: Int?)

@Composable
fun rememberPlan(): PlanHandle {
    val container = LocalAppContainer.current
    val pupil by container.pupilStore.selected.collectAsState()
    val store = remember(pupil.id) { runCatching { container.pupilData.plan(pupil.id) }.getOrNull() }
    val plan = (store?.plan ?: remember { kotlinx.coroutines.flow.MutableStateFlow<LessonPlan?>(LessonPlan()) }).collectAsState()
    LaunchedEffect(store) { runCatching { store?.load() } }
    return PlanHandle(store, plan, TextbookMatch.pupilGrade(pupil.className))
}

/**
 * Окна своих уроков: если ребёнку правка не положена — сначала ПИН родителя. [edit] — что открыто; [onClose] —
 * закрыть.
 */
@Composable
fun OwnLessonDialogs(handle: PlanHandle, edit: LessonEdit?, onClose: () -> Unit) {
    if (edit == null) return
    val container = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    var unlocked by remember(edit) { mutableStateOf(DayLessons.childMayEdit(handle.grade) || ParentUnlock.active()) }
    if (!unlocked) {
        PinDialog(
            onDismiss = onClose,
            check = { pin ->
                val stored = container.settingsStore.settings.value.pinHash
                // ПИН ещё не задан — родитель правит без него
                stored == null || PinVault(CorePinChecker).verify(pin, stored)
            },
            onOk = { ParentUnlock.grant(); unlocked = true },
        )
        return
    }
    val save: ((LessonPlan) -> LessonPlan) -> Unit = { f ->
        scope.launch { runCatching { handle.store?.update { f(it) } }; onClose() }
    }
    when (edit) {
        is LessonEdit.Add -> AddLessonDialog(edit.date, onClose) { x -> save { it.withExtra(x) } }
        is LessonEdit.Time -> TimeDialog(
            edit.row,
            onDismiss = onClose,
            onSave = { start, end ->
                val x = edit.row.extra
                if (x != null) save { it.withExtra(x.copy(start = start, end = end)) }
                else save { it.withFix(TimeFix(edit.date, edit.row.number, edit.row.subjectName, start, end)) }
            },
            onReset = if (edit.row.timeFixed) ({ save { it.withoutFix(edit.date, edit.row.number, edit.row.subjectName) } }) else null,
            onDelete = edit.row.extra?.let { x -> { save { it.withoutExtra(x.id) } } },
        )
    }
}

@Composable
internal fun PinDialog(
    onDismiss: () -> Unit,
    check: (String) -> Boolean,
    onOk: () -> Unit,
    note: String = "До 3 класса уроки дописывает и время меняет родитель.",
) {
    var pin by rememberSaveable { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("ПИН родителя") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(note)
                val eye7 = rememberSecret()
                OutlinedTextField(
                    pin, { pin = it.filter(Char::isDigit).take(8); wrong = false },
                    singleLine = true, isError = wrong,
                    visualTransformation = eye7.transformation, trailingIcon = eye7.icon,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    label = { Text("ПИН") },
                    supportingText = { if (wrong) Text("Неверный ПИН") },
                )
            }
        },
        confirmButton = { TextButton({ if (check(pin)) onOk() else wrong = true }) { Text("Дальше") } },
        dismissButton = { TextButton(onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun AddLessonDialog(date: String, onDismiss: () -> Unit, onSave: (ExtraLesson) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var start by rememberSaveable { mutableStateOf("") }
    var end by rememberSaveable { mutableStateOf("") }
    var weekly by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val wd = DayLessons.weekdayOf(date)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Добавить урок") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it; error = null }, singleLine = true, label = { Text("Что за урок (факультатив, кружок)") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeField("Начало", start, Modifier.weight(1f)) { start = it; error = null }
                    TimeField("Конец", end, Modifier.weight(1f)) { end = it; error = null }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!weekly, { weekly = false }, { Text("Один раз") }, Modifier.heightIn(min = 48.dp))
                    FilterChip(weekly, { weekly = true }, { Text(DayLessons.every(wd).replaceFirstChar { it.uppercase() }) }, Modifier.heightIn(min = 48.dp))
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton({
                val n = name.trim()
                val e = if (n.isEmpty()) "Впишите, что за урок." else DayLessons.checkTimes(start, end)
                if (e != null) { error = e; return@TextButton }
                onSave(
                    ExtraLesson(
                        id = UUID.randomUUID().toString(), subjectName = n,
                        start = DayLessons.time(start).toString(), end = DayLessons.time(end).toString(),
                        date = date.takeIf { !weekly }, weekday = wd.takeIf { weekly }, from = date.takeIf { weekly },
                    ),
                )
            }) { Text("Добавить") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun TimeDialog(row: DayLesson, onDismiss: () -> Unit, onSave: (String, String) -> Unit, onReset: (() -> Unit)?, onDelete: (() -> Unit)?) {
    var start by rememberSaveable { mutableStateOf(row.start.orEmpty()) }
    var end by rememberSaveable { mutableStateOf(row.end.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(row.subjectName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (row.isExtra) "Свой урок" + (row.extra?.weekday?.let { " — " + DayLessons.every(it) } ?: " — один раз") else "Время урока на этот день")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TimeField("Начало", start, Modifier.weight(1f)) { start = it; error = null }
                    TimeField("Конец", end, Modifier.weight(1f)) { end = it; error = null }
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                onReset?.let { TextButton(it) { Text("Вернуть время из e-schools") } }
                onDelete?.let {
                    if (!confirmDelete) TextButton({ confirmDelete = true }) { Text("Убрать этот урок", color = MaterialTheme.colorScheme.error) }
                    else TextButton(it) { Text("Точно убрать" + if (row.extra?.weekday != null) " из всех недель" else "", color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            TextButton({
                val e = DayLessons.checkTimes(start, end)
                if (e != null) error = e else onSave(DayLessons.time(start).toString(), DayLessons.time(end).toString())
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun TimeField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { v -> onChange(by.semya.domashka.core.diary.TimeInput.typing(v)) },
        modifier = modifier, singleLine = true, label = { Text(label) }, placeholder = { Text("1430") },
        supportingText = { Text("цифры, двоеточие само") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
}

/** Подпись времени строки: «14:30–15:15», правленое — со звёздочкой. */
fun DayLesson.timeLabel(): String? = start?.let { s -> s + (end?.let { "–$it" } ?: "") + if (timeFixed) "*" else "" }
