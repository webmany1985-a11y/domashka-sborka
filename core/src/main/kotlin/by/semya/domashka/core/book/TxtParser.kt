package by.semya.domashka.core.book

/** TXT: кодировка UTF-8 или windows-1251; главы — по строкам «Глава N», «Часть N», «Chapter N». */
internal object TxtParser {
    /** «Глава 3», «Глава III. Начало», «Часть первая», «Chapter 2» — короткая строка. */
    private val HEADING = Regex(
        """^(глава|часть|раздел|chapter|part|кніга|частка|раздзел)\s+(\d+|[IVXLC]+|[а-яёіўa-z]+(ая|ый|ий|ой|ое|ья|яя|ая|ша|га|ці))(\s|[.:)\-–—]|$).{0,50}$""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(bytes: ByteArray, fileTitle: String): RawBook {
        // Разбор — в отдельной функции: после неё и байты, и декодированный текст не нужны
        val chapters = extract(TextDecoding.decode(bytes), fileTitle)
        if (chapters.isEmpty()) throw BookFormatException("В файле нет текста")
        return RawBook(fileTitle, null, null, chapters)
    }

    private inline fun forEachLine(text: String, action: (start: Int, end: Int) -> Unit) {
        var i = 0
        val n = text.length
        while (i <= n) {
            var e = text.indexOf('\n', i)
            if (e < 0) e = n
            var end = e
            if (end > i && text[end - 1] == '\r') end--
            action(i, end)
            i = e + 1
        }
    }

    private fun isBlank(text: String, s: Int, e: Int): Boolean {
        for (i in s until e) if (!text[i].isWhitespace()) return false
        return true
    }

    private fun isHeading(text: String, s: Int, e: Int): Boolean {
        var a = s
        var b = e
        while (a < b && text[a].isWhitespace()) a++
        while (b > a && text[b - 1].isWhitespace()) b--
        val len = b - a
        if (len == 0 || len > 60) return false
        return HEADING.matches(text.subSequence(a, b))
    }

    private fun extract(text: String, fileTitle: String): List<RawChapter> {
        if (text.isBlank()) throw BookFormatException("Файл пуст: в нём нет текста")

        // Проход 1: есть ли пустые строки между абзацами и какая ширина строки
        var hasBlank = false
        var pendingBlank = false
        var seenBody = false
        var lastWasHeading = false
        val histogram = IntArray(WIDTH_CAP + 1)
        var bodyLines = 0
        forEachLine(text) { s, e ->
            if (isBlank(text, s, e)) {
                pendingBlank = true
            } else {
                val heading = isHeading(text, s, e)
                if (pendingBlank && seenBody && !lastWasHeading && !heading) hasBlank = true
                pendingBlank = false
                lastWasHeading = heading
                if (!heading) {
                    seenBody = true
                    var a = s
                    var b = e
                    while (a < b && text[a].isWhitespace()) a++
                    while (b > a && text[b - 1].isWhitespace()) b--
                    histogram[minOf(b - a, WIDTH_CAP)]++
                    bodyLines++
                }
            }
        }
        // Типичная ширина — 90-й процентиль, чтобы одна длинная строка не ломала правило «короткая строка»
        var width = 0
        if (bodyLines > 0) {
            var acc = 0
            val target = (bodyLines * 0.9).toInt()
            for (len in 0..WIDTH_CAP) {
                acc += histogram[len]
                if (acc >= target) {
                    width = len
                    break
                }
            }
        }

        // Стихи: типичная строка короткая — строки не склеиваем (стих читают по строкам)
        val verse = bodyLines > 0 && width in 1 until VERSE_WIDTH

        // Проход 2: абзацы и главы
        val chapters = ArrayList<RawChapter>()
        var title: String? = null
        var paragraphs = ArrayList<String>()
        val reflow = if (hasBlank) {
            // абзацы разделены пустыми строками: внутри абзаца строки просто склеиваются
            ParagraphReflow(0, indentStartsParagraph = false, dashStartsParagraph = false, verse = verse) { paragraphs.add(it) }
        } else {
            ParagraphReflow(width, indentStartsParagraph = true, verse = verse) { paragraphs.add(it) }
        }
        fun flushChapter() {
            reflow.end()
            if (paragraphs.isNotEmpty()) chapters.add(RawChapter(title ?: fileTitle, paragraphs))
            paragraphs = ArrayList()
        }
        forEachLine(text) { s, e ->
            when {
                isBlank(text, s, e) -> if (hasBlank) reflow.end()
                isHeading(text, s, e) -> {
                    flushChapter()
                    title = text.substring(s, e).trim()
                }
                else -> reflow.add(text.subSequence(s, e))
            }
        }
        flushChapter()
        return chapters
    }

    private const val WIDTH_CAP = 200

    /** Типичная строка короче — файл похож на стихи. */
    private const val VERSE_WIDTH = 45
}
