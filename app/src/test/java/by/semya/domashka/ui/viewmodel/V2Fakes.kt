package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.ai.AiConfig
import by.semya.domashka.core.ai.ModelProbe
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.ai.ProbeCheck
import by.semya.domashka.core.ai.ProbeResult
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.speech.SpeechOutput
import by.semya.domashka.speech.VoiceOption
import java.io.File

/** Синтез с голосами: список и причина по языкам задаются в тесте. */
class VoiceSpeechOutput : SpeechOutput {
    val voicesByLanguage = mutableMapOf<Language, List<VoiceOption>>()
    val problems = mutableMapOf<Language, String?>()
    var support: LanguageSupport = LanguageSupport.SUPPORTED
    val spoken = mutableListOf<Pair<String, Language>>()

    override suspend fun support(language: Language) = support
    override suspend fun speak(text: String, language: Language) {
        spoken += text to language
    }

    override fun stop() = Unit
    override fun release() = Unit
    override suspend fun voices(language: Language) = voicesByLanguage[language].orEmpty()
    override fun voiceProblem(language: Language) = problems[language]
}

class FakeProbe : ModelProbe {
    val configs = mutableListOf<AiConfig>()
    var result = ProbeResult(
        keyAccepted = ProbeCheck.OK,
        modelKnown = ProbeCheck.OK,
        textWorks = ProbeCheck.OK,
        imageWorks = ProbeCheck.FAIL,
        toolsWork = ProbeCheck.NOT_CHECKED,
        latencyMs = 1500,
        summary = "Модель отвечает текстом, но не принимает картинки.",
    )
    var failWith: Exception? = null

    override suspend fun probe(config: AiConfig): ProbeResult {
        configs += config
        failWith?.let { throw it }
        return result
    }
}

class FakeShelf(books: List<Book> = emptyList()) : BookShelf {
    val books = books.toMutableList()
    val positions = mutableListOf<Triple<String, Int, Int>>()
    val imported = mutableListOf<String>()
    val pdfRequests = mutableListOf<Pair<String, Int>>()
    val deleted = mutableListOf<String>()
    var importResult: (String) -> BookInfo = { sampleInfo("импорт-${imported.size}") }
    var failImport: Exception? = null
    var failOpen: Exception? = null
    var failList: Exception? = null
    var failDelete: Exception? = null
    var failPdf: Exception? = null
    var pdfImage = PageImage(byteArrayOf(9, 9))
    /** Файл PDF для просмотра; null — книги-файла нет. */
    var pdf: File? = File("original.pdf")

    override suspend fun import(uri: String): BookInfo {
        imported += uri
        failImport?.let { throw it }
        val info = importResult(uri)
        books += Book(info, emptyList())
        return info
    }

    override suspend fun list(): List<BookInfo> {
        failList?.let { throw it }
        return books.map { it.info }
    }

    override suspend fun open(id: String): Book {
        failOpen?.let { throw it }
        return books.first { it.info.id == id }
    }

    var infoCalls = 0

    override suspend fun info(id: String): BookInfo {
        infoCalls++
        return books.first { it.info.id == id }.info
    }

    override suspend fun delete(id: String) {
        failDelete?.let { throw it }
        deleted += id
        books.removeAll { it.info.id == id }
    }

    override suspend fun setPosition(id: String, chapter: Int, fragment: Int) {
        positions += Triple(id, chapter, fragment)
    }

    override suspend fun pdfFile(id: String): File? = pdf

    // просмотр страницами: отдельное место, разбор старого учебника
    val viewPages = mutableListOf<Pair<String, Int>>()
    /** Запись страницы просмотра ждёт этого сигнала — имитация медленного диска. */
    var viewGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    var failViewPage: Exception? = null
    var needPrepare = false
    var prepared = 0
    /** Что книга станет после разбора; null — разбор ничего не связал. */
    var bookAfterPrepare: Book? = null

    override suspend fun setViewPage(id: String, page: Int) {
        viewGate?.await()
        failViewPage?.let { throw it }
        viewPages += id to page
    }

    override suspend fun pagesNeedPreparing(id: String) = needPrepare

    override suspend fun preparePages(id: String): Boolean {
        prepared++
        needPrepare = false
        val next = bookAfterPrepare ?: return false
        books.removeAll { it.info.id == id }
        books += next
        return true
    }

    override suspend fun pdfPageImage(id: String, page: Int): PageImage {
        pdfRequests += id to page
        failPdf?.let { throw it }
        return pdfImage
    }
}

fun sampleInfo(
    id: String = "b1",
    title: String = "Сказки",
    language: Language = Language.BE,
    addedAt: Long = 100,
    lastChapter: Int = 0,
    lastFragment: Int = 0,
) = BookInfo(id, title, "Автор", BookFormat.EPUB, language, addedAt, chapterCount = 2, lastChapter = lastChapter, lastFragment = lastFragment)

/** Книга: глава 1 — два отрывка, глава 2 — отрывок текстом и страница без текста. */
fun sampleBook(id: String = "b1", language: Language = Language.BE) = Book(
    sampleInfo(id, language = language),
    listOf(
        BookChapter("Первая", listOf(BookFragment("Мама мыла раму."), BookFragment("Папа читал газету."))),
        BookChapter("Вторая", listOf(BookFragment("Пошёл снег."), BookFragment("", pdfPage = 7))),
    ),
)

class FakeJournal : JournalBook {
    val entries = mutableListOf<JournalEntry>()
    var failLoad: Exception? = null
    var failClear: Exception? = null
    var failExport: Exception? = null
    var cleared = 0
    val file = File("журнал.txt")

    override fun record(entry: JournalEntry) {
        entries += entry
    }

    override suspend fun load(): List<JournalEntry> {
        failLoad?.let { throw it }
        return entries.toList()
    }

    override suspend fun clear() {
        failClear?.let { throw it }
        cleared++
        entries.clear()
    }

    override suspend fun exportFile(): File {
        failExport?.let { throw it }
        return file
    }
}

class FakeUpload : JournalUpload {
    var result = "Выгружено записей: 3"
    var failWith: Exception? = null
    var calls = 0

    override suspend fun upload(): String {
        calls++
        failWith?.let { throw it }
        return result
    }
}

fun entry(
    id: String,
    at: Long,
    kind: JournalKind,
    operation: String = "Операция",
    error: String? = null,
) = JournalEntry(id = id, at = at, kind = kind, operation = operation, error = error)
