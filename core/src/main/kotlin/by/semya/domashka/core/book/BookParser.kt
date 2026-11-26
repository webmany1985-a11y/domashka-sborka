package by.semya.domashka.core.book

import by.semya.domashka.core.Language

/** Разобранная книга: всё, что нужно хранилищу, кроме id и времени добавления. */
data class ParsedBook(
    val title: String,
    val author: String?,
    val format: BookFormat,
    val language: Language,
    val chapters: List<BookChapter>,
    /** Только страницы-картинки (см. [BookInfo.textless]). */
    val textless: Boolean = false,
)

/**
 * Разбор файла книги в главы и отрывки. TXT, FB2 (и .fb2.zip), EPUB, DOCX —
 * здесь, на чистом Kotlin; PDF — в :app (нужен Android), через [fromChapters].
 */
object BookParser {

    /** Формат по имени файла и началу содержимого; null — не поддерживается. */
    fun detectFormat(fileName: String, bytes: ByteArray): BookFormat? {
        val name = fileName.lowercase()
        val zip = ZipFiles.isZip(bytes)
        if (bytes.size >= 5 && String(bytes, 0, 5, Charsets.ISO_8859_1) == "%PDF-") return BookFormat.PDF
        return when {
            name.endsWith(".pdf") -> BookFormat.PDF
            name.endsWith(".fb2") || name.endsWith(".fb2.zip") -> BookFormat.FB2
            name.endsWith(".epub") -> BookFormat.EPUB
            name.endsWith(".docx") -> BookFormat.DOCX
            name.endsWith(".txt") || name.endsWith(".text") -> BookFormat.TXT
            zip -> sniffZip(bytes)
            else -> null
        }
    }

    private fun sniffZip(bytes: ByteArray): BookFormat? {
        val names = try {
            zipNames(bytes)
        } catch (e: java.io.IOException) {
            return null
        }
        return when {
            names.any { it == "META-INF/container.xml" } -> BookFormat.EPUB
            names.any { it == "word/document.xml" } -> BookFormat.DOCX
            names.any { it.lowercase().endsWith(".fb2") } -> BookFormat.FB2
            else -> null
        }
    }

    private fun zipNames(bytes: ByteArray): List<String> {
        val names = ArrayList<String>()
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                names.add(e.name.replace('\\', '/'))
            }
        }
        return names
    }

    /** Название по имени файла: без пути и расширения (`книга.fb2.zip` → «книга»). */
    fun titleFromFileName(fileName: String): String =
        fileName.substringAfterLast('/').substringAfterLast('\\')
            .removeSuffix(".zip").substringBeforeLast('.').ifBlank { "Книга" }

    /**
     * @param fileName имя файла (для формата и запасного названия книги)
     * @throws BookFormatException файл пуст, повреждён или не поддерживается —
     *   текст исключения по-русски, показывается как есть.
     */
    fun parse(fileName: String, bytes: ByteArray): ParsedBook {
        if (bytes.isEmpty()) throw BookFormatException("Файл пуст")
        val format = detectFormat(fileName, bytes)
            ?: throw BookFormatException("Такой формат не поддерживается. Подходят TXT, FB2, EPUB, DOCX и PDF")
        val fileTitle = titleFromFileName(fileName)
        val raw = try {
            when (format) {
                BookFormat.TXT -> TxtParser.parse(bytes, fileTitle)
                BookFormat.FB2 -> Fb2Parser.parse(bytes, fileTitle)
                BookFormat.EPUB -> EpubParser.parse(bytes, fileTitle)
                BookFormat.DOCX -> DocxParser.parse(bytes, fileTitle)
                BookFormat.PDF -> throw BookFormatException("PDF разбирается в приложении, а не здесь")
            }
        } catch (e: BookFormatException) {
            throw e
        } catch (e: OutOfMemoryError) {
            throw BookFormatException("Файл слишком большой для телефона", e)
        } catch (e: Exception) {
            // Всё непредвиденное из разбора — понятное сообщение, а не падение
            throw BookFormatException("Не удалось прочитать файл: он повреждён или устроен необычно", e)
        }
        return try {
            fromRaw(raw, format)
        } catch (e: OutOfMemoryError) {
            throw BookFormatException("Файл слишком большой для телефона", e)
        }
    }

    internal fun fromRaw(raw: RawBook, format: BookFormat): ParsedBook {
        val sample = raw.chapters.asSequence().flatMap { it.paragraphs.asSequence() }.take(200).joinToString(" ")
        val chapters = raw.chapters.map { BookChapter(it.title, FragmentSplitter.split(it.paragraphs)) }
            .filter { it.fragments.isNotEmpty() }
        if (chapters.isEmpty()) throw BookFormatException("В файле не нашлось текста")
        return ParsedBook(
            title = raw.title?.takeIf { it.isNotBlank() } ?: "Книга",
            author = raw.author?.takeIf { it.isNotBlank() },
            format = format,
            language = BookLanguage.detect(raw.languageTag, sample),
            chapters = chapters,
        )
    }

    /** Для PDF: готовые главы (разбор страниц — в :app). */
    fun fromChapters(
        title: String,
        author: String?,
        format: BookFormat,
        language: Language,
        chapters: List<BookChapter>,
    ): ParsedBook {
        if (chapters.isEmpty()) throw BookFormatException("В файле не нашлось страниц")
        return ParsedBook(title.ifBlank { "Книга" }, author?.ifBlank { null }, format, language, chapters)
    }
}
