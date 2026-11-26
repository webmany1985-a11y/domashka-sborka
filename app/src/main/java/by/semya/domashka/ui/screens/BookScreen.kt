package by.semya.domashka.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.BookUiState
import by.semya.domashka.ui.viewmodel.BookViewModel
import by.semya.domashka.ui.viewmodel.ReadTarget
import by.semya.domashka.ui.viewmodel.UiError

/** Книга: оглавление → глава → отрывки → «Читать этот отрывок». */
@Composable
fun BookScreen(
    bookId: String,
    onBack: () -> Unit,
    onRead: (id: String, target: ReadTarget) -> Unit,
    onView: (id: String) -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: BookViewModel = viewModel(key = "book-$bookId") { BookViewModel(bookId, container.bookShelf, container.journal) }
    val state by vm.state.collectAsStateWithLifecycle()
    // Вернулись с чтения — место в книге сдвинулось
    LifecycleResumeEffect(Unit) {
        vm.refresh()
        onPauseOrDispose { }
    }
    // «Назад» из главы — к оглавлению, а не с экрана
    BackHandler(enabled = state.chapter != null, onBack = vm::backToContents)
    BookContent(
        state = state,
        onChapter = vm::openChapter,
        onRead = { chapter, fragment -> onRead(bookId, ReadTarget(chapter, fragment)) },
        onRetry = vm::load,
        onView = { onView(bookId) },
        pages = PageActions(
            onFrom = vm::onPageFrom,
            onTo = vm::onPageTo,
            onRead = { vm.resolvePages()?.let { onRead(bookId, it) } },
        ),
        onBack = { if (state.chapter != null) vm.backToContents() else onBack() },
    )
}

@Composable
fun BookContent(
    state: BookUiState,
    onChapter: (Int) -> Unit,
    onRead: (chapter: Int, fragment: Int) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    pages: PageActions = PageActions(),
    onView: () -> Unit = {},
) {
    val book = state.book
    ScreenFrame(title = book?.info?.title ?: stringResource(R.string.book_title_fallback), onBack = onBack) {
        when {
            state.loading -> LoadingLine(stringResource(R.string.book_loading))
            state.error != null -> ErrorCard(UiError(state.error), onRetry)
            book == null -> Unit
            state.chapter == null -> Contents(book, state, onChapter, onRead, pages, onView)
            else -> ChapterFragments(book, state.chapter, onRead)
        }
    }
}

@Composable
private fun Contents(book: Book, state: BookUiState, onChapter: (Int) -> Unit, onRead: (Int, Int) -> Unit, pages: PageActions, onView: () -> Unit) {
    val info = book.info
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // PDF можно посмотреть страницами, как бумажный учебник
        if (info.format == BookFormat.PDF) {
            BigButton(stringResource(R.string.book_view_textbook), onView, icon = R.drawable.ic_book)
        }
        if (book.chapters.none { it.fragments.isNotEmpty() }) {
            Text(stringResource(R.string.book_no_chapters), style = MaterialTheme.typography.titleLarge)
            return
        }
        // Большой PDF без текстового слоя: читается по фото страниц — без интернета не получится
        if (state.pagesAsImages) {
            Text(
                stringResource(R.string.book_pages_as_images),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        if (info.lastChapter != 0 || info.lastFragment != 0) {
            BigButton(
                stringResource(R.string.book_continue, info.lastChapter + 1, info.lastFragment + 1),
                { onRead(info.lastChapter, info.lastFragment) },
            )
        }
        // Задание в школе дают страницами («стр. 12–13») — переход по номеру выше оглавления
        if (state.hasPages) PageJump(state, pages)
        Text(stringResource(R.string.book_contents), style = MaterialTheme.typography.titleLarge)
        book.chapters.forEachIndexed { index, chapter ->
            Card(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { onChapter(index) },
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(chapterTitle(index, chapter), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        stringResource(R.string.book_chapter_fragments, chapter.fragments.size),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (index == info.lastChapter && (info.lastChapter != 0 || info.lastFragment != 0)) {
                        Text(
                            stringResource(R.string.book_chapter_here),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

/** Действия быстрого перехода по печатным страницам. */
data class PageActions(
    val onFrom: (String) -> Unit = {},
    val onTo: (String) -> Unit = {},
    val onRead: () -> Unit = {},
)

/** «Открыть страницу №…»: одна страница или «с 12 по 13»; клавиатура цифровая. */
@Composable
private fun PageJump(state: BookUiState, pages: PageActions) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.book_page_open_title), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = state.pageFrom,
                onValueChange = pages.onFrom,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.book_page_from)) },
                isError = state.pageError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
            )
            OutlinedTextField(
                value = state.pageTo,
                onValueChange = pages.onTo,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.book_page_to)) },
                isError = state.pageError != null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { pages.onRead() }),
            )
            state.pageError?.let {
                Text(it.asString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            BigButton(stringResource(R.string.book_page_read), pages.onRead, icon = R.drawable.ic_book)
        }
    }
}

@Composable
private fun chapterTitle(index: Int, chapter: BookChapter): String =
    stringResource(R.string.book_open_chapter, index + 1, chapter.title.ifBlank { "" }).trimEnd('.', ' ')

@Composable
private fun ChapterFragments(book: Book, chapterIndex: Int, onRead: (Int, Int) -> Unit) {
    val chapter = book.chapters.getOrNull(chapterIndex) ?: return
    val info = book.info
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(chapterTitle(chapterIndex, chapter), style = MaterialTheme.typography.titleLarge)
        if (chapter.fragments.isEmpty()) {
            Text(stringResource(R.string.book_chapter_empty), style = MaterialTheme.typography.bodyLarge)
        }
        chapter.fragments.forEachIndexed { index, fragment ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        fragment.pageLabel?.let { stringResource(R.string.book_page_number, it) }
                            ?: stringResource(R.string.book_fragment_number, index + 1),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        if (fragment.text.isBlank() && fragment.pdfPage != null) {
                            stringResource(R.string.book_fragment_scan, fragment.pdfPage!! + 1)
                        } else {
                            BookViewModel.preview(fragment.text)
                        },
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    if (chapterIndex == info.lastChapter && index == info.lastFragment && (chapterIndex != 0 || index != 0)) {
                        Text(stringResource(R.string.book_chapter_here), style = MaterialTheme.typography.bodyMedium)
                    }
                    Button(
                        onClick = { onRead(chapterIndex, index) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.book_read_fragment)) }
                }
            }
        }
    }
}

private val SampleBook = Book(
    BookInfo("1", "Сказки", "А. Пушкин", BookFormat.EPUB, Language.RU, 1, 2, lastChapter = 1, lastFragment = 1),
    listOf(
        BookChapter("Сказка о рыбаке и рыбке", listOf(BookFragment("Жил старик со своею старухой у самого синего моря. Они жили в ветхой землянке ровно тридцать лет и три года."))),
        BookChapter(
            "Сказка о царе Салтане",
            listOf(
                BookFragment("Три девицы под окном пряли поздно вечерком. Кабы я была царица, — говорит одна девица."),
                BookFragment("", pdfPage = 4),
            ),
        ),
    ),
)

@Preview(name = "Книга: оглавление, светлая", showBackground = true, heightDp = 700)
@Composable
private fun BookContentsLight() = DomashkaTheme(darkTheme = false) {
    BookContent(BookUiState(loading = false, book = SampleBook), {}, { _, _ -> }, {}, {})
}

@Preview(name = "Книга: глава, тёмная", showBackground = true, heightDp = 700)
@Composable
private fun BookChapterDark() = DomashkaTheme(darkTheme = true) {
    BookContent(BookUiState(loading = false, book = SampleBook, chapter = 1), {}, { _, _ -> }, {}, {})
}

private val SampleTextbook = Book(
    BookInfo("2", "Литературное чтение. 2 класс. Часть 1", "Воропаева В. С.", BookFormat.PDF, Language.RU, 1, 1),
    listOf(
        BookChapter(
            "Школа",
            listOf(
                BookFragment("Жил старик со своею старухой.", pageLabel = "12", questions = listOf("Прочитайте стихотворение.")),
                BookFragment("Они жили в ветхой землянке.", pageLabel = "13"),
            ),
        ),
    ),
)

@Preview(name = "Учебник: оглавление, светлая", showBackground = true, heightDp = 800)
@Composable
private fun TextbookContentsLight() = DomashkaTheme(darkTheme = false) {
    BookContent(BookUiState(loading = false, book = SampleTextbook, pageFrom = "12", pageTo = "13"), {}, { _, _ -> }, {}, {})
}

@Preview(name = "Учебник: страница не найдена, тёмная", showBackground = true, heightDp = 800)
@Composable
private fun TextbookPageMissingDark() = DomashkaTheme(darkTheme = true) {
    BookContent(
        BookUiState(loading = false, book = SampleTextbook, pageFrom = "99", pageError = UiText.Res(R.string.book_page_missing, listOf(99))),
        {}, { _, _ -> }, {}, {},
    )
}

@Preview(name = "Книга страницами-картинками, тёмная", showBackground = true, heightDp = 700)
@Composable
private fun ImagePagesBookDark() = DomashkaTheme(darkTheme = true) {
    val book = Book(
        BookInfo("3", "Биология. 7 класс", null, BookFormat.PDF, Language.RU, 1, 1),
        listOf(BookChapter("Страницы 1–2", listOf(BookFragment("", pdfPage = 0), BookFragment("", pdfPage = 1)))),
    )
    BookContent(BookUiState(loading = false, book = book), {}, { _, _ -> }, {}, {})
}
