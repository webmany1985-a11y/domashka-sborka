package by.semya.domashka.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.JournalFilter
import by.semya.domashka.ui.viewmodel.JournalUiState
import by.semya.domashka.ui.viewmodel.JournalViewModel
import by.semya.domashka.ui.viewmodel.UiError
import java.io.File
import java.util.Locale

data class JournalActions(
    val onFilter: (JournalFilter) -> Unit = {},
    val onOpen: (String) -> Unit = {},
    val onShare: () -> Unit = {},
    val onUpload: () -> Unit = {},
    val onAskClear: () -> Unit = {},
    val onConfirmClear: () -> Unit = {},
    val onCancelClear: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

/** Журнал: запросы к модели, разговоры, сбои. Подробности по нажатию. */
@Composable
fun JournalScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: JournalViewModel = viewModel { JournalViewModel(container.journal, container.journalUpload) }
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val chooserTitle = stringResource(R.string.journal_share_title)

    // Файл готов — открываем системный выбор «Поделиться»
    LaunchedEffect(state.shareFile) {
        val file = state.shareFile ?: return@LaunchedEffect
        val opened = shareFile(context, file, chooserTitle)
        if (opened) vm.onShared() else vm.onShareUnavailable()
    }
    // «Назад» из подробностей — к списку, а не с экрана
    BackHandler(enabled = state.selected != null, onBack = vm::close)
    JournalContent(
        state = state,
        actions = JournalActions(
            onFilter = vm::onFilter,
            onOpen = vm::open,
            onShare = vm::share,
            onUpload = vm::upload,
            onAskClear = vm::askClear,
            onConfirmClear = vm::confirmClear,
            onCancelClear = vm::cancelClear,
            onRetry = vm::load,
        ),
        onBack = { if (state.selected != null) vm.close() else onBack() },
    )
}

private fun shareFile(context: Context, file: File, title: String): Boolean = try {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, title))
    true
} catch (e: ActivityNotFoundException) {
    false
} catch (e: IllegalArgumentException) {
    // Файл вне каталогов FileProvider
    false
}

@Composable
fun JournalContent(state: JournalUiState, actions: JournalActions, onBack: () -> Unit) {
    val selected = state.selected
    ScreenFrame(
        title = stringResource(R.string.journal_title),
        onBack = onBack,
        scrollable = selected != null,
        actions = { JournalMenu(actions) },
    ) {
        when {
            selected != null -> EntryDetails(selected)
            state.loading -> LoadingLine(stringResource(R.string.journal_loading))
            state.loadError != null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ErrorCard(UiError(state.loadError), actions.onRetry)
            }
            else -> EntryList(state, actions)
        }
    }
    if (state.confirmClear) {
        AlertDialog(
            onDismissRequest = actions.onCancelClear,
            title = { Text(stringResource(R.string.journal_clear_title)) },
            text = { Text(stringResource(R.string.journal_clear_text)) },
            confirmButton = {
                TextButton(onClick = actions.onConfirmClear, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.journal_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = actions.onCancelClear, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

/** Главное действие — «Поделиться» значком; выгрузка и очистка — редкие, в меню. */
@Composable
private fun JournalMenu(actions: JournalActions) {
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = actions.onShare) {
        Icon(Icons.Default.Share, contentDescription = stringResource(R.string.journal_share))
    }
    IconButton(onClick = { open = true }) {
        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.journal_more))
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.journal_upload)) },
            onClick = {
                open = false
                actions.onUpload()
            },
            modifier = Modifier.heightIn(min = 48.dp),
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.journal_clear)) },
            onClick = {
                open = false
                actions.onAskClear()
            },
            modifier = Modifier.heightIn(min = 48.dp),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryList(state: JournalUiState, actions: JournalActions) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JournalFilter.entries.forEach { filter ->
                FilterChip(
                    selected = state.filter == filter,
                    onClick = { actions.onFilter(filter) },
                    label = { Text(stringResource(filterTitle(filter)), fontSize = 16.sp) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        if (state.uploading) LoadingLine(stringResource(R.string.journal_uploading))
        state.message?.let {
            Text(
                it.asString(),
                style = MaterialTheme.typography.titleMedium,
                color = if (state.messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        }
        val visible = state.visible
        if (visible.isEmpty()) {
            Text(
                stringResource(if (state.entries.isEmpty()) R.string.journal_empty else R.string.journal_empty_filter),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 16.dp),
            )
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visible, key = { it.id }) { entry -> EntryRow(entry) { actions.onOpen(entry.id) } }
            }
        }
    }
}

private fun filterTitle(filter: JournalFilter): Int = when (filter) {
    JournalFilter.ALL -> R.string.journal_filter_all
    JournalFilter.MODEL -> R.string.journal_filter_model
    JournalFilter.CHAT -> R.string.journal_filter_chat
    JournalFilter.ERRORS -> R.string.journal_filter_errors
}

private fun kindIcon(kind: JournalKind): ImageVector = when (kind) {
    JournalKind.MODEL_REQUEST -> Icons.AutoMirrored.Filled.Send
    JournalKind.CHAT_TURN -> Icons.Default.Person
    JournalKind.LESSON_EVENT -> Icons.Default.Info
    JournalKind.ERROR -> Icons.Default.Warning
}

private fun kindTitle(kind: JournalKind): Int = when (kind) {
    JournalKind.MODEL_REQUEST -> R.string.journal_kind_model
    JournalKind.CHAT_TURN -> R.string.journal_kind_chat
    JournalKind.LESSON_EVENT -> R.string.journal_kind_lesson
    JournalKind.ERROR -> R.string.journal_kind_error
}

private fun timeText(context: Context, millis: Long): String =
    DateUtils.formatDateTime(
        context,
        millis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )

private fun seconds(ms: Long): String = "%.1f".format(Locale("ru"), ms / 1000.0)

private fun isFailure(entry: JournalEntry) = entry.kind == JournalKind.ERROR || entry.error != null

@Composable
private fun EntryRow(entry: JournalEntry, onClick: () -> Unit) {
    val context = LocalContext.current
    Card(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Icon(
                kindIcon(entry.kind),
                contentDescription = stringResource(kindTitle(entry.kind)),
                modifier = Modifier.size(24.dp),
                tint = if (isFailure(entry)) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(timeText(context, entry.at), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(entry.operation, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                val meta = listOfNotNull(
                    entry.model,
                    entry.durationMs?.let { stringResource(R.string.seconds_value, seconds(it)) },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.bodyMedium)
                if (isFailure(entry)) {
                    Text(
                        stringResource(R.string.journal_error_badge),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold,
                    )
                }
                val snippet = entry.error?.takeIf { it.isNotBlank() }
                    ?: entry.request.ifBlank { entry.response.orEmpty() }
                if (snippet.isNotBlank()) {
                    Text(snippet, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun EntryDetails(entry: JournalEntry) {
    val context = LocalContext.current
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(entry.operation, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(timeText(context, entry.at), style = MaterialTheme.typography.bodyLarge)
            entry.model?.let { Text(stringResource(R.string.journal_model_label, it), style = MaterialTheme.typography.bodyLarge) }
            entry.durationMs?.let {
                Text(stringResource(R.string.journal_duration_label, seconds(it)), style = MaterialTheme.typography.bodyLarge)
            }
            if (entry.inputTokens != null || entry.outputTokens != null) {
                Text(
                    stringResource(R.string.journal_tokens, entry.inputTokens?.toString() ?: "—", entry.outputTokens?.toString() ?: "—"),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            entry.error?.takeIf { it.isNotBlank() }?.let {
                Labeled(R.string.journal_error_label, it, MaterialTheme.colorScheme.error)
            }
            Labeled(R.string.journal_request, entry.request.ifBlank { stringResource(R.string.journal_empty_text) })
            entry.response?.let { Labeled(R.string.journal_response, it.ifBlank { stringResource(R.string.journal_empty_text) }) }
        }
    }
}

@Composable
private fun Labeled(label: Int, text: String, color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = color)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

private val SampleEntries = listOf(
    JournalEntry("1", 1_760_000_300_000, JournalKind.MODEL_REQUEST, "Распознать страницу", model = "google/gemini-2.0-flash", durationMs = 3400, request = "[фото 212 КБ]", response = "Жили-были дед да баба."),
    JournalEntry("2", 1_760_000_200_000, JournalKind.CHAT_TURN, "Беседа: вопрос ребёнка", request = "Почему тает снег?"),
    JournalEntry("3", 1_760_000_100_000, JournalKind.MODEL_REQUEST, "Беседа", model = "openrouter/free", durationMs = 12_000, request = "Почему тает снег?", error = "Служба не ответила: превышено время ожидания"),
    JournalEntry("4", 1_760_000_000_000, JournalKind.ERROR, "Сбой распознавания речи", error = "Нет доступа к микрофону"),
)

@Preview(name = "Журнал, светлая", showBackground = true, heightDp = 800)
@Composable
private fun JournalLight() = DomashkaTheme(darkTheme = false) {
    JournalContent(JournalUiState(loading = false, entries = SampleEntries), JournalActions(), {})
}

@Preview(name = "Журнал, пусто, тёмная", showBackground = true, heightDp = 500)
@Composable
private fun JournalEmptyDark() = DomashkaTheme(darkTheme = true) {
    JournalContent(JournalUiState(loading = false), JournalActions(), {})
}

@Preview(name = "Журнал: запись, тёмная", showBackground = true, heightDp = 700)
@Composable
private fun JournalDetailsDark() = DomashkaTheme(darkTheme = true) {
    JournalContent(JournalUiState(loading = false, entries = SampleEntries, selectedId = "3"), JournalActions(), {})
}

@Preview(name = "Журнал: итог выгрузки, светлая", showBackground = true, heightDp = 700)
@Composable
private fun JournalMessageLight() = DomashkaTheme(darkTheme = false) {
    JournalContent(
        JournalUiState(loading = false, entries = SampleEntries, filter = JournalFilter.ERRORS, message = UiText.Raw("Выгружено записей: 4")),
        JournalActions(),
        {},
    )
}
