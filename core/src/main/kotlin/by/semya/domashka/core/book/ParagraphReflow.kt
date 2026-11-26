package by.semya.domashka.core.book

/**
 * Сборка абзацев из строк, поделённых по ширине (TXT без пустых строк, текст
 * страницы PDF). Строки склеиваются; новый абзац — по строке с отступом
 * ([indentStartsParagraph]), по реплике с тире и по короткой строке, которой
 * закончилось предложение ([maxLen] — типичная ширина строки; 0 — правило
 * выключено). Перенос слова «сло-\nво» склеивается.
 * [verse] — стихи: строки не склеиваются, а остаются строками (перенос
 * через NEWLINE_MARK), чтобы ребёнок читал стих по строкам.
 */
internal class ParagraphReflow(
    private val maxLen: Int,
    private val indentStartsParagraph: Boolean,
    private val dashStartsParagraph: Boolean = true,
    private val verse: Boolean = false,
    private val onParagraph: (String) -> Unit,
) {
    private val cur = StringBuilder()
    private var prevLen = 0

    /** Конец абзаца (пустая строка, заголовок, конец текста). */
    fun end() {
        if (cur.isNotEmpty()) {
            val t = normalizeSpace(cur.toString())
            if (t.isNotEmpty()) onParagraph(t)
        }
        cur.setLength(0)
        prevLen = 0
    }

    /** Непустая строка: [raw] — с отступом, как в файле. */
    fun add(raw: CharSequence) {
        var s = 0
        var e = raw.length
        while (s < e && raw[s].isWhitespace()) s++
        while (e > s && raw[e - 1].isWhitespace()) e--
        if (s == e) return
        val indented = indentStartsParagraph && hasIndent(raw, s)
        val line = raw.subSequence(s, e)

        if (cur.isNotEmpty()) {
            val last = cur[cur.length - 1]
            val dash = dashStartsParagraph &&
                (line[0] == '—' || line[0] == '–' || (line[0] == '-' && line.length > 1 && line[1] == ' '))
            val shortEnd = !verse && maxLen > 0 && prevLen < maxLen * 0.6 && last in ".!?…»”\""
            if (indented || dash || shortEnd) end()
        }
        if (cur.isNotEmpty() && verse) {
            cur.append(NEWLINE_MARK)
        } else if (cur.isNotEmpty()) {
            val last = cur[cur.length - 1]
            if (last == '-' && line[0].isLowerCase() && cur.length >= 2 && cur[cur.length - 2].isLetter()) {
                cur.setLength(cur.length - 1) // перенос слова
            } else {
                cur.append(' ')
            }
        }
        cur.append(line)
        prevLen = line.length
    }

    private fun hasIndent(raw: CharSequence, firstNonSpace: Int): Boolean {
        if (firstNonSpace == 0) return false
        var spaces = 0
        for (i in 0 until firstNonSpace) {
            val c = raw[i]
            if (c == '\t' || c == ' ' || c == '　') return true
            if (c == ' ') spaces++
        }
        return spaces >= 2
    }
}
