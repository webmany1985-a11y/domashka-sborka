package by.semya.domashka.ui.screens

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.book.TextbookMatch
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.DownloadItem
import by.semya.domashka.ui.viewmodel.LibraryUiState
import by.semya.domashka.ui.viewmodel.TextbookDownloadState
import by.semya.domashka.ui.viewmodel.LibraryViewModel

/**
 * Типы файлов для выбора книги. FB2 часто приходит без своего типа (как
 * application/octet-stream или zip), поэтому они в списке.
 */
val BookMimeTypes = arrayOf(
    "text/plain",
    "application/epub+zip",
    "application/pdf",
    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    "application/x-fictionbook+xml",
    "application/x-fictionbook",
    // Часть файловых менеджеров опознаёт FB2 как обычный XML
    "text/xml",
    "application/xml",
    "application/zip",
    "application/octet-stream",
)

data class LibraryActions(
    val onUpload: () -> Unit = {},
    val onFindTextbook: () -> Unit = {},
    val onOpen: (String) -> Unit = {},
    val onAskDelete: (String) -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    val onCancelDelete: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onCancelDownload: (String) -> Unit = {},
    val onConfirmCancelDownload: () -> Unit = {},
    val onDismissCancelDownload: () -> Unit = {},
    val onOnlyPupil: (Boolean) -> Unit = {},
    val onAskGrade: (String) -> Unit = {},
    val onSetGrade: (Int?) -> Unit = {},
    val onDismissGrade: () -> Unit = {},
)

/** «Мои книги»: список, «Загрузить книгу», удаление с подтверждением. */
@Composable
fun LibraryScreen(onBack: () -> Unit, onOpenBook: (String) -> Unit, onFindTextbook: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: LibraryViewModel = viewModel { LibraryViewModel(container.bookShelf, container.textbookDownloads, container.journal, pupils = container.pupilStore) }
    val state by vm.state.collectAsStateWithLifecycle()
    // Вернулись с чтения — место в книге сдвинулось
    LifecycleResumeEffect(Unit) {
        vm.load()
        vm.refresh()
        onPauseOrDispose { }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.import(uri.toString())
    }
    LibraryContent(
        state = state,
        actions = LibraryActions(
            onUpload = {
                try {
                    picker.launch(BookMimeTypes)
                } catch (e: ActivityNotFoundException) {
                    vm.onPickerUnavailable()
                }
            },
            onFindTextbook = onFindTextbook,
            onOpen = onOpenBook,
            onAskDelete = vm::askDelete,
            onConfirmDelete = vm::confirmDelete,
            onCancelDelete = vm::cancelDelete,
            onRetry = vm::load,
            onCancelDownload = vm::askCancelDownload,
            onConfirmCancelDownload = vm::confirmCancelDownload,
            onDismissCancelDownload = vm::dismissCancelDownload,
            onOnlyPupil = vm::setOnlyPupil,
            onAskGrade = vm::askGrade,
            onSetGrade = vm::setGrade,
            onDismissGrade = vm::dismissGrade,
        ),
        onBack = onBack,
    )
}

@Composable
fun LibraryContent(state: LibraryUiState, actions: LibraryActions, onBack: () -> Unit) {
    ScreenFrame(title = stringResource(R.string.library_title), onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BigButton(stringResource(R.string.library_upload), actions.onUpload, icon = R.drawable.ic_book, enabled = !state.importing)
            BigButton(stringResource(R.string.library_find_textbook), actions.onFindTextbook, icon = R.drawable.ic_book, outlined = true)
            if (state.importing) LoadingLine(stringResource(R.string.library_importing))
            state.error?.let { ErrorCard(by.semya.domashka.ui.viewmodel.UiError(it), actions.onRetry) }
            if (state.downloading.isNotEmpty()) {
                Text(stringResource(R.string.library_downloading_title), style = MaterialTheme.typography.titleLarge)
                state.downloading.forEach { item -> DownloadRow(item, onCancel = { actions.onCancelDownload(item.entryId) }) }
            }
            when {
                state.loading -> LoadingLine(stringResource(R.string.library_loading))
                state.books.isEmpty() && state.error == null && !state.importing -> Text(
                    stringResource(R.string.library_empty),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 12.dp),
                )
                else -> {
                    if (state.pupilGrade != null && state.pupilName != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(
                                selected = state.onlyPupil,
                                onClick = { actions.onOnlyPupil(true) },
                                label = { Text(stringResource(R.string.library_only_pupil, state.pupilName, state.pupilGrade), fontSize = 16.sp) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                            FilterChip(
                                selected = !state.onlyPupil,
                                onClick = { actions.onOnlyPupil(false) },
                                label = { Text(stringResource(R.string.library_all_books), fontSize = 16.sp) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                    if (state.shownBooks.isEmpty()) Text(
                        stringResource(R.string.library_none_for_pupil),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    state.shownBooks.forEach { book ->
                        BookRow(
                            book,
                            onOpen = { actions.onOpen(book.id) },
                            onDelete = { actions.onAskDelete(book.id) },
                            onGrade = { actions.onAskGrade(book.id) },
                        )
                    }
                }
            }
        }
    }
    state.confirmCancel?.let { item ->
        CancelDownloadDialog(
            item.title ?: stringResource(R.string.textbook_unnamed),
            onConfirm = actions.onConfirmCancelDownload,
            onDismiss = actions.onDismissCancelDownload,
        )
    }
    state.gradeFor?.let { book -> GradeDialog(book, actions.onSetGrade, actions.onDismissGrade) }
    state.confirmDelete?.let { book ->
        AlertDialog(
            onDismissRequest = actions.onCancelDelete,
            title = { Text(stringResource(R.string.library_delete_title)) },
            text = { Text(stringResource(R.string.library_delete_text, book.title)) },
            confirmButton = {
                TextButton(onClick = actions.onConfirmDelete, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.delete))
                }
            },
            dismissButton = {
                TextButton(onClick = actions.onCancelDelete, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

@Composable
private fun DownloadRow(item: DownloadItem, onCancel: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                item.title ?: stringResource(R.string.textbook_unnamed),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            DownloadProgress(item.state)
            TextButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(
                    stringResource(if (item.state is TextbookDownloadState.Failed) R.string.textbook_remove else R.string.textbook_cancel),
                    fontSize = 18.sp,
                )
            }
        }
    }
}

/** Выбор класса учебника: 1–11 или «по названию» (снова угадывать). */
@Composable
private fun GradeDialog(book: BookInfo, onSet: (Int?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.library_grade_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(book.title, style = MaterialTheme.typography.bodyMedium)
                (1..11).chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { g ->
                            FilterChip(
                                selected = book.grade == g,
                                onClick = { onSet(g) },
                                label = { Text(g.toString(), fontSize = 18.sp) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
                TextButton(onClick = { onSet(null) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.library_grade_auto))
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun BookRow(book: BookInfo, onOpen: () -> Unit, onDelete: () -> Unit, onGrade: () -> Unit = {}) {
    Card(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onOpen),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                book.author?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(
                    stringResource(R.string.library_book_meta, book.language.title, book.format.name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val grade = TextbookMatch.gradeOf(book)
                TextButton(onClick = onGrade, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(
                        if (grade != null) stringResource(R.string.library_grade, grade) else stringResource(R.string.library_grade_unknown),
                        fontSize = 16.sp,
                    )
                }
                Text(
                    if (book.lastChapter == 0 && book.lastFragment == 0) stringResource(R.string.library_not_started)
                    else stringResource(R.string.library_stopped_at, book.lastChapter + 1, book.lastFragment + 1),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            IconButton(onClick = onDelete, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.library_delete_book, book.title))
            }
        }
    }
}

private val SampleBooks = listOf(
    BookInfo("1", "Сказки", "А. Пушкин", BookFormat.EPUB, Language.RU, 2, 12, lastChapter = 1, lastFragment = 2),
    BookInfo("2", "Каляровыя казкі з вельмі доўгай назвай, якая не змяшчаецца ў адзін радок", null, BookFormat.FB2, Language.BE, 1, 5),
)

@Preview(name = "Мои книги, светлая", showBackground = true, heightDp = 700)
@Composable
private fun LibraryLight() = DomashkaTheme(darkTheme = false) {
    LibraryContent(LibraryUiState(loading = false, books = SampleBooks), LibraryActions(), {})
}

@Preview(name = "Мои книги, пусто, тёмная", showBackground = true, heightDp = 500)
@Composable
private fun LibraryEmptyDark() = DomashkaTheme(darkTheme = true) {
    LibraryContent(LibraryUiState(loading = false), LibraryActions(), {})
}

@Preview(name = "Мои книги, загрузка и ошибка, тёмная", showBackground = true, heightDp = 600)
@Composable
private fun LibraryImportingDark() = DomashkaTheme(darkTheme = true) {
    LibraryContent(
        LibraryUiState(loading = false, books = SampleBooks, importing = true, error = UiText.Res(R.string.library_import_failed)),
        LibraryActions(),
        {},
    )
}

@Preview(name = "Мои книги, загружаются, светлая", showBackground = true, heightDp = 800)
@Composable
private fun LibraryDownloadingLight() = DomashkaTheme(darkTheme = false) {
    LibraryContent(
        LibraryUiState(
            loading = false,
            books = SampleBooks,
            downloading = listOf(
                DownloadItem("970", "Биология. 7 класс", TextbookDownloadState.Running(13_000_000, 60_800_000)),
                DownloadItem("971", null, TextbookDownloadState.Paused(2_000_000, null, "нет связи")),
            ),
        ),
        LibraryActions(),
        {},
    )
}
