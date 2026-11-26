package by.semya.domashka.core.book

/**
 * Деление главы на отрывки для одного занятия: порядка 80–200 слов, по
 * границам абзацев, а слишком длинный абзац — по границам предложений
 * (предложение не разрывается никогда, даже если оно длиннее предела).
 * Короткая глава (до [MAX_WORDS] слов, например стих) — один отрывок.
 * Заголовок главы сюда не передаётся и в отрывок не входит.
 */
object FragmentSplitter {
    const val MIN_WORDS = 80
    const val TARGET_WORDS = 130
    const val MAX_WORDS = 200

    /** Остаток короче [MIN_WORDS] присоединяется к предыдущему отрывку, если вместе не больше этого. */
    private const val MERGE_LIMIT = MAX_WORDS + 50

    private val SENTENCE_BREAK = Regex("""(?<=[.!?…]["»”’)]?)\s+(?=["«„“(—–-]?\s?[А-ЯЁІЎA-Z0-9])""")

    fun split(paragraphs: List<String>): List<BookFragment> {
        val clean = paragraphs.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return emptyList()
        if (clean.sumOf(::words) <= MAX_WORDS) return listOf(BookFragment(clean.joinToString("\n")))

        // Единицы: абзац целиком или (если он длинный) группы предложений
        val units = ArrayList<Pair<String, Int>>()
        for (p in clean) {
            val w = words(p)
            if (w <= MAX_WORDS) units.add(p to w) else splitLongParagraph(p).forEach { units.add(it to words(it)) }
        }

        val result = ArrayList<Pair<StringBuilder, Int>>()
        var cur = StringBuilder()
        var curWords = 0
        for ((text, w) in units) {
            if (curWords > 0 && (curWords + w > MAX_WORDS || curWords >= TARGET_WORDS)) {
                result.add(cur to curWords)
                cur = StringBuilder()
                curWords = 0
            }
            if (cur.isNotEmpty()) cur.append('\n')
            cur.append(text)
            curWords += w
        }
        if (curWords > 0) result.add(cur to curWords)

        // Короткий хвост — к предыдущему
        if (result.size >= 2) {
            val (lastText, lastWords) = result.last()
            val (prevText, prevWords) = result[result.size - 2]
            if (lastWords < MIN_WORDS && prevWords + lastWords <= MERGE_LIMIT) {
                result.removeAt(result.size - 1)
                result[result.size - 1] = StringBuilder(prevText).append('\n').append(lastText) to (prevWords + lastWords)
            }
        }
        return result.map { BookFragment(it.first.toString()) }
    }

    /** Длинный абзац → куски по предложениям, каждый около [TARGET_WORDS] слов. */
    private fun splitLongParagraph(p: String): List<String> {
        val sentences = p.split(SENTENCE_BREAK).filter { it.isNotBlank() }
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var curWords = 0
        for (s in sentences) {
            val w = words(s)
            if (curWords > 0 && (curWords + w > MAX_WORDS || curWords >= TARGET_WORDS)) {
                out.add(cur.toString())
                cur.setLength(0)
                curWords = 0
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(s)
            curWords += w
        }
        if (curWords > 0) out.add(cur.toString())
        return out
    }

    fun words(s: String): Int {
        var count = 0
        var inWord = false
        for (c in s) {
            if (c.isWhitespace()) inWord = false
            else if (!inWord) {
                inWord = true
                count++
            }
        }
        return count
    }
}
