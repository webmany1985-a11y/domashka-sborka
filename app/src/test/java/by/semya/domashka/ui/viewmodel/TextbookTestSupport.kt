package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.Language
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookPage
import by.semya.domashka.core.catalog.TextbookQuery
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

fun textbookEntry(id: String, title: String = "Литературное чтение $id") =
    TextbookEntry(id, title, "Воропаева В. С.", 2022, 2, "Русский", Language.RU)

/** Подделка портала: запросы запоминаются, ответ и сбой задаются в тесте. */
class FakeTextbookSource : TextbookSource {
    val queries = mutableListOf<TextbookQuery>()
    val downloads = mutableListOf<TextbookEntry>()
    var pages: (TextbookQuery) -> TextbookPage = { q -> TextbookPage(listOf(textbookEntry("977")), q.page, 2) }
    var failSearch: Exception? = null
    var failDownload: Exception? = null

    /** Сколько раз и с какими числами сообщить ход перед ответом; пусто — «уже скачан». */
    var progress: List<Pair<Long, Long?>> = listOf(1_000_000L to 8_000_000L, 3_250_000L to 8_000_000L)
    var result: (TextbookEntry) -> BookInfo = { sampleInfo("book-${it.id}", it.title, Language.RU) }

    override suspend fun search(q: TextbookQuery): TextbookPage {
        queries += q
        failSearch?.let { throw it }
        return pages(q)
    }

    override suspend fun download(entry: TextbookEntry, onProgress: (Long, Long?) -> Unit): BookInfo {
        downloads += entry
        progress.forEach { (b, t) -> onProgress(b, t) }
        failDownload?.let { throw it }
        return result(entry)
    }
}

/**
 * Подделка фоновых загрузок: состояние задаётся в тесте ([set]) и живёт вне ViewModel,
 * как настоящее (один экземпляр на несколько ViewModel).
 */
class FakeDownloads : TextbookDownloads {
    private val _states = MutableStateFlow<Map<String, TextbookDownloadState>>(emptyMap())
    private val _titles = MutableStateFlow<Map<String, String>>(emptyMap())
    override val states: StateFlow<Map<String, TextbookDownloadState>> = _states
    override val titles: StateFlow<Map<String, String>> = _titles

    val started = mutableListOf<TextbookEntry>()
    val cancelled = mutableListOf<String>()
    var refreshCalls = 0
    var failStart: Exception? = null

    override suspend fun start(entry: TextbookEntry) {
        started += entry
        failStart?.let { throw it }
        _titles.value = _titles.value + (entry.id to entry.title)
        _states.value = _states.value + (entry.id to TextbookDownloadState.Queued)
    }

    override suspend fun cancel(entryId: String) {
        cancelled += entryId
        _states.value = _states.value - entryId
    }

    override suspend fun refresh() {
        refreshCalls++
    }

    /** Системный загрузчик сообщил новое состояние. */
    fun set(id: String, state: TextbookDownloadState) {
        _states.value = _states.value + (id to state)
    }
}

/** Учебник: глава «Школа» — страницы 12 (с вопросами), 13, 13 (второй кусок), 14; глава «Лето» — страница 15 и скан без номера. */
fun textbook(id: String = "t1") = Book(
    sampleInfo(id, "Литературное чтение", Language.RU),
    listOf(
        BookChapter(
            "Школа",
            listOf(
                BookFragment("Жил-был ко́т.", pageLabel = "12", glossary = listOf("Вся худоба́ — все болезни."), questions = listOf("1. Прочитайте стихотворение.", "2. Кто жил в доме?")),
                BookFragment("Он любил молоко.", pageLabel = "13", glossary = listOf("Вся худоба́ — все болезни.", "Печь — русская печь.")),
                BookFragment("И спал на печи.", pageLabel = "13", questions = listOf("3. Где спал кот?")),
                BookFragment("Пришла зима.", pageLabel = "14"),
            ),
        ),
        BookChapter(
            "Лето",
            listOf(
                BookFragment("Тепло.", pageLabel = "15", questions = listOf("1. Прочитайте стихотворение.")),
                BookFragment("", pdfPage = 20),
            ),
        ),
    ),
)
