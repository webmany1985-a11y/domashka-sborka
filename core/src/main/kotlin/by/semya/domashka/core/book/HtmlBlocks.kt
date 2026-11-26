package by.semya.domashka.core.book

/** Блок XHTML: заголовок h1–h3 или абзац. */
internal sealed interface HtmlBlock {
    data class Heading(val level: Int, val text: String) : HtmlBlock
    data class Paragraph(val text: String) : HtmlBlock
}

/** Разбор страницы XHTML книги в блоки (заголовки и абзацы). */
internal object HtmlBlocks {
    private val BLOCK_TAGS = setOf(
        "p", "div", "li", "blockquote", "pre", "tr", "td", "th", "section", "article",
        "h1", "h2", "h3", "h4", "h5", "h6", "dd", "dt", "figcaption", "caption", "ul", "ol", "table",
    )
    private val SKIP_TAGS = setOf("head", "script", "style", "svg", "math", "nav")

    fun parse(xhtml: String): List<HtmlBlock> {
        val out = ArrayList<HtmlBlock>()
        val buf = StringBuilder()
        var skipDepth = 0
        var skipName = ""
        var headingLevel = 0

        fun flush() {
            val t = normalizeSpace(buf.toString())
            buf.setLength(0)
            if (t.isEmpty()) return
            if (headingLevel in 1..3) out.add(HtmlBlock.Heading(headingLevel, t)) else out.add(HtmlBlock.Paragraph(t))
        }

        for (ev in MarkupTokenizer.tokenize(xhtml)) {
            when (ev) {
                is MarkupEvent.Start -> {
                    val name = ev.name.localName()
                    if (skipDepth > 0) {
                        if (name == skipName && !ev.selfClosing) skipDepth++
                        continue
                    }
                    if (name in SKIP_TAGS && !ev.selfClosing) {
                        flush()
                        skipDepth = 1
                        skipName = name
                        continue
                    }
                    if (name == "br") {
                        buf.append(NEWLINE_MARK)
                    } else if (name in BLOCK_TAGS) {
                        flush()
                        headingLevel = if (name.length == 2 && name[0] == 'h' && name[1] in '1'..'6') name[1] - '0' else 0
                    }
                }
                is MarkupEvent.End -> {
                    val name = ev.name.localName()
                    if (skipDepth > 0) {
                        if (name == skipName) skipDepth--
                        continue
                    }
                    if (name in BLOCK_TAGS) {
                        flush()
                        headingLevel = 0
                    }
                }
                is MarkupEvent.Text -> if (skipDepth == 0) buf.append(ev.text)
            }
        }
        flush()
        return out
    }
}
