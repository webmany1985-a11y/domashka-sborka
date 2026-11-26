package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.catalog.TeachingLanguage
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.TextbookDownloadState
import by.semya.domashka.ui.viewmodel.TextbookSearchUiState
import by.semya.domashka.ui.viewmodel.TextbookSearchViewModel
import by.semya.domashka.ui.viewmodel.UiError

data class TextbookSearchActions(
    val onGrade: (Int) -> Unit = {},
    val onLanguage: (TeachingLanguage) -> Unit = {},
    val onText: (String) -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onPrevious: () -> Unit = {},
    val onNext: () -> Unit = {},
    val onDownload: (TextbookEntry) -> Unit = {},
    val onCancel: (TextbookEntry) -> Unit = {},
    val onConfirmCancel: () -> Unit = {},
    val onDismissCancel: () -> Unit = {},
    val onDismissFailed: (TextbookEntry) -> Unit = {},
    val onOpenBook: (String) -> Unit = {},
)

/** «Найти учебник»: класс, язык обучения, название → список → «Скачать» (в фоне) → «Открыть». */
@Composable
fun TextbookSearchScreen(onBack: () -> Unit, onOpenBook: (String) -> Unit) {
    val container = LocalAppContainer.current
    val vm: TextbookSearchViewModel = viewModel { TextbookSearchViewModel(container.textbookSource, container.textbookDownloads, container.journal) }
    val state by vm.state.collectAsStateWithLifecycle()
    // Открыли экран или вернулись на него — сверить загрузки с системным загрузчиком
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    TextbookSearchContent(
        state = state,
        actions = TextbookSearchActions(
            onGrade = vm::onGrade,
            onLanguage = vm::onLanguage,
            onText = vm::onText,
            onSubmit = vm::submit,
            onRetry = vm::search,
            onPrevious = vm::previousPage,
            onNext = vm::nextPage,
            onDownload = vm::download,
            onCancel = vm::askCancel,
            onConfirmCancel = vm::confirmCancel,
            onDismissCancel = vm::dismissCancel,
            onDismissFailed = vm::dismissFailed,
            onOpenBook = onOpenBook,
        ),
        onBack = onBack,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextbookSearchContent(state: TextbookSearchUiState, actions: TextbookSearchActions, onBack: () -> Unit) {
    ScreenFrame(title = stringResource(R.string.textbook_title), onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Поиск виден сразу, а не под лупой
            OutlinedTextField(
                value = state.text,
                onValueChange = actions.onText,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.textbook_search_label)) },
                placeholder = { Text(stringResource(R.string.textbook_search_hint)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { actions.onSubmit() }),
            )
            BigButton(stringResource(R.string.textbook_search_button), actions.onSubmit, enabled = !state.loading)

            Text(stringResource(R.string.textbook_grade), style = MaterialTheme.typography.titleMedium)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(TextbookSearchUiState.GRADES.toList()) { grade ->
                    val description = stringResource(R.string.textbook_grade_description, grade)
                    FilterChip(
                        selected = state.grade == grade,
                        onClick = { actions.onGrade(grade) },
                        label = { Text(grade.toString(), fontSize = 18.sp) },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = description },
                    )
                }
            }

            Text(stringResource(R.string.textbook_language), style = MaterialTheme.typography.titleMedium)
            val languages = TeachingLanguage.entries
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                languages.forEachIndexed { index, language ->
                    SegmentedButton(
                        selected = state.language == language,
                        onClick = { actions.onLanguage(language) },
                        shape = SegmentedButtonDefaults.itemShape(index, languages.size),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(languageLabel(language), fontSize = 16.sp) }
                }
            }

            when {
                state.loading -> LoadingLine(stringResource(R.string.textbook_loading))
                state.error != null -> ErrorCard(UiError(state.error), actions.onRetry)
                state.items.isEmpty() -> Text(
                    stringResource(R.string.textbook_empty),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 12.dp),
                )
                else -> {
                    state.downloadError?.let { ErrorText(it) }
                    state.items.forEach { entry -> TextbookRow(entry, state.downloads[entry.id], actions) }
                    if (state.lastPage > 0) Pager(state, actions)
                }
            }

            Text(
                stringResource(R.string.textbook_source),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
    state.confirmCancel?.let { entry ->
        CancelDownloadDialog(entry.title, onConfirm = actions.onConfirmCancel, onDismiss = actions.onDismissCancel)
    }
}

@Composable
private fun languageLabel(language: TeachingLanguage): String = stringResource(
    when (language) {
        TeachingLanguage.RU -> R.string.textbook_lang_ru
        TeachingLanguage.BE -> R.string.textbook_lang_be
        TeachingLanguage.ALL -> R.string.textbook_lang_all
    },
)

@Composable
private fun entryMeta(entry: TextbookEntry): String =
    if (entry.year != null) stringResource(R.string.textbook_year_language, entry.year.toString(), entry.teachingLanguage)
    else stringResource(R.string.textbook_language_only, entry.teachingLanguage)

@Composable
private fun TextbookRow(entry: TextbookEntry, download: TextbookDownloadState?, actions: TextbookSearchActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(entry.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (entry.authors.isNotBlank()) Text(entry.authors, style = MaterialTheme.typography.bodyMedium)
                Text(entryMeta(entry), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (download != null) DownloadProgress(download)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                when {
                    download == null -> RowButton(stringResource(R.string.textbook_download)) { actions.onDownload(entry) }
                    download is TextbookDownloadState.Done -> RowButton(stringResource(R.string.textbook_open)) { actions.onOpenBook(download.bookId) }
                    download is TextbookDownloadState.Failed -> {
                        RowButton(stringResource(R.string.textbook_retry_download)) { actions.onDownload(entry) }
                        TextButton(onClick = { actions.onDismissFailed(entry) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.textbook_remove), fontSize = 18.sp)
                        }
                    }
                    else -> TextButton(onClick = { actions.onCancel(entry) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.textbook_cancel), fontSize = 18.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RowButton(text: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) { Text(text, fontSize = 18.sp) }
}

@Composable
private fun Pager(state: TextbookSearchUiState, actions: TextbookSearchActions) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        IconButton(onClick = actions.onPrevious, enabled = state.canGoBack, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(R.string.textbook_prev_page))
        }
        Text(
            stringResource(R.string.textbook_list_page, state.page + 1, state.lastPage + 1),
            style = MaterialTheme.typography.bodyLarge,
        )
        IconButton(onClick = actions.onNext, enabled = state.canGoForward, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(R.string.textbook_next_page))
        }
    }
}

@Composable
private fun ErrorText(message: UiText) {
    Text(message.asString(), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
}

private val SampleEntries = listOf(
    TextbookEntry("977", "Литературное чтение. 2 класс. Часть 1", "Воропаева В. С., Куцанова Н. В.", 2022, 2, "Русский", Language.RU),
    TextbookEntry("978", "Літаратурнае чытанне. 2 клас. Частка 2 — с очень длинным названием, которое переносится", "Верхаўцова Г. А.", 2026, 2, "Белорусский", Language.BE),
)

@Preview(name = "Найти учебник, светлая", showBackground = true, heightDp = 900)
@Composable
private fun TextbookSearchLight() = DomashkaTheme(darkTheme = false) {
    TextbookSearchContent(TextbookSearchUiState(loading = false, items = SampleEntries, lastPage = 2), TextbookSearchActions(), {})
}

@Preview(name = "Найти учебник, скачивание, тёмная", showBackground = true, heightDp = 900)
@Composable
private fun TextbookSearchDownloadingDark() = DomashkaTheme(darkTheme = true) {
    TextbookSearchContent(
        TextbookSearchUiState(
            loading = false,
            items = SampleEntries,
            downloads = mapOf("977" to TextbookDownloadState.Running(13_000_000, 60_800_000)),
        ),
        TextbookSearchActions(),
        {},
    )
}

@Preview(name = "Найти учебник, пауза, светлая", showBackground = true, heightDp = 900)
@Composable
private fun TextbookSearchPausedLight() = DomashkaTheme(darkTheme = false) {
    TextbookSearchContent(
        TextbookSearchUiState(
            loading = false,
            items = SampleEntries,
            downloads = mapOf(
                "977" to TextbookDownloadState.Paused(13_000_000, 60_800_000, "нет связи"),
                "978" to TextbookDownloadState.Failed("Портал не отвечает. Попробуйте позже."),
            ),
        ),
        TextbookSearchActions(),
        {},
    )
}

@Preview(name = "Найти учебник, ошибка, тёмная", showBackground = true, heightDp = 700)
@Composable
private fun TextbookSearchErrorDark() = DomashkaTheme(darkTheme = true) {
    TextbookSearchContent(
        TextbookSearchUiState(loading = false, error = UiText.Res(R.string.textbook_no_network)),
        TextbookSearchActions(),
        {},
    )
}

@Preview(name = "Найти учебник, готово, светлая", showBackground = true, heightDp = 700)
@Composable
private fun TextbookSearchDoneLight() = DomashkaTheme(darkTheme = false) {
    TextbookSearchContent(
        TextbookSearchUiState(
            loading = false,
            items = SampleEntries,
            downloads = mapOf("977" to TextbookDownloadState.Done("b"), "978" to TextbookDownloadState.Importing),
        ),
        TextbookSearchActions(),
        {},
    )
}
