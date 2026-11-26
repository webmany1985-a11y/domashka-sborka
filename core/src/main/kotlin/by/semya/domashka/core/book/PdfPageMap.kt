package by.semya.domashka.core.book

/** Адрес отрывка в книге: глава и отрывок в ней (с 0). */
data class FragmentAddress(val chapter: Int, val fragment: Int)

/**
 * Связь страниц PDF (индекс с 0) с отрывками и печатными номерами — для просмотра книги страницами.
 *
 * Отрывок учебника с портала — одна страница PDF; у него [BookFragment.pdfPage] и [BookFragment.pageLabel].
 * У книг, скачанных до просмотра, [BookFragment.pdfPage] есть только у страниц без текста: остальные
 * определяются сдвигом от такой страницы (в учебнике отрывки идут по страницам подряд). Обычный PDF без
 * печатных номеров: страницы с текстом отрывкам не соответствуют (отрывок — абзац), для них адреса нет.
 */
class PdfPageMap(chapters: List<BookChapter>) {
    private val byPage = HashMap<Int, FragmentAddress>()
    private val labelByPage = HashMap<Int, String>()
    private val pageByAddress = HashMap<FragmentAddress, Int>()
    private val pageByLabel = HashMap<String, Int>()

    /** У книги есть печатные номера страниц. */
    val hasLabels: Boolean

    init {
        val flat = chapters.flatMapIndexed { c, ch -> ch.fragments.mapIndexed { f, fr -> Triple(c, f, fr) } }
        hasLabels = flat.any { it.third.pageLabel != null }
        val shift = if (hasLabels) {
            flat.withIndex().firstOrNull { it.value.third.pdfPage != null }?.let { it.value.third.pdfPage!! - it.index }
        } else null
        flat.forEachIndexed { k, (c, f, fr) ->
            val page = fr.pdfPage ?: shift?.let { it + k }
            if (page != null && page >= 0) {
                val address = FragmentAddress(c, f)
                byPage.putIfAbsent(page, address)
                pageByAddress.putIfAbsent(address, page)
                fr.pageLabel?.trim()?.takeIf { it.isNotEmpty() }?.let { label ->
                    labelByPage.putIfAbsent(page, label)
                    pageByLabel.putIfAbsent(normalize(label), page)
                }
            }
        }
    }

    fun fragmentOfPage(page: Int): FragmentAddress? = byPage[page]

    fun pageOfFragment(chapter: Int, fragment: Int): Int? = pageByAddress[FragmentAddress(chapter, fragment)]

    /** Печатный номер страницы PDF; null — не известен. */
    fun labelOfPage(page: Int): String? = labelByPage[page]

    /** Страница PDF по печатному номеру; null — такого номера в книге нет. */
    fun pageOfLabel(number: Int): Int? = pageByLabel[number.toString()]

    private fun normalize(label: String): String = label.toIntOrNull()?.toString() ?: label
}
