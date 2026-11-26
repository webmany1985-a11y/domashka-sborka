package by.semya.domashka.core.book

/**
 * DOCX: word/document.xml. Заголовок — абзац со стилем «Heading N» /
 * «Заголовок N» / «Title» (имя стиля берётся из word/styles.xml, запасной
 * путь — по идентификатору) либо с уровнем структуры (`w:outlineLvl` 0–2).
 */
internal object DocxParser {

    fun parse(bytes: ByteArray, fileTitle: String): RawBook {
        val files = ZipFiles.read(bytes) { it == "word/document.xml" || it == "word/styles.xml" || it == "docProps/core.xml" }
        val doc = files["word/document.xml"]
            ?: throw BookFormatException("Файл не похож на DOCX: нет word/document.xml")
        val headingStyles = files["word/styles.xml"]?.let { headingStyleIds(TextDecoding.decodeXml(it)) } ?: emptySet()

        val chapters = ArrayList<RawChapter>()
        var title: String? = null
        var paragraphs = ArrayList<String>()
        var counter = 0
        var startedByHeading = false

        fun flush() {
            if (paragraphs.isNotEmpty()) {
                counter++
                chapters.add(RawChapter(title ?: "Часть $counter", paragraphs))
            }
            paragraphs = ArrayList()
        }

        var styleId: String? = null
        var outline: Int? = null
        var inText = false
        val buf = StringBuilder()
        var inP = false
        for (ev in MarkupTokenizer.tokenize(TextDecoding.decodeXml(doc))) {
            when (ev) {
                is MarkupEvent.Start -> when (ev.name.localName()) {
                    "p" -> {
                        inP = true
                        buf.setLength(0)
                        styleId = null
                        outline = null
                    }
                    "pstyle" -> if (inP) styleId = ev.attrs.attrLocal("val")
                    "outlinelvl" -> if (inP) outline = ev.attrs.attrLocal("val")?.toIntOrNull()
                    "t" -> inText = !ev.selfClosing
                    "tab" -> if (inP) buf.append(' ')
                    "br", "cr" -> if (inP) buf.append(NEWLINE_MARK)
                }
                is MarkupEvent.End -> when (ev.name.localName()) {
                    "t" -> inText = false
                    "p" -> if (inP) {
                        inP = false
                        val t = normalizeSpace(buf.toString())
                        if (t.isNotEmpty()) {
                            val isHeading = (styleId != null && (styleId in headingStyles || (headingStyles.isEmpty() && isHeadingName(styleId!!.lowercase())))) || (outline != null && outline!! in 0..2)
                            if (isHeading) {
                                if (paragraphs.isNotEmpty()) {
                                    flush()
                                    title = t
                                } else {
                                    title = if (title != null && startedByHeading) title + ". " + t else t
                                }
                                startedByHeading = true
                            } else {
                                paragraphs.add(t)
                            }
                        }
                    }
                }
                is MarkupEvent.Text -> if (inText && inP) buf.append(ev.text)
            }
        }
        flush()
        if (chapters.isEmpty()) throw BookFormatException("В документе Word нет текста")

        val core = files["docProps/core.xml"]?.let { coreProps(TextDecoding.decodeXml(it)) }
        return RawBook(core?.first ?: fileTitle, core?.second, core?.third, chapters)
    }

    /** Идентификаторы стилей-заголовков: по имени («heading 1», «заголовок 2», «title»); без styles.xml — по id. */
    private fun headingStyleIds(styles: String): Set<String> {
        val result = HashSet<String>()
        var id: String? = null
        for (ev in MarkupTokenizer.tokenize(styles)) {
            if (ev !is MarkupEvent.Start) continue
            when (ev.name.localName()) {
                "style" -> id = ev.attrs.attrLocal("styleid")
                "name" -> {
                    val n = ev.attrs.attrLocal("val")?.lowercase()
                    if (id != null && n != null && isHeadingName(n)) result.add(id)
                }
            }
        }
        return result
    }

    private fun isHeadingName(n: String) =
        n.startsWith("heading") || n.startsWith("заголовок") || n == "title" || n == "название" || n.startsWith("загаловак")

    private fun coreProps(xml: String): Triple<String?, String?, String?> {
        var title: String? = null
        var creator: String? = null
        var lang: String? = null
        var current: String? = null
        val buf = StringBuilder()
        for (ev in MarkupTokenizer.tokenize(xml)) {
            when (ev) {
                is MarkupEvent.Start -> {
                    val n = ev.name.localName()
                    if (n == "title" || n == "creator" || n == "language") {
                        current = n
                        buf.setLength(0)
                    }
                }
                is MarkupEvent.End -> if (ev.name.localName() == current) {
                    val t = normalizeSpace(buf.toString()).ifEmpty { null }
                    when (current) {
                        "title" -> title = t
                        "creator" -> creator = t
                        "language" -> lang = t
                    }
                    current = null
                }
                is MarkupEvent.Text -> if (current != null) buf.append(ev.text)
            }
        }
        return Triple(title, creator, lang)
    }
}
