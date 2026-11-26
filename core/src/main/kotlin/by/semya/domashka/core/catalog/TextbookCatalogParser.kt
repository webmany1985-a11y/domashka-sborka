package by.semya.domashka.core.catalog

import by.semya.domashka.core.Language

/**
 * Разбор HTML портала e-padruchnik.adu.by: список учебников (таблица
 * `#booklist`, строки `<tr book-id="977">`: ступень, класс, год, язык
 * обучения, «название + авторы» через `<br>`) и номер последней страницы
 * списка (`#btn-last data-page`). Если разметка не та — [TextbookSourceException]
 * с текстом для экрана: приложение не падает и не показывает пустой список
 * вместо ошибки.
 */
object TextbookCatalogParser {
    const val CHANGED = "Портал учебников изменил устройство страниц, список прочитать не удалось. Приложению нужно обновление."

    private val TABLE = Regex("""<table[^>]*\bid\s*=\s*["']booklist["']""", RegexOption.IGNORE_CASE)
    private val ROW = Regex("""<tr\b[^>]*\bbook-id\s*=\s*["']?(\d+)["']?[^>]*>(.*?)</tr>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val CELL = Regex("""<td\b[^>]*>(.*?)</td>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val BOLD = Regex("""<b\b[^>]*>(.*?)</b>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val BR = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val TAGS = Regex("""<[^>]*>""")
    private val LAST = Regex("""<a\b[^>]*\bid\s*=\s*["']btn-last["'][^>]*>""", RegexOption.IGNORE_CASE)
    private val DATA_PAGE = Regex("""data-page\s*=\s*["']?(\d+)""", RegexOption.IGNORE_CASE)

    /** Слова, по которым название без і и ў всё же белорусское («Беларуская мова: вучэбны дапаможнік»). */
    private val BELARUSIAN_WORDS = Regex("""беларуск|вучэбн|падручнік|дапаможнік|хрэстамат|навучання""", RegexOption.IGNORE_CASE)

    /**
     * @param page номер страницы списка, который запрашивали (с 0): в самом ответе он лежит в скрытом поле.
     * @throws TextbookSourceException разметка не похожа на список портала
     */
    fun parseList(html: String, page: Int = 0): TextbookPage {
        if (!TABLE.containsMatchIn(html)) throw TextbookSourceException(CHANGED)
        val items = ArrayList<TextbookEntry>()
        for (row in ROW.findAll(html)) {
            val cells = CELL.findAll(row.groupValues[2]).map { it.groupValues[1] }.toList()
            if (cells.size < 5) throw TextbookSourceException(CHANGED)
            val (title, authors) = splitTitle(cells[4])
            if (title.isEmpty()) throw TextbookSourceException(CHANGED)
            val teaching = text(cells[3])
            items.add(
                TextbookEntry(
                    id = row.groupValues[1],
                    title = title,
                    authors = authors,
                    year = text(cells[2]).toIntOrNull(),
                    grade = text(cells[1]).toIntOrNull(),
                    teachingLanguage = teaching,
                    language = languageOf(title),
                ),
            )
        }
        val last = LAST.find(html)?.let { DATA_PAGE.find(it.value)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
        return TextbookPage(items, page, maxOf(last, page))
    }

    /** Язык текста по названию: і и ў бывают только в белорусском. */
    fun languageOf(title: String): Language =
        if (title.any { it == 'і' || it == 'І' || it == 'ў' || it == 'Ў' } || BELARUSIAN_WORDS.containsMatchIn(title)) Language.BE else Language.RU

    private fun splitTitle(cell: String): Pair<String, String> {
        val bold = BOLD.find(cell)
        if (bold != null) {
            val title = text(bold.groupValues[1])
            val rest = text(cell.substring(bold.range.last + 1).replaceFirst(BR, " "))
            return title to rest
        }
        val parts = cell.split(BR, limit = 2)
        return text(parts[0]) to text(parts.getOrNull(1).orEmpty())
    }

    private fun text(html: String): String = decode(TAGS.replace(html, " ")).replace(Regex("""\s+"""), " ").trim()

    private val ENTITY = Regex("""&(#x[0-9a-fA-F]+|#\d+|[a-zA-Z]+);""")

    private fun decode(s: String): String = ENTITY.replace(s) { m ->
        val e = m.groupValues[1]
        when {
            e.startsWith("#x") -> e.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
            e.startsWith("#") -> e.substring(1).toIntOrNull()?.let { String(Character.toChars(it)) } ?: m.value
            else -> when (e) {
                "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
                "laquo" -> "«"; "raquo" -> "»"; "ndash" -> "–"; "mdash" -> "—"
                else -> m.value
            }
        }
    }
}
