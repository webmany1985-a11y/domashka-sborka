package by.semya.domashka.core.book

/**
 * FB2: `<title-info>` — название, автор, язык; `<section>` с `<title>` — главы,
 * `<p>` — абзацы, `<v>` (стих) — строки абзаца. Тела «notes» (сноски) пропускаются,
 * ссылки на сноски — тоже. Файл может быть в .fb2.zip.
 */
internal object Fb2Parser {

    fun parse(bytes: ByteArray, fileTitle: String): RawBook {
        val xmlBytes = if (ZipFiles.isZip(bytes)) {
            val files = ZipFiles.read(bytes) { it.lowercase().endsWith(".fb2") }
            files.values.firstOrNull() ?: throw BookFormatException("В архиве нет файла FB2")
        } else bytes
        // Картинки (<binary>, base64) — десятки МБ, а тексту не нужны: вырезаются до декодирования
        val text = TextDecoding.decodeXml(stripBinaries(xmlBytes))
        if (!text.contains("<FictionBook", ignoreCase = true)) {
            throw BookFormatException("Файл не похож на FB2: нет корневого элемента FictionBook")
        }
        return parseText(text, fileTitle)
    }

    private val BINARY_OPEN = "<binary".toByteArray(Charsets.US_ASCII)
    private val BINARY_CLOSE = "</binary>".toByteArray(Charsets.US_ASCII)

    /**
     * Убирает элементы `<binary …>…</binary>` за один проход по байтам (подходит для UTF-8 и
     * однобайтных кодировок). Нет `<binary` — возвращается тот же массив, без копии.
     */
    internal fun stripBinaries(bytes: ByteArray): ByteArray {
        var first = indexOf(bytes, BINARY_OPEN, 0)
        if (first < 0) return bytes
        val out = java.io.ByteArrayOutputStream(bytes.size / 2 + 16)
        var pos = 0
        while (first >= 0) {
            out.write(bytes, pos, first - pos)
            val close = indexOf(bytes, BINARY_CLOSE, first)
            pos = if (close < 0) bytes.size else close + BINARY_CLOSE.size
            first = if (pos >= bytes.size) -1 else indexOf(bytes, BINARY_OPEN, pos)
        }
        if (pos < bytes.size) out.write(bytes, pos, bytes.size - pos)
        return out.toByteArray()
    }

    private fun indexOf(data: ByteArray, pattern: ByteArray, from: Int): Int {
        val last = data.size - pattern.size
        var i = from
        val p0 = pattern[0]
        while (i <= last) {
            if (data[i] == p0) {
                var j = 1
                while (j < pattern.size && data[i + j] == pattern[j]) j++
                if (j == pattern.size) return i
            }
            i++
        }
        return -1
    }

    private class Frame(var title: String? = null, val paragraphs: ArrayList<String> = ArrayList())

    private fun parseText(text: String, fileTitle: String): RawBook {
        val events = MarkupTokenizer.tokenize(text)

        var title: String? = null
        var lang: String? = null
        val authorParts = ArrayList<String>()
        var authorDone = false
        val path = ArrayList<String>() // имена открытых тегов
        val chapters = ArrayList<RawChapter>()
        val frames = ArrayList<Frame>()
        var bodyIsNotes = false
        var skipDepth = 0 // внутри ссылки на сноску
        val buf = StringBuilder()
        var bodyChapterCounter = 0

        fun inPath(name: String) = path.contains(name)

        fun flushFrame(frame: Frame) {
            if (frame.paragraphs.isNotEmpty()) {
                bodyChapterCounter++
                chapters.add(RawChapter(frame.title?.takeIf { it.isNotBlank() } ?: "Часть $bodyChapterCounter", frame.paragraphs.toList()))
                frame.paragraphs.clear()
            }
        }

        fun paragraphEnded(tag: String) {
            val t = normalizeSpace(buf.toString())
            buf.setLength(0)
            if (t.isEmpty()) return
            if (inPath("title-info") && !inPath("annotation")) {
                when {
                    tag == "book-title" -> title = t
                    tag == "lang" -> lang = t
                    inPath("author") && !authorDone && (tag == "first-name" || tag == "middle-name" || tag == "last-name") ->
                        authorParts.add(t)
                }
                return
            }
            if (bodyIsNotes || frames.isEmpty()) return
            val frame = frames.last()
            val ti = path.lastIndexOf("title")
            if (ti > 0 && path[ti - 1] == "section") {
                frame.title = if (frame.title == null) t else frame.title + " " + t
            } else {
                frame.paragraphs.add(t)
            }
        }

        for (ev in events) {
            when (ev) {
                is MarkupEvent.Start -> {
                    val name = ev.name
                    if (skipDepth > 0) {
                        if (!ev.selfClosing) skipDepth++
                        continue
                    }
                    if (name == "a" && ev.attrs["type"] == "note") {
                        if (!ev.selfClosing) skipDepth = 1
                        continue
                    }
                    if (name == "body") bodyIsNotes = ev.attrs["name"] == "notes"
                    if (name == "section") {
                        // Абзацы родителя до вложенной главы — отдельная глава
                        frames.lastOrNull()?.let(::flushFrame)
                        frames.add(Frame())
                    }
                    if (name == "empty-line" || name == "image") continue
                    if (!ev.selfClosing) path.add(name)
                    if (isLeafBlock(name)) buf.setLength(0)
                }
                is MarkupEvent.End -> {
                    if (skipDepth > 0) {
                        skipDepth--
                        continue
                    }
                    val name = ev.name
                    val idx = path.lastIndexOf(name)
                    if (idx < 0) continue
                    // Закрывающий тег закрывает и всё незакрытое внутри него
                    while (path.size > idx + 1) path.removeAt(path.size - 1)
                    if (name == "author" && inPath("title-info")) authorDone = true
                    if (isLeafBlock(name) || name == "v") {
                        if (name == "v") {
                            // строка стиха: накапливаем в буфере с переводом строки
                            buf.append(NEWLINE_MARK)
                        } else {
                            paragraphEnded(name)
                        }
                    }
                    if (name == "stanza" || name == "poem") {
                        paragraphEnded(name)
                    }
                    if (name == "section") {
                        frames.removeLastOrNull()?.let(::flushFrame)
                    }
                    path.removeAt(path.size - 1)
                    if (name == "body") bodyIsNotes = false
                }
                is MarkupEvent.Text -> if (skipDepth == 0) buf.append(ev.text)
            }
        }
        if (chapters.isEmpty()) throw BookFormatException("В книге FB2 не нашлось текста глав")
        return RawBook(title ?: fileTitle, authorParts.joinToString(" ").ifBlank { null }, lang, chapters)
    }

    private fun isLeafBlock(name: String) =
        name == "p" || name == "subtitle" || name == "text-author" || name == "book-title" ||
            name == "lang" || name == "first-name" || name == "middle-name" || name == "last-name"
}
