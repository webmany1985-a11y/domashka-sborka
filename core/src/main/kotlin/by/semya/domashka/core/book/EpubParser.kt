package by.semya.domashka.core.book

/**
 * EPUB: zip → META-INF/container.xml → OPF (метаданные, manifest, spine) →
 * XHTML по порядку spine. Главы — по заголовкам h1–h3; если в файле заголовка
 * нет — по оглавлению (nav или NCX), иначе файл достраивается к предыдущей главе.
 */
internal object EpubParser {

    fun parse(bytes: ByteArray, fileTitle: String): RawBook {
        val files = ZipFiles.read(bytes) { name ->
            val l = name.lowercase()
            l.endsWith(".xhtml") || l.endsWith(".html") || l.endsWith(".htm") || l.endsWith(".xml") ||
                l.endsWith(".opf") || l.endsWith(".ncx")
        }
        val container = files["META-INF/container.xml"]
            ?: throw BookFormatException("Файл не похож на EPUB: нет META-INF/container.xml")
        val opfPath = MarkupTokenizer.tokenize(TextDecoding.decodeXml(container))
            .filterIsInstance<MarkupEvent.Start>()
            .firstOrNull { it.name.localName() == "rootfile" }
            ?.attrs?.get("full-path")
            ?.let { ZipFiles.resolve("", it) }
            ?: throw BookFormatException("В EPUB не указан файл описания книги (OPF)")
        val opfBytes = files[opfPath] ?: throw BookFormatException("В EPUB не найден файл описания книги: $opfPath")
        val opf = parseOpf(TextDecoding.decodeXml(opfBytes), opfPath)
        if (opf.spine.isEmpty()) throw BookFormatException("В EPUB пустой порядок чтения (spine)")

        val toc = LinkedHashMap<String, String>() // путь файла → название главы из оглавления
        opf.navPath?.let { files[it] }?.let { readNav(TextDecoding.decodeXml(it), opf.navPath!!, toc) }
        if (toc.isEmpty()) opf.ncxPath?.let { files[it] }?.let { readNcx(TextDecoding.decodeXml(it), opf.ncxPath!!, toc) }

        val chapters = ArrayList<RawChapter>()
        var counter = 0
        for (path in opf.spine) {
            val data = files[path] ?: continue
            val blocks = HtmlBlocks.parse(TextDecoding.decodeXml(data))
            if (blocks.isEmpty()) continue

            var title: String? = null
            var paragraphs = ArrayList<String>()
            var startedByHeading = false

            fun finish() {
                if (paragraphs.isNotEmpty()) {
                    counter++
                    chapters.add(RawChapter(title ?: toc[path]?.takeIf { it.isNotBlank() } ?: "Часть $counter", paragraphs))
                }
                paragraphs = ArrayList()
            }

            // Титульный лист, обложка с подписью: без заголовка, вне оглавления и почти без слов
            val hasHeading0 = blocks.any { it is HtmlBlock.Heading }
            if (!hasHeading0 && path !in toc && blocks.sumOf { FragmentSplitter.words((it as HtmlBlock.Paragraph).text) } < 8) continue

            // Файл без заголовков и без записи в оглавлении — продолжение предыдущей главы
            val hasHeading = blocks.any { it is HtmlBlock.Heading }
            if (!hasHeading && path !in toc && chapters.isNotEmpty()) {
                val prev = chapters.removeAt(chapters.size - 1)
                chapters.add(RawChapter(prev.title, prev.paragraphs + blocks.map { (it as HtmlBlock.Paragraph).text }))
                continue
            }

            for (b in blocks) {
                when (b) {
                    is HtmlBlock.Heading -> {
                        if (paragraphs.isNotEmpty()) {
                            finish()
                            title = b.text
                        } else {
                            // подряд идущие заголовки без текста: берём последний, предыдущий склеиваем
                            title = if (startedByHeading && title != null) title + ". " + b.text else b.text
                        }
                        startedByHeading = true
                    }
                    is HtmlBlock.Paragraph -> paragraphs.add(b.text)
                }
            }
            finish()
        }
        if (chapters.isEmpty()) throw BookFormatException("В EPUB не нашлось текста")
        return RawBook(opf.title ?: fileTitle, opf.author, opf.language, chapters)
    }

    private class Opf(
        val title: String?, val author: String?, val language: String?,
        val spine: List<String>, val navPath: String?, val ncxPath: String?,
    )

    private fun parseOpf(text: String, opfPath: String): Opf {
        class Item(val href: String, val type: String, val props: String)
        val manifest = LinkedHashMap<String, Item>()
        val spineIds = ArrayList<Pair<String, Boolean>>()
        var spineToc: String? = null
        var title: String? = null
        var lang: String? = null
        val creators = ArrayList<String>()
        var current: String? = null
        val buf = StringBuilder()
        for (ev in MarkupTokenizer.tokenize(text)) {
            when (ev) {
                is MarkupEvent.Start -> {
                    val n = ev.name.localName()
                    when (n) {
                        "item" -> ev.attrs["id"]?.let { id ->
                            manifest[id] = Item(ev.attrs["href"] ?: "", ev.attrs["media-type"] ?: "", ev.attrs["properties"] ?: "")
                        }
                        "spine" -> spineToc = ev.attrs["toc"]
                        "itemref" -> ev.attrs["idref"]?.let { spineIds.add(it to (ev.attrs["linear"] != "no")) }
                        "title", "creator", "language" -> if (!ev.selfClosing) {
                            current = n
                            buf.setLength(0)
                        }
                    }
                }
                is MarkupEvent.End -> {
                    val n = ev.name.localName()
                    if (n == current) {
                        val t = normalizeSpace(buf.toString())
                        if (t.isNotEmpty()) when (n) {
                            "title" -> if (title == null) title = t
                            "creator" -> creators.add(t)
                            "language" -> if (lang == null) lang = t
                        }
                        current = null
                    }
                }
                is MarkupEvent.Text -> if (current != null) buf.append(ev.text)
            }
        }
        fun path(item: Item) = ZipFiles.resolve(opfPath, item.href)
        val spine = spineIds.mapNotNull { (id, _) -> manifest[id] }
            .filter { it.type.contains("html", ignoreCase = true) || it.type.contains("xml", ignoreCase = true) && !it.type.contains("ncx") }
            .map(::path)
        val nav = manifest.values.firstOrNull { it.props.split(' ').contains("nav") }?.let(::path)
        val ncx = (spineToc?.let { manifest[it] } ?: manifest.values.firstOrNull { it.type.contains("ncx") })?.let(::path)
        return Opf(title, creators.firstOrNull(), lang, spine, nav, ncx)
    }

    /** nav.xhtml: ссылки внутри `<nav epub:type="toc">` (или первого nav). */
    private fun readNav(text: String, navPath: String, out: MutableMap<String, String>) {
        var navDepth = 0
        var inToc = false
        var href: String? = null
        val buf = StringBuilder()
        val events = MarkupTokenizer.tokenize(text)
        val hasTocNav = events.any { it is MarkupEvent.Start && it.name == "nav" && (it.attrs.attrLocal("type")?.contains("toc") == true) }
        for (ev in events) {
            when (ev) {
                is MarkupEvent.Start -> {
                    if (ev.name == "nav") {
                        navDepth++
                        if (!hasTocNav || ev.attrs.attrLocal("type")?.contains("toc") == true) inToc = true
                    } else if (ev.name == "a" && inToc) {
                        href = ev.attrs["href"]
                        buf.setLength(0)
                    }
                }
                is MarkupEvent.End -> {
                    if (ev.name == "nav") {
                        navDepth--
                        if (navDepth == 0) inToc = false
                    } else if (ev.name == "a" && href != null) {
                        val t = normalizeSpace(buf.toString())
                        if (t.isNotEmpty()) out.putIfAbsent(ZipFiles.resolve(navPath, href!!), t)
                        href = null
                    }
                }
                is MarkupEvent.Text -> if (href != null) buf.append(ev.text)
            }
        }
    }

    /** NCX: navPoint → navLabel/text + content@src. */
    private fun readNcx(text: String, ncxPath: String, out: MutableMap<String, String>) {
        val labels = ArrayList<String?>() // стек navPoint: метка
        var inLabelText = false
        val buf = StringBuilder()
        for (ev in MarkupTokenizer.tokenize(text)) {
            when (ev) {
                is MarkupEvent.Start -> when (ev.name.localName()) {
                    "navpoint" -> labels.add(null)
                    "text" -> if (labels.isNotEmpty()) {
                        inLabelText = true
                        buf.setLength(0)
                    }
                    "content" -> if (labels.isNotEmpty()) {
                        val label = labels.last()
                        val src = ev.attrs["src"]
                        if (label != null && src != null) out.putIfAbsent(ZipFiles.resolve(ncxPath, src), label)
                    }
                }
                is MarkupEvent.End -> when (ev.name.localName()) {
                    "navpoint" -> if (labels.isNotEmpty()) labels.removeAt(labels.size - 1)
                    "text" -> if (inLabelText) {
                        inLabelText = false
                        if (labels.isNotEmpty() && labels.last() == null) labels[labels.size - 1] = normalizeSpace(buf.toString())
                    }
                }
                is MarkupEvent.Text -> if (inLabelText) buf.append(ev.text)
            }
        }
    }
}
