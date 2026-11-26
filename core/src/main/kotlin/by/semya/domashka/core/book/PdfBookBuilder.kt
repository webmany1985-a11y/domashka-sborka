package by.semya.domashka.core.book

/**
 * PDF → главы и отрывки по тексту страниц. Извлечение текста — в :app
 * (нужен Android), здесь — вся логика, проверяемая на JVM:
 * - страница без текстового слоя (скан) — отрывок `BookFragment("", pdfPage = N)`,
 *   текст с неё получит модель по картинке;
 * - переносы строк внутри абзаца склеиваются, перенос слова «сло-\nво» убирается;
 * - главы — группы по [PAGES_PER_CHAPTER] страниц («Страницы 1–10»), потому
 *   что структуры глав у PDF нет;
 * - PDF-учебник с печатными номерами страниц — отдельный порядок, см. [TextbookPages]:
 *   страница = отрывок с печатным номером, вопросы учебника отдельно.
 */
object PdfBookBuilder {
    const val PAGES_PER_CHAPTER = 10

    /** Меньше стольких букв на странице — считаем её сканом. */
    const val MIN_LETTERS_FOR_TEXT = 20

    /** Конец предложения: после него страницу и главу резать можно. */
    private const val TERMINATORS = ".!?…»”\""

    /**
     * @param pageTexts текст каждой страницы по порядку (пустая строка — текста нет); номера страниц с 0.
     * @param fromPortal книга с портала учебников: вопросы и пояснения выделяются (см. [TextbookPages.build]).
     * Страница, оборвавшая предложение, продолжается на следующей: абзацы склеиваются, а на границе
     * глав незаконченный хвост переходит в следующую главу — предложение не рвётся между главами.
     */
    fun build(pageTexts: List<String>, fromPortal: Boolean = false): List<BookChapter> {
        TextbookPages.build(pageTexts, fromPortal)?.let { return it } // учебник с печатными номерами — по страницам
        // метки шрифта (их ставит построчное извлечение учебника) обычному порядку не нужны
        @Suppress("NAME_SHADOWING")
        val pageTexts = pageTexts.map { t -> t.filter { it != TextbookPages.SMALL_FONT && it != TextbookPages.OTHER_FONT } }
        val chapters = ArrayList<BookChapter>()
        var fragments = ArrayList<BookFragment>()
        val pending = ArrayList<String>()
        var chapterStart = 0
        var pagesInChapter = 0

        fun flushText() {
            if (pending.isNotEmpty()) {
                fragments.addAll(FragmentSplitter.split(pending))
                pending.clear()
            }
        }

        fun closeChapter(lastPage: Int, carryTail: Boolean) {
            var tail: String? = null
            if (carryTail && pending.isNotEmpty() && !endsSentence(pending.last())) {
                val last = pending.removeAt(pending.size - 1)
                val cut = lastSentenceEnd(last)
                if (cut > 0) {
                    pending.add(last.substring(0, cut).trim())
                    tail = last.substring(cut).trim()
                } else {
                    tail = last
                }
            }
            flushText()
            if (fragments.isNotEmpty()) {
                val title = if (lastPage == chapterStart) "Страница ${chapterStart + 1}" else "Страницы ${chapterStart + 1}–${lastPage + 1}"
                chapters.add(BookChapter(title, fragments))
            }
            fragments = ArrayList()
            if (tail != null) pending.add(tail)
            chapterStart = lastPage + 1
            pagesInChapter = 0
        }

        for (page in pageTexts.indices) {
            if (pagesInChapter >= PAGES_PER_CHAPTER) {
                // Хвост переносим, только если следующая страница с текстом (продолжит предложение)
                closeChapter(page - 1, carryTail = hasText(pageTexts[page]))
            }
            val text = pageTexts[page]
            if (hasText(text)) {
                val paras = paragraphs(text).toMutableList()
                if (paras.isNotEmpty() && pending.isNotEmpty() && !endsSentence(pending.last()) && paras[0][0].isLowerCase()) {
                    pending[pending.size - 1] = pending.last() + " " + paras.removeAt(0)
                }
                pending.addAll(paras)
            } else {
                flushText()
                fragments.add(BookFragment(text = "", pdfPage = page))
            }
            pagesInChapter++
        }
        closeChapter(pageTexts.size - 1, carryTail = false)
        return chapters
    }

    private fun endsSentence(p: String): Boolean = p.isNotEmpty() && p.last() in TERMINATORS

    /** Индекс начала последнего предложения абзаца; 0 или меньше — предложение одно. */
    private fun lastSentenceEnd(p: String): Int {
        for (i in p.length - 2 downTo 1) {
            if (p[i] == ' ' && p[i - 1] in TERMINATORS) return i + 1
        }
        return -1
    }

    fun hasText(pageText: String): Boolean = pageText.count { it.isLetter() } >= MIN_LETTERS_FOR_TEXT

    /** Абзацы из текста страницы, как его отдаёт извлекатель (строки по ширине страницы). */
    fun paragraphs(pageText: String): List<String> {
        val lines = pageText.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val maxLen = lines.maxOfOrNull { it.trim().length } ?: 0
        val out = ArrayList<String>()
        val reflow = ParagraphReflow(maxLen, indentStartsParagraph = false) { out.add(it) }
        for (line in lines) {
            val t = line.trim()
            if (t.length <= 4 && t.isNotEmpty() && t.all { it.isDigit() }) continue // номер страницы
            if (t.isEmpty()) reflow.end() else reflow.add(line)
        }
        reflow.end()
        return out
    }
}
