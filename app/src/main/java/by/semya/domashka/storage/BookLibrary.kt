package by.semya.domashka.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookCodec
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.BookFormatException
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.book.BookLanguage
import by.semya.domashka.core.book.BookParser
import by.semya.domashka.core.book.ParsedBook
import by.semya.domashka.core.book.PdfBookBuilder
import by.semya.domashka.core.book.PdfPageMap
import by.semya.domashka.core.book.TextbookPages
import by.semya.domashka.core.io.AtomicFiles
import by.semya.domashka.ui.viewmodel.BookShelf
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * «Мои книги»: загруженные электронные книги на телефоне. Все сбои — [BookFormatException]
 * (это IOException) с текстом по-русски, который можно показывать как есть.
 */
interface BookLibrary {
    /** Разобрать выбранный файл и сохранить. */
    suspend fun import(uri: Uri): BookInfo

    /**
     * Разобрать готовый файл (скачанный учебник) и сохранить. [file] после вызова не нужен:
     * его перемещают в хранилище или копируют. С [meta.sourceId] повторный вызов возвращает уже
     * сохранённую книгу того же источника, не создавая копию.
     */
    suspend fun importFile(file: File, fileName: String, meta: ImportMeta): BookInfo

    /** Книга, сохранённая из источника [sourceId] (id учебника на портале), или null. */
    suspend fun findBySource(sourceId: String): BookInfo?

    /** Все книги, новые первыми. */
    suspend fun list(): List<BookInfo>

    suspend fun open(id: String): Book

    /** Только карточка книги (info.json): название, место. Без чтения текста — для частых обновлений экрана. */
    suspend fun info(id: String): BookInfo

    suspend fun delete(id: String)

    /** Запомнить место: глава и отрывок (с 0). */
    suspend fun setPosition(id: String, chapter: Int, fragment: Int)

    /** Страница сканированного PDF картинкой (~1600 px, JPEG 85). */
    suspend fun pdfPageImage(id: String, page: Int): PageImage

    /** Файл PDF книги для просмотра страниц; null — книга не PDF или файла нет. */
    suspend fun pdfFile(id: String): File? = null

    /** Запомнить страницу просмотра (с 0), отдельно от места занятия. */
    suspend fun setViewPage(id: String, page: Int) {}

    /** Класс учебника, исправленный вручную (1–11); null — снова угадывать по названию. */
    suspend fun setGrade(id: String, grade: Int?) {}

    /**
     * Книга скачана до просмотра страницами: у отрывков нет страниц PDF, и печатный номер не связать
     * со страницей файла. Тогда [preparePages] стоит ждать.
     */
    suspend fun pagesNeedPreparing(id: String): Boolean = false

    /**
     * Один раз разобрать файл так же, как при скачивании, и вписать страницы PDF в существующие отрывки
     * (сами отрывки не заменяются: место и история остаются). true — связь появилась.
     */
    suspend fun preparePages(id: String): Boolean = false

    /** См. [by.semya.domashka.ui.viewmodel.BookShelf.pageTexts]. */
    suspend fun pageTexts(id: String): Map<Int, String>? = null

    suspend fun hasPageTexts(id: String): Boolean = false
}

/**
 * Что известно о книге до разбора файла. Название и авторы из каталога портала
 * надёжнее метаданных PDF (там «Литературное чтение.2 класс (ч.1)» и опечатки).
 */
class ImportMeta(
    val title: String? = null,
    val author: String? = null,
    val sourceId: String? = null,
    /** Язык текста; null — определить по тексту. */
    val language: by.semya.domashka.core.Language? = null,
    /** Класс учебника из каталога портала (1–11); null — не известен. */
    val grade: Int? = null,
    /** Предел размера файла; по умолчанию его нет (решение пользователя 07.10.2026). */
    val maxBytes: Long = FileBookLibrary.NO_LIMIT,
)

/**
 * Хранение в `files/books/<id>/`: `original.<расширение>` (файл как есть),
 * `book.json` (разобранные главы — чтобы не разбирать при каждом открытии),
 * `info.json` (карточка и место; пишется последним — книга без него не
 * считается добавленной, недобитый импорт убирается). Запись атомарная.
 */
class FileBookLibrary(
    private val context: Context,
    private val pdf: PdfSupport = AndroidPdfSupport(context),
    private val root: File = File(context.applicationContext.filesDir, DIR),
    /** Разбор не-PDF файла; подменяется в тесте (нехватка памяти). */
    private val parseBytes: (String, ByteArray) -> ParsedBook = BookParser::parse,
    /** PDF крупнее этого размера в pdfbox не отдаётся: сразу страницами-картинками (см. [defaultPdfTextLimit]). */
    private val pdfTextMaxBytes: Long = defaultPdfTextLimit(),
    private val clock: () -> Long = System::currentTimeMillis,
) : BookLibrary {
    private val mutex = Mutex()

    override suspend fun import(uri: Uri): BookInfo = withContext(Dispatchers.IO) {
        val name = displayName(uri)
        doImport(name, ImportMeta()) { source -> copyLimited(uri, source, NO_LIMIT) }
    }

    override suspend fun importFile(file: File, fileName: String, meta: ImportMeta): BookInfo = withContext(Dispatchers.IO) {
        meta.sourceId?.let { id -> findBySource(id)?.let { return@withContext it } }
        doImport(fileName, meta) { source ->
            if (file.length() > meta.maxBytes) throw tooBig(file.length(), meta.maxBytes)
            if (!file.renameTo(source)) file.copyTo(source, overwrite = true)
        }
    }

    override suspend fun findBySource(sourceId: String): BookInfo? = withContext(Dispatchers.IO) {
        list().firstOrNull { it.sourceId == sourceId }
    }

    /** Общий путь: подготовка файла в [fill], разбор, запись. Подготовка — вне замка и вне каталога книг. */
    private suspend fun doImport(name: String, meta: ImportMeta, fill: (File) -> Unit): BookInfo {
        val id = UUID.randomUUID().toString()
        // Подготовка — вне замка и вне каталога книг: список и чтение не ждут разбора
        // (имя на «.» — list() его не принимает за книгу и не трогает)
        val staging = File(root, "$STAGING_PREFIX$id")
        try {
            staging.mkdirs()
            val source = File(staging, "source")
            fill(source) // файл читается из потока один раз, в память не целиком
            if (source.length() == 0L) throw BookFormatException("Файл пуст")
            val job = coroutineContext[Job]
            // отмена экрана останавливает разбор между страницами PDF, а не после него
            val parsed = parseSource(name, source, fromPortal = meta.sourceId != null, meta = meta) { job?.ensureActive() }
            coroutineContext.ensureActive() // отменили, пока разбирали: книгу не сохраняем
            val format = parsed.format
            val info = BookInfo(
                id = id,
                title = meta.title?.takeIf { it.isNotBlank() } ?: parsed.title,
                author = meta.author?.takeIf { it.isNotBlank() } ?: parsed.author,
                format = format,
                language = meta.language ?: parsed.language,
                addedAt = clock(),
                chapterCount = parsed.chapters.size,
                sourceId = meta.sourceId,
                textless = parsed.textless,
                grade = meta.grade?.takeIf { it in 1..11 },
            )
            val chaptersJson = BookCodec.encodeChapters(parsed.chapters)
            val infoJson = BookCodec.encodeInfo(info)

            return mutex.withLock {
                // два скачивания одного учебника подряд: вторая копия не нужна
                meta.sourceId?.let { sid -> listLocked().firstOrNull { it.sourceId == sid } }?.let { return@withLock it }
                val dir = File(root, id)
                try {
                    dir.mkdirs()
                    val original = File(dir, "original." + extension(format))
                    if (!source.renameTo(original)) {
                        source.copyTo(original, overwrite = true)
                    }
                    AtomicFiles.writeText(File(dir, BOOK_FILE), chaptersJson)
                    AtomicFiles.writeText(File(dir, INFO_FILE), infoJson)
                } catch (e: Throwable) {
                    dir.deleteRecursively()
                    throw e
                }
                info
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: BookFormatException) {
            throw e
        } catch (e: OutOfMemoryError) {
            throw BookFormatException(TOO_BIG_TO_PARSE, e)
        } catch (e: IOException) {
            throw BookFormatException("Не удалось сохранить книгу (возможно, на телефоне нет места)", e)
        } catch (e: Exception) {
            Log.w(TAG, "Импорт книги не удался", e)
            throw BookFormatException("Не удалось прочитать файл: он повреждён или устроен необычно", e)
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Разбор файла из каталога подготовки. Байты живут только внутри этой функции. */
    private fun parseSource(name: String, source: File, fromPortal: Boolean, meta: ImportMeta, onPage: () -> Unit): ParsedBook {
        val head = ByteArray(8)
        val read = source.inputStream().use { it.read(head) }.coerceAtLeast(0)
        val isPdf = name.lowercase().endsWith(".pdf") || (read >= 5 && String(head, 0, 5, Charsets.ISO_8859_1) == "%PDF-")
        if (isPdf) return parsePdf(name, source, fromPortal, meta, onPage)
        val bytes = try {
            source.readBytes()
        } catch (e: OutOfMemoryError) {
            throw BookFormatException(TOO_BIG_TO_PARSE, e)
        }
        return parseBytes(name, bytes)
    }

    override suspend fun list(): List<BookInfo> = withContext(Dispatchers.IO) {
        mutex.withLock { listLocked() }
    }

    private fun listLocked(): List<BookInfo> {
        val dirs = root.listFiles { f -> f.isDirectory } ?: return emptyList()
        val books = ArrayList<BookInfo>()
        for (dir in dirs) {
            if (dir.name.startsWith(STAGING_PREFIX)) {
                // подготовка чужого импорта идёт сейчас; забытая (старше часа) — мусор
                if (System.currentTimeMillis() - dir.lastModified() > 60 * 60 * 1000L) dir.deleteRecursively()
                continue
            }
            val infoFile = File(dir, INFO_FILE)
            if (!infoFile.exists()) {
                // недобитый импорт (процесс убили посреди записи)
                if (dir.name.isValidId()) dir.deleteRecursively()
                continue
            }
            runCatching { BookCodec.decodeInfo(infoFile.readText(Charsets.UTF_8)) }
                .onSuccess { books.add(it) }
                .onFailure { Log.w(TAG, "Карточка книги ${dir.name} не читается", it) }
        }
        return books.sortedByDescending { it.addedAt }
    }

    override suspend fun info(id: String): BookInfo = withContext(Dispatchers.IO) {
        mutex.withLock { readInfo(dirOf(id)) }
    }

    override suspend fun open(id: String): Book = withContext(Dispatchers.IO) {
        mutex.withLock {
            val dir = dirOf(id)
            val info = readInfo(dir)
            val chapters = try {
                BookCodec.decodeChapters(File(dir, BOOK_FILE).readText(Charsets.UTF_8))
            } catch (e: IOException) {
                throw BookFormatException("Книга повреждена: загрузите её заново", e)
            }
            Book(info, chapters)
        }
    }

    override suspend fun delete(id: String) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val dir = dirOf(id, mustExist = false)
                // Сначала убираем карточку: если процесс оборвётся, книга уже не в списке
                File(dir, INFO_FILE).delete()
                dir.deleteRecursively()
            }
        }
    }

    override suspend fun setPosition(id: String, chapter: Int, fragment: Int) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val dir = dirOf(id, mustExist = false)
                if (!File(dir, INFO_FILE).exists()) return@withLock // книгу удалили, пока экран был открыт
                val info = readInfo(dir)
                val next = info.copy(
                    lastChapter = chapter.coerceIn(0, maxOf(info.chapterCount - 1, 0)),
                    lastFragment = fragment.coerceAtLeast(0),
                )
                try {
                    AtomicFiles.writeText(File(dir, INFO_FILE), BookCodec.encodeInfo(next))
                } catch (e: IOException) {
                    throw BookFormatException("Не удалось запомнить место в книге", e)
                }
            }
        }
    }

    override suspend fun pdfPageImage(id: String, page: Int): PageImage = withContext(Dispatchers.IO) {
        val dir = dirOf(id)
        val info = mutex.withLock { readInfo(dir) }
        if (info.format != BookFormat.PDF) throw BookFormatException("Эта книга не PDF")
        val file = File(dir, "original.pdf")
        if (!file.exists()) throw BookFormatException("Файл книги не найден: загрузите её заново")
        pdf.renderPage(file, page)
    }

    override suspend fun pdfFile(id: String): File? = withContext(Dispatchers.IO) {
        val dir = dirOf(id)
        val info = mutex.withLock { readInfo(dir) }
        if (info.format != BookFormat.PDF) return@withContext null
        File(dir, "original.pdf").takeIf { it.isFile }
    }

    override suspend fun setViewPage(id: String, page: Int) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val dir = dirOf(id, mustExist = false)
                if (!File(dir, INFO_FILE).exists()) return@withLock
                val next = readInfo(dir).copy(viewPage = page.coerceAtLeast(0))
                try {
                    AtomicFiles.writeText(File(dir, INFO_FILE), BookCodec.encodeInfo(next))
                } catch (e: IOException) {
                    throw BookFormatException("Не удалось запомнить страницу просмотра", e)
                }
            }
        }
    }

    override suspend fun setGrade(id: String, grade: Int?) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val dir = dirOf(id, mustExist = false)
                if (!File(dir, INFO_FILE).exists()) return@withLock
                val next = readInfo(dir).copy(grade = grade?.takeIf { it in 1..11 })
                try {
                    AtomicFiles.writeText(File(dir, INFO_FILE), BookCodec.encodeInfo(next))
                } catch (e: IOException) {
                    throw BookFormatException("Не удалось сохранить класс учебника", e)
                }
            }
        }
    }

    /**
     * Текст страниц PDF для поиска задания (§, упражнение). Без предела [pdfTextMaxBytes]: учебники 8 класса
     * тяжелее 40 МБ и при скачивании открывались страницами-картинками — без текста задание в них не находилось
     * (снимок пользователя 22.10.2026). Извлечение постраничное, с временным файлом вместо памяти; не хватило
     * памяти — null. Результат сохраняется в [PAGE_TEXT_FILE].
     */
    override suspend fun pageTexts(id: String): Map<Int, String>? = withContext(Dispatchers.IO) {
        val dir = dirOf(id)
        val info = mutex.withLock { readInfo(dir) }
        if (info.format != BookFormat.PDF) return@withContext null
        val cache = File(dir, PAGE_TEXT_FILE)
        val pages: List<String> = if (cache.isFile) {
            cache.readText(Charsets.UTF_8).split(PAGE_SEPARATOR)
        } else {
            val file = File(dir, "original.pdf")
            if (!file.isFile) return@withContext null
            val text = try {
                pdf.extractText(file, textbookHint = true, onPage = {}).pageTexts
            } catch (e: BookFormatException) {
                Log.w(TAG, "Текст страниц для поиска задания: PDF не разобрался", e)
                return@withContext null
            } catch (e: OutOfMemoryError) {
                Log.w(TAG, "Текст страниц для поиска задания: не хватило памяти", e)
                return@withContext null
            }
            val clean = text.map { t -> t.filter { it != TextbookPages.SMALL_FONT && it != TextbookPages.OTHER_FONT && it != PAGE_SEPARATOR } }
            try {
                AtomicFiles.writeText(cache, clean.joinToString(PAGE_SEPARATOR.toString()))
            } catch (e: IOException) {
                Log.w(TAG, "Текст страниц: не сохранён", e)
            }
            clean
        }
        pages.withIndex().filter { it.value.isNotBlank() }.associate { it.index to it.value }
    }

    override suspend fun hasPageTexts(id: String): Boolean = withContext(Dispatchers.IO) { File(dirOf(id), PAGE_TEXT_FILE).isFile }

    override suspend fun pagesNeedPreparing(id: String): Boolean = withContext(Dispatchers.IO) {
        val dir = dirOf(id)
        mutex.withLock {
            val info = readInfo(dir)
            needsPreparing(dir, info, readChapters(dir))
        }
    }

    override suspend fun preparePages(id: String): Boolean = withContext(Dispatchers.IO) {
        val dir = dirOf(id)
        val chapters = mutex.withLock {
            val info = readInfo(dir)
            readChapters(dir).takeIf { needsPreparing(dir, info, it) }
        } ?: return@withContext false
        val marker = File(dir, PAGES_TRIED)
        try {
            // Тяжёлый разбор — вне замка: список и чтение книг не ждут
            val text = pdf.extractText(File(dir, "original.pdf"), textbookHint = true, onPage = {})
            val fresh = TextbookPages.build(text.pageTexts, fromPortal = true)
            if (fresh == null) {
                marker.writeText("не учебник")
                return@withContext false
            }
            mutex.withLock {
                if (!File(dir, INFO_FILE).exists()) return@withLock false // книгу удалили
                val current = readChapters(dir)
                // Учебник был разобран как обычная книга (абзацами, без печатных номеров) — страницы
                // заменяются целиком свежим разбором; место чтения — с начала
                if (current.none { ch -> ch.fragments.any { it.pageLabel != null } }) {
                    val info = readInfo(dir)
                    AtomicFiles.writeText(File(dir, BOOK_FILE), BookCodec.encodeChapters(fresh))
                    AtomicFiles.writeText(
                        File(dir, INFO_FILE),
                        BookCodec.encodeInfo(info.copy(chapterCount = fresh.size, lastChapter = 0, lastFragment = 0)),
                    )
                    return@withLock true
                }
                val merged = mergePdfPages(current, fresh)
                if (merged == null || !hasMapping(merged)) {
                    marker.writeText("не сопоставилось")
                    return@withLock false
                }
                AtomicFiles.writeText(File(dir, BOOK_FILE), BookCodec.encodeChapters(merged))
                true
            }
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "Номера страниц: не хватило памяти", e)
            runCatching { marker.writeText("память") }
            false
        } catch (e: BookFormatException) {
            Log.w(TAG, "Номера страниц: PDF не разобрался", e)
            runCatching { marker.writeText("не разобрался") }
            false
        } catch (e: IOException) {
            Log.w(TAG, "Номера страниц: сбой записи", e)
            false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            // Прочий сбой pdfbox: метка нужна, иначе тяжёлый разбор повторялся
            // бы при каждом открытии просмотра
            Log.w(TAG, "Номера страниц: сбой разбора PDF", e)
            runCatching { marker.writeText("сбой разбора") }
            false
        }
    }

    private fun readChapters(dir: File): List<BookChapter> = try {
        BookCodec.decodeChapters(File(dir, BOOK_FILE).readText(Charsets.UTF_8))
    } catch (e: IOException) {
        throw BookFormatException("Книга повреждена: загрузите её заново", e)
    }

    /**
     * Учебник с портала, а страницы PDF с отрывками не связаны (или печатных номеров нет вовсе — учебник
     * старших классов, разобранный как обычная книга до сборки 19); разбор здесь уже не пробовался.
     */
    private fun needsPreparing(dir: File, info: BookInfo, chapters: List<BookChapter>): Boolean {
        if (info.format != BookFormat.PDF || info.sourceId == null || info.textless) return false
        if (File(dir, PAGES_TRIED).exists()) return false
        val file = File(dir, "original.pdf")
        if (!file.isFile || file.length() > pdfTextMaxBytes) return false
        return !hasMapping(chapters)
    }

    /** У каждого отрывка с печатным номером страница PDF определена. */
    private fun hasMapping(chapters: List<BookChapter>): Boolean {
        val map = PdfPageMap(chapters)
        var labelled = false
        chapters.forEachIndexed { c, ch ->
            ch.fragments.forEachIndexed { f, fr ->
                if (fr.pageLabel != null) {
                    labelled = true
                    if (map.pageOfFragment(c, f) == null) return false
                }
            }
        }
        return labelled
    }

    /**
     * Вписывает страницы PDF из свежего разбора в существующие отрывки, не заменяя их. Одинаковое число
     * отрывков — по порядку (тот же файл, тот же разбор); иначе — по печатному номеру. null — не сопоставить.
     */
    private fun mergePdfPages(current: List<BookChapter>, fresh: List<BookChapter>): List<BookChapter>? {
        val oldFlat = current.flatMap { it.fragments }
        val newFlat = fresh.flatMap { it.fragments }
        val byLabel = HashMap<String, Int>()
        for (fr in newFlat) {
            val label = fr.pageLabel?.trim()?.takeIf { it.isNotEmpty() } ?: continue
            fr.pdfPage?.let { byLabel.putIfAbsent(label, it) }
        }
        var k = 0
        return current.map { ch ->
            ch.copy(
                fragments = ch.fragments.map { fr ->
                    val index = k++
                    if (fr.pdfPage != null) return@map fr
                    val page = if (oldFlat.size == newFlat.size) newFlat[index].pdfPage
                    else fr.pageLabel?.trim()?.let { byLabel[it] }
                    if (page != null) fr.copy(pdfPage = page) else fr
                },
            )
        }
    }

    // ---- внутреннее ----

    private fun parsePdf(name: String, file: File, fromPortal: Boolean, meta: ImportMeta, onPage: () -> Unit): ParsedBook {
        if (file.length() > pdfTextMaxBytes) {
            // не доводим до OutOfMemoryError: он может прилететь и в чужой поток (интерфейс) и уронить приложение
            try {
                return imagePagesOnly(name, file, meta, null)
            } catch (e: BookFormatException) {
                Log.w(TAG, "Крупный PDF не открылся PdfRenderer, пробуем текстовый разбор", e)
            }
        }
        val text = try {
            pdf.extractText(file, textbookHint = fromPortal, onPage = onPage)
        } catch (e: OutOfMemoryError) {
            return imagePagesOnly(name, file, meta, e)
        } catch (e: BookFormatException) {
            if (e.causedByOutOfMemory()) return imagePagesOnly(name, file, meta, e)
            throw e
        }
        val chapters = PdfBookBuilder.build(text.pageTexts, fromPortal = fromPortal)
        val sample = text.pageTexts.asSequence().filter { it.isNotBlank() }.take(20).joinToString(" ")
            .filter { it != TextbookPages.SMALL_FONT && it != TextbookPages.OTHER_FONT }
        return BookParser.fromChapters(
            title = text.title ?: BookParser.titleFromFileName(name),
            author = text.author,
            format = BookFormat.PDF,
            language = BookLanguage.fromText(sample),
            chapters = chapters,
        )
    }

    /**
     * Запасной путь большого PDF: разбор текста не вместился в память — книга открывается страницами-картинками.
     * Число страниц даёт нативный PdfRenderer (памяти почти не держит); главы по [PdfBookBuilder.PAGES_PER_CHAPTER] страниц.
     */
    private fun imagePagesOnly(name: String, file: File, meta: ImportMeta, cause: Throwable?): ParsedBook {
        val pages = try {
            pdf.pageCount(file)
        } catch (e: BookFormatException) {
            throw BookFormatException(PDF_TOO_BIG, cause)
        } catch (e: OutOfMemoryError) {
            throw BookFormatException(PDF_TOO_BIG, cause)
        }
        if (pages <= 0) throw BookFormatException("В PDF нет страниц")
        Log.w(TAG, "PDF не разбираем на текст (память), открываем страницами-картинками: $pages стр.", cause)
        val chapters = PdfBookBuilder.build(List(pages) { "" })
        return BookParser.fromChapters(
            title = BookParser.titleFromFileName(name),
            author = null,
            format = BookFormat.PDF,
            language = meta.language ?: Language.RU,
            chapters = chapters,
        ).copy(textless = true)
    }

    private fun Throwable.causedByOutOfMemory(): Boolean {
        var t: Throwable? = this
        var depth = 0
        while (t != null && depth++ < 8) {
            if (t is OutOfMemoryError) return true
            t = t.cause
        }
        return false
    }

    private fun dirOf(id: String, mustExist: Boolean = true): File {
        if (!id.isValidId()) throw BookFormatException("Книга не найдена")
        val dir = File(root, id)
        if (mustExist && !dir.isDirectory) throw BookFormatException("Книга не найдена: возможно, её удалили")
        return dir
    }

    private fun readInfo(dir: File): BookInfo {
        val f = File(dir, INFO_FILE)
        if (!f.exists()) throw BookFormatException("Книга не найдена: возможно, её удалили")
        return try {
            BookCodec.decodeInfo(f.readText(Charsets.UTF_8))
        } catch (e: IOException) {
            throw BookFormatException("Книга повреждена: загрузите её заново", e)
        }
    }

    private fun displayName(uri: Uri): String {
        val fromProvider = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull()
        return fromProvider?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment ?: "kniga"
    }

    private fun declaredSize(uri: Uri): Long? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    /** Копирует выбранный файл в [target] потоком (в память не целиком); [limit] — [NO_LIMIT], если предела нет. */
    private fun copyLimited(uri: Uri, target: File, limit: Long) {
        declaredSize(uri)?.let { if (it > limit) throw tooBig(it, limit) }
        val input = try {
            context.contentResolver.openInputStream(uri)
        } catch (e: Exception) {
            throw BookFormatException("Не удалось открыть выбранный файл", e)
        } ?: throw BookFormatException("Не удалось открыть выбранный файл")
        input.use { stream ->
            var total = 0L
            try {
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = stream.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > limit) throw tooBig(total, limit)
                        out.write(buf, 0, n)
                    }
                }
            } catch (e: BookFormatException) {
                throw e
            } catch (e: IOException) {
                throw BookFormatException("Не удалось прочитать выбранный файл", e)
            }
        }
    }

    private fun tooBig(size: Long, limit: Long) = BookFormatException(
        "Файл слишком большой (${size / (1024 * 1024)}+ МБ). Можно загрузить книгу до ${limit / (1024 * 1024)} МБ",
    )

    private fun extension(format: BookFormat) = when (format) {
        BookFormat.TXT -> "txt"
        BookFormat.FB2 -> "fb2"
        BookFormat.EPUB -> "epub"
        BookFormat.DOCX -> "docx"
        BookFormat.PDF -> "pdf"
    }

    private fun String.isValidId() = matches(ID_PATTERN)

    companion object {
        const val DIR = "books"

        /**
         * Предела размера файла нет: PDF копируется потоком на диск; PDF, который pdfbox не вмещает
         * (учебник 970 — 58 МБ), открывается страницами-картинками; для TXT/FB2/EPUB/DOCX нехватка
         * памяти — понятное сообщение. Распаковка архива по-прежнему ограничена (core ZipFiles, 40 МБ
         * распакованного текста — защита от zip-бомбы, а не предел размера файла).
         */
        const val NO_LIMIT = Long.MAX_VALUE

        /**
         * Порог размера PDF для текстового разбора: не больше 40 МБ (учебник 970 — 58 МБ — pdfbox не
         * вмещает даже при куче 512 МБ) и не больше шестой части кучи приложения: pdfbox держит в памяти
         * несколько размеров файла (таблица перекрёстных ссылок, шрифты, потоки страниц). Учебники
         * 2 класса (8–12 МБ) и 977 (7,9 МБ) идут текстом при любой куче от 96 МБ.
         */
        fun defaultPdfTextLimit(): Long = minOf(40L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 6)
        const val TOO_BIG_TO_PARSE = "Файл слишком большой для разбора на телефоне"
        const val PDF_TOO_BIG = "PDF слишком большой или сложный для этого телефона"
        private const val STAGING_PREFIX = ".import-"
        private const val BOOK_FILE = "book.json"
        private const val INFO_FILE = "info.json"
        /** Метка «номера страниц уже пробовали привязать, не вышло»: разбор не повторяется при каждом открытии. */
        // Сборка 19: прежние отметки «не учебник» сняты — учебники старших классов разбираются заново
        private const val PAGES_TRIED = "pages.tried.v2"
        private const val TAG = "DomashkaBooks"
        /** Текст страниц PDF для поиска задания; страницы разделены [PAGE_SEPARATOR]. */
        private const val PAGE_TEXT_FILE = "pages.txt"
        private const val PAGE_SEPARATOR = '\u001E'
        private val ID_PATTERN = Regex("[A-Za-z0-9\\-]{8,64}")
    }
}

/** Мост к узкому интерфейсу экранов (ui.viewmodel.BookShelf): адрес — строкой. */
class BookShelfOverLibrary(private val library: BookLibrary) : BookShelf {
    override suspend fun import(uri: String) = library.import(Uri.parse(uri))
    override suspend fun list() = library.list()
    override suspend fun open(id: String) = library.open(id)
    override suspend fun info(id: String) = library.info(id)
    override suspend fun delete(id: String) = library.delete(id)
    override suspend fun setPosition(id: String, chapter: Int, fragment: Int) = library.setPosition(id, chapter, fragment)
    override suspend fun pdfPageImage(id: String, page: Int) = library.pdfPageImage(id, page)
    override suspend fun pdfFile(id: String) = library.pdfFile(id)
    override suspend fun setViewPage(id: String, page: Int) = library.setViewPage(id, page)
    override suspend fun setGrade(id: String, grade: Int?) = library.setGrade(id, grade)
    override suspend fun pagesNeedPreparing(id: String) = library.pagesNeedPreparing(id)
    override suspend fun preparePages(id: String) = library.preparePages(id)
    override suspend fun pageTexts(id: String) = library.pageTexts(id)
    override suspend fun hasPageTexts(id: String) = library.hasPageTexts(id)
}
