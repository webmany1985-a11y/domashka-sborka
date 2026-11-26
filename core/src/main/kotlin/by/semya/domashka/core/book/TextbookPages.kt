package by.semya.domashka.core.book

/**
 * PDF-учебник по страницам. Задание в школе дают страницами («стр. 12–13»),
 * поэтому у такого PDF каждая страница — один отрывок с печатным номером
 * ([BookFragment.pageLabel]); вопросы учебника отделены от текста.
 *
 * Вход — текст страниц в том виде, как его отдаёт :app (storage/PdfSupport,
 * PageLayout): строки страницы, слева столько пробелов, на сколько половин
 * кегля строка отступает от левого края, разрыв колонок — '\t'.
 *
 * Учебником PDF считается, если на большинстве текстовых страниц найден
 * печатный номер (отдельная строка из цифр у верхнего или нижнего края,
 * номера идут подряд со сдвигом, одним на всю книгу; без сдвига нужна ещё строка
 * правообладателя на страницах) и страница небольшая
 * (медиана до [MAX_MEDIAN_WORDS] слов) — у романа с номерами страниц абзацы
 * по-прежнему делятся на отрывки обычным порядком ([PdfBookBuilder]).
 *
 * Очистка: строки правообладателя и колонтитулы, номер страницы, значки
 * шрифта (область частного использования), «Ђ» и подобные знаки шрифта после
 * гласной → знак ударения U+0301, мягкие переносы, переносы слов склеиваются
 * (дефис остаётся, если обе части — слова этой же книги: «давным-давно»),
 * стихи в две колонки читаются колонка за колонкой, строки стихов остаются
 * строками, абзацы текста склеиваются в одну строку.
 */
object TextbookPages {
    const val CHAPTER_PAGES = 10

    /** Метка в начале строки (до отступа): строка набрана кеглем мельче основного шрифта книги. Ставит :app. */
    const val SMALL_FONT = '\u000E'

    /**
     * Метка в начале строки (до отступа): первый знак строки набран не основным шрифтом книги
     * (полужирный номер вопроса, полужирный курсив слова в пояснении, другая гарнитура). Ставит :app.
     */
    const val OTHER_FONT = '\u000F'

    /** Столько страниц со строкой правообладателя — учебник НИО: вопросы и пояснения выделяются. */
    const val MIN_FOOTER_PAGES = 3

    /** На скольких страницах есть строка правообладателя («Правообладатель Национальный институт образования»). */
    fun footerPages(pageTexts: List<String>): Int = pageTexts.count { t ->
        t.lineSequence().any { FOOTER.matches(it.trim { c -> c.isWhitespace() || c == SMALL_FONT || c == OTHER_FONT }) }
    }

    /** Страница учебника для второклассника невелика; роман с номерами страниц сюда не попадает. */
    const val MAX_MEDIAN_WORDS = 260

    private const val ACCENT = '́'
    private val FOOTER = Regex("^(Правообладатель|Правообладатели|Праваўладальнік|Правaўладальнік)(\\s.*)?$", RegexOption.IGNORE_CASE)
    private val PAGE_NUMBER = Regex("^\\d{1,4}$")
    private val QUESTION = Regex("^(\\d{1,2})[.)]\\s+(.+)$")
    private val ORNAMENT = Regex("^[\\s*•·_~=\\-–—.]+$")
    private const val VOWELS = "аеёиоуыэюяіАЕЁИОУЫЭЮЯІaeiouAEIOU"
    private const val TERMINATORS = ".!?…»”\""
    private const val CYRILLIC_VOWELS = "аеёиоуыэюяіАЕЁИОУЫЭЮЯІ"

    /** Знаки шрифта, которые извлекаются вместо ударения. */
    private const val ACCENT_GLYPHS = "Ђ՛ˊʹ′"

    private class Line(val indent: Int, val text: String, val small: Boolean = false, val other: Boolean = false) {
        /** Набрана не основным шрифтом книги: так в учебнике выделены вопросы, задания, пояснения. */
        val marked get() = small || other

        /** Место строки на странице — для порядка вопросов и пояснений. */
        var pos = 0
    }

    private class Page(val index: Int, var lines: List<Line>) {
        var label: String? = null
        var candidate: Int? = null
    }

    /**
     * @property extras выделять вопросы и пояснения (учебник НИО: строка правообладателя на
     *   [MIN_FOOTER_PAGES]+ страницах или книга с портала); иначе всё остаётся текстом.
     * @property styled в книге есть метки шрифта у нумерованных строк — вопросы и пояснения
     *   узнаются по оформлению; без меток — резервное правило по форме пунктов.
     */
    private class Context(
        val measure: Int,
        val words: Set<String>,
        val hyphenated: Set<String>,
        val extras: Boolean,
        val styled: Boolean,
    )

    /**
     * @param fromPortal книга скачана с портала учебников: вопросы и пояснения выделяются, даже если
     *   строка правообладателя не найдена.
     * @return главы со страницами учебника или null, если PDF не похож на учебник с печатными номерами.
     */
    fun build(pageTexts: List<String>, fromPortal: Boolean = false): List<BookChapter>? {
        val pages = pageTexts.mapIndexed { i, t -> Page(i, unrollColumns(parseLines(t))) }
        val textPages = pages.filter { p -> p.lines.sumOf { l -> l.text.count { it.isLetter() } } >= PdfBookBuilder.MIN_LETTERS_FOR_TEXT }
        if (textPages.size < 3) return null

        val withFooter = stripRunning(pages, textPages.size)
        val offset = findOffset(pages, textPages.size) ?: return null
        // Номера без сдвига и без колонтитулов — обычный текст с нумерацией страниц, а не учебник
        if (offset == 0 && withFooter < 3) return null
        for (p in pages) p.label = (p.index + 1 - offset).takeIf { it >= 1 }?.toString()

        val ctx = context(pages, extras = fromPortal || withFooter >= MIN_FOOTER_PAGES)
        val built = ArrayList<Built>()
        for (p in pages) {
            val b = buildPage(p, ctx, built.lastOrNull())
            val t = b.tail
            if (t != null && built.isNotEmpty() && built.last().questions.isNotEmpty()) built[built.size - 1] = built.last().withLastQuestionTail(t)
            built.add(b)
        }

        val wordCounts = built.filter { it.hasContent }.map { b -> FragmentSplitter.words(b.text) }.sorted()
        // Предел слов на странице отделяет роман от учебника начальной школы; у учебника НИО (строка
        // правообладателя) он не нужен: страница учебника 8 класса длиннее 260 слов, и учебники алгебры,
        // белорусского языка разбирались как роман — без печатных номеров и перехода из дневника (22.10.2026)
        if (wordCounts.isEmpty()) return null
        if (withFooter < MIN_FOOTER_PAGES && wordCounts[wordCounts.size / 2] > MAX_MEDIAN_WORDS) return null

        return chapters(built)
    }

    // ---- строки страницы ----

    private fun parseLines(text: String): List<Line> {
        val out = ArrayList<Line>()
        for (line in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            var start = 0
            var small = false
            var other = false
            while (start < line.length && (line[start] == SMALL_FONT || line[start] == OTHER_FONT)) {
                if (line[start] == SMALL_FONT) small = true else other = true
                start++
            }
            val raw = line.substring(start)
            var indent = 0
            while (indent < raw.length && raw[indent] == ' ') indent++
            val body = unspace(fixChars(raw.trim { it == ' ' || it == ' ' }))
            if (body.isBlank()) continue
            out.add(Line(indent, body, small, other))
        }
        return out
    }

    /** Знаки шрифта, ударение, мягкие переносы, кодировочный мусор обложки. */
    internal fun fixChars(raw: String): String {
        val s = fixMojibake(raw)
        val sb = StringBuilder(s.length)
        for ((i, c) in s.withIndex()) {
            when {
                // хрестоматия НИО: ударение извлекается латинской «G» или «W» после гласной («ОколеGла», «ИWнда»)
                (c == 'G' || c == 'W') && sb.isNotEmpty() && sb[sb.length - 1] in CYRILLIC_VOWELS &&
                    s.getOrNull(i + 1)?.let { n -> !n.isLetter() || n in 'а'..'я' || n in "ёіў" } != false -> sb.append(ACCENT)
                c in ''..'' -> Unit // значки шрифта («словарь», «вопросы»)
                c == '­' -> Unit
                c == ' ' || c == ' ' || c == ' ' -> sb.append(' ')
                c in ACCENT_GLYPHS || c == ACCENT -> {
                    // знак ударения стоит после ударной гласной; без гласной перед ним — это не ударение
                    if (sb.isNotEmpty() && sb[sb.length - 1] in VOWELS) sb.append(ACCENT)
                }
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /** Слово вразрядку «О т г а д к и:» → «Отгадки:» (4+ одиночные буквы через пробел словами не бывают). */
    internal fun unspace(s: String): String = SPACED.replace(s) { m -> m.value.replace(" ", "") }

    /** «ËÈÒÅÐÀÒÓÐÍÎÅ» (кириллица в windows-1251, прочитанная как latin-1) → «ЛИТЕРАТУРНОЕ». */
    private fun fixMojibake(s: String): String {
        val letters = s.filter { it.isLetter() }
        if (letters.length < 4 || !letters.all { it in 'À'..'ÿ' }) return s
        return try {
            val decoded = String(s.toByteArray(Charsets.ISO_8859_1), charset("windows-1251"))
            if (decoded.filter { it.isLetter() }.all { it in 'Ѐ'..'ӿ' }) decoded else s
        } catch (e: Exception) {
            s
        }
    }

    /** Стихи в две колонки: сначала вся левая колонка, потом правая — как их читают. */
    private fun unrollColumns(lines: List<Line>): List<Line> {
        val out = ArrayList<Line>()
        var i = 0
        while (i < lines.size) {
            if ('\t' !in lines[i].text) {
                out.add(lines[i])
                i++
                continue
            }
            var j = i
            while (j < lines.size && '\t' in lines[j].text) j++
            val block = lines.subList(i, j).map { l -> l to l.text.split('\t') }
            val columns = block.maxOf { it.second.size }
            for (c in 0 until columns) {
                for ((line, parts) in block) {
                    val part = parts.getOrNull(c)?.trim().orEmpty()
                    if (part.isNotEmpty()) out.add(Line(line.indent, part, line.small, line.other))
                }
            }
            i = j
        }
        return out
    }

    // ---- колонтитулы и номера ----

    /**
     * Строки правообладателя и колонтитулы (одна и та же строка у края на многих страниц).
     * @return на скольких страницах была строка правообладателя
     */
    private fun stripRunning(pages: List<Page>, textPageCount: Int): Int {
        val counts = HashMap<String, Int>()
        for (p in pages) {
            for (l in edgeLines(p)) counts.merge(runningKey(l.text), 1, Int::plus)
        }
        val threshold = maxOf(3, textPageCount / 4)
        val running = counts.filter { (key, n) -> n >= threshold && key.length <= 80 && key != "#" }.keys
        var pagesWithFooter = 0
        for (p in pages) {
            val edge = edgeLines(p).toSet()
            val kept = p.lines.filter { l -> !FOOTER.matches(l.text) && !(l in edge && runningKey(l.text) in running) }
            if (p.lines.any { FOOTER.matches(it.text) }) pagesWithFooter++
            replaceLines(p, kept)
        }
        for (p in pages) {
            // номер страницы: отдельная строка из цифр среди двух первых или двух последних строк
            val edge = p.lines.take(2) + p.lines.takeLast(2)
            val number = p.lines.take(2).firstOrNull { PAGE_NUMBER.matches(it.text) }
                ?: p.lines.takeLast(2).lastOrNull { PAGE_NUMBER.matches(it.text) }
            if (number != null && edge.isNotEmpty()) {
                p.candidate = number.text.toInt()
                replaceLines(p, p.lines.filter { it !== number })
            }
        }
        return pagesWithFooter
    }

    private fun edgeLines(p: Page): List<Line> =
        (p.lines.take(2) + p.lines.takeLast(2)).distinct().filter { !PAGE_NUMBER.matches(it.text) }

    private fun runningKey(text: String) = text.replace(Regex("\\d+"), "#").trim().lowercase()

    private fun replaceLines(p: Page, lines: List<Line>) {
        p.lines = lines
    }

    /** Сдвиг «номер физической страницы − печатный номер», общий для книги; null — номеров нет. */
    private fun findOffset(pages: List<Page>, textPageCount: Int): Int? {
        val offsets = pages.mapNotNull { p -> p.candidate?.let { p.index + 1 - it } }
        if (offsets.size < 3) return null
        val mode = offsets.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
        if (mode.value < 3 || mode.value * 2 < textPageCount) return null
        return mode.key
    }

    // ---- слова книги ----

    private fun context(pages: List<Page>, extras: Boolean): Context {
        var markedItems = 0
        for (p in pages) for (l in p.lines) if (l.marked && QUESTION.matches(l.text)) markedItems++
        val lengths = ArrayList<Int>()
        val words = HashSet<String>()
        val hyphenated = HashSet<String>()
        for (p in pages) {
            var afterBreak = false
            for (l in p.lines) {
                if (l.text.length >= 12) lengths.add(l.text.length)
                val tokens = l.text.split(' ')
                for ((i, raw) in tokens.withIndex()) {
                    val t = token(raw)
                    if (i == 0 && afterBreak) continue // конец слова, начатого на прошлой строке
                    if (t.isEmpty()) continue
                    if (i == tokens.lastIndex && raw.endsWith("-")) continue // оборванное слово
                    if ('-' in t) hyphenated.add(t) else words.add(t)
                }
                afterBreak = l.text.endsWith("-")
            }
        }
        lengths.sort()
        val measure = if (lengths.isEmpty()) 0 else lengths[(lengths.size * 0.9).toInt().coerceAtMost(lengths.size - 1)]
        return Context(measure, words, hyphenated, extras, styled = markedItems >= 3)
    }

    private fun token(raw: String): String {
        val t = raw.filter { it != ACCENT }.trim { !it.isLetter() }.lowercase()
        return if (t.isNotEmpty() && t.all { it.isLetter() || it == '-' || it == '\'' || it == '’' }) t else ""
    }

    // ---- одна страница ----

    private class Built(
        val index: Int,
        val label: String?,
        val text: String,
        val questions: List<String>,
        val glossary: List<String>,
        val hasContent: Boolean,
        /** Страница кончилась внутри перечня заданий — следующая может его продолжить. */
        val endsInList: Boolean = false,
        /** Последний вопрос страницы оборван на её конце. */
        val endsOpen: Boolean = false,
        /** Конец вопроса прошлой страницы, стоявший в начале этой. */
        val tail: String? = null,
    ) {
        fun withLastQuestionTail(t: String): Built {
            val last = questions.last()
            val joined = if (last.endsWith("-") && t.firstOrNull()?.isLowerCase() == true) last.dropLast(1) + t else "$last $t"
            return Built(index, label, text, questions.dropLast(1) + joined, glossary, hasContent, endsInList, false, null)
        }
    }

    /** Кусок текста страницы: склеенные строки, первая строка и её место. */
    private class Chunk(val text: String, val first: Line)

    private fun buildPage(p: Page, ctx: Context, before: Built?): Built {
        val lines = p.lines.filter { !ORNAMENT.matches(it.text) && !isStray(it, ctx) }
        lines.forEachIndexed { i, l -> l.pos = i }
        // титул раздела: заголовок прописными и эпиграфы мелким курсивом, ни строки основным шрифтом —
        // стихи эпиграфа («Ой, зіма, ты — чараўніца, / Колькі радасці нясеш!») не вопросы и не пояснения
        val sectionTitle = ctx.styled && lines.isNotEmpty() && lines.none { !it.marked } && lines.any { isHeading(it.text) }
        if (!ctx.extras || sectionTitle) {
            val text = chunk(lines, ctx).joinToString("\n") { it.text }
            return Built(p.index, p.label, text, emptyList(), emptyList(), text.count { it.isLetter() } >= PdfBookBuilder.MIN_LETTERS_FOR_TEXT)
        }
        val glossary = ArrayList<Pair<Int, String>>()
        val rest = ArrayList<Line>()
        for (l in lines) if (isSyllableGloss(l.text)) glossary.add(l.pos to l.text) else rest.add(l)
        val openBefore = before?.takeIf { it.endsOpen }?.questions?.lastOrNull()
        val extracted = extractQuestions(rest, ctx, continuing = before?.endsInList == true, openBefore = openBefore)
        val textLines = extracted.text
        val questions = ArrayList(extracted.questions)
        val text = ArrayList<String>()
        val footnotes = ArrayList<String>()
        var lastTextPos = -1
        for (c in chunk(textLines, ctx)) {
            val pos = c.first.pos
            val prevQuestion = questions.filter { it.first < pos }.maxOfOrNull { it.first }
            val afterQuestions = prevQuestion != null && prevQuestion > lastTextPos
            val note = FOOTNOTE.matchEntire(c.text)?.takeIf { c.first.small }
            when {
                // сноска внизу страницы мелким шрифтом: «1 Кудель – волокна льна…» → пояснение без номера
                note != null -> {
                    glossary.add(pos to note.groupValues[2])
                    footnotes.add(note.groupValues[1])
                }
                // буквица-украшение в той же строке («…снежная гурба.А») — не часть пояснения
                isGloss(c, ctx) -> glossary.add(pos to c.text.replace(TRAILING_INITIAL, "$1"))
                isAsideTask(c, ctx) -> questions.add(pos to c.text)
                // ненумерованный вопрос сразу за вопросами учебника («Что вам показалось забавным?»)
                afterQuestions && c.text.endsWith("?") && FragmentSplitter.words(c.text) <= 30 && !isHeading(c.text) ->
                    questions.add(pos to c.text)
                else -> {
                    text.add(c.text)
                    lastTextPos = pos
                }
            }
        }
        var joined = text.joinToString("\n")
        // знак сноски у слова («прядёт кудель1.») — не часть слова, сверке чтения мешает
        for (n in footnotes.distinct()) joined = joined.replace(Regex("(?<=\\p{L}|\u0301)$n(?=[\\s.,;:!?…»)]|$)"), "")
        // «?» клетки ребуса — не вопрос
        val q = questions.sortedBy { it.first }.map { it.second.trim() }.filter { t -> t.count { it.isLetter() } >= 3 }
        val g = glossary.sortedBy { it.first }.map { it.second.trim() }.filter { it.isNotEmpty() }
        val has = joined.count { it.isLetter() } >= PdfBookBuilder.MIN_LETTERS_FOR_TEXT || q.isNotEmpty()
        return Built(p.index, p.label, joined, q, g, has, extracted.endsInList, extracted.endsOpen, extracted.tail)
    }

    /**
     * Одиночные буквы-украшения («А», «т і») — не текст. В книге с метками шрифта — только набранные
     * не основным шрифтом: короткая строка стиха «Да», «А я» основным шрифтом остаётся.
     */
    private fun isStray(line: Line, ctx: Context): Boolean {
        val text = line.text
        val short = text.length <= 3 && text.all { it.isLetter() || it == ' ' } && text.count { it.isLetter() } <= 2
        return short && (!ctx.styled || line.marked)
    }

    /** «ле-на-ва́-ла-ся — ленавалася»: слово по слогам и оно же целиком — словарик, не текст для чтения. */
    private fun isSyllableGloss(text: String): Boolean {
        val i = text.indexOf(" — ").takeIf { it > 0 } ?: return false
        val left = text.substring(0, i)
        if (left.count { it == '-' } < 1) return false
        fun letters(x: String) = x.filter { it.isLetter() }.lowercase()
        return letters(left) == letters(text.substring(i + 3))
    }

    private fun isHeading(text: String): Boolean {
        val letters = text.filter { it.isLetter() }
        return letters.length >= 2 && letters.all { it.isUpperCase() } && text.split(' ').size <= 6
    }

    // ---- вопросы ----

    /** Повелительная форма в начале задания: «Прочитайте», «Посоревнуйтесь», «Прачытайце», «Раскажыце». */
    private val IMPERATIVE_ENDINGS = listOf(
        "йте", "ите", "ьте", "йтесь", "итесь", "ьтесь",
        "йце", "іце", "ыце", "ьце", "йцеся", "іцеся", "ыцеся", "ьцеся",
    )

    private val QUESTION_WORDS = setOf(
        "что", "чем", "чём", "как", "какой", "какая", "какое", "какие", "каким", "какими", "каких", "какую", "каково",
        "почему", "зачем", "кто", "кого", "кому", "где", "куда", "откуда", "когда", "сколько", "чему", "чего", "ли", "чей", "чья", "чьи",
        "што", "як", "які", "якая", "якое", "якія", "якім", "якімі", "якіх", "якую", "чаму", "навошта", "хто", "каго", "каму",
        "дзе", "куды", "адкуль", "калі", "колькі", "ці", "чаго", "чый", "чыя", "чые",
    )

    private fun words(text: String) = text.split(' ').map { w -> w.filter { it.isLetter() }.lowercase() }.filter { it.isNotEmpty() }

    /** Задание или вопрос по форме: кончается «?», начинается повелительной формой или вопросительным словом. */
    private fun looksLikeTask(text: String): Boolean {
        val t = text.trim()
        if (t.endsWith("?")) return true
        val w = words(t)
        val first = w.firstOrNull() ?: return false
        if (first.length >= 5 && IMPERATIVE_ENDINGS.any { first.endsWith(it) }) return true
        // вопросительное слово — только вместе с «?» в тексте («Колькі радасці нясеш!» — не вопрос)
        return '?' in t && (first in QUESTION_WORDS || (w.size > 1 && first.length <= 3 && w[1] in QUESTION_WORDS)) // «О чём», «Пра што»
    }

    /** Ненумерованное задание, набранное шрифтом заданий («Ці згодны вы з Лянком?», «Прачытайце і адгадайце загадкі.»). */
    private fun isAsideTask(c: Chunk, ctx: Context): Boolean =
        ctx.styled && c.first.marked && !isHeading(c.text) && c.text.last() in ".?!…»:" && looksLikeTask(c.text) &&
            FragmentSplitter.words(c.text) <= 60

    private const val TAIL_POS = -1
    private val SPACED = Regex("(?<!\\p{L})\\p{L}(?: \\p{L}){3,}(?!\\p{L})")
    private val FOOTNOTE = Regex("^(\\d{1,2})\\s*(\\p{Lu}[^—–]{0,40}\\s[—–]\\s.+)$")
    private val TRAILING_INITIAL = Regex("([.!…])\\s?\\p{Lu}$")

    /** Пункт перечня внутри задания: «а) имя, отчество;». */
    private val LETTER_ITEM = Regex("^[а-яёіўa-z]\\)\\s.*")

    private fun startsWithImperative(text: String): Boolean {
        val first = words(text).firstOrNull() ?: return false
        return first.length >= 5 && IMPERATIVE_ENDINGS.any { first.endsWith(it) }
    }

    /**
     * Ненумерованное задание, за которым идёт перечень: «Составьте рассказ „Моя семья“ по / плану:»,
     * «Составьте рассказ по картинкам» → «1. Осень в лесу.». Строка начинается повелительной формой,
     * нумерованный пункт — не дальше третьей строки, и до него нет конца предложения
     * (строка стиха «Дайте осинке» сюда не попадает: за ней не идёт перечень).
     */
    private fun opensTaskList(lines: List<Line>, idx: Int): Boolean {
        if (!startsWithImperative(lines[idx].text)) return false
        for (j in idx until minOf(lines.size - 1, idx + 3)) {
            val t = lines[j].text
            if (t.last() in ".!?…") return false
            if (QUESTION.matches(lines[j + 1].text)) return true
        }
        return false
    }

    /**
     * Нумерованный пункт «N. …» — вопрос учебника или пункт произведения (скороговорки, загадки)?
     * В книге с метками шрифта — по оформлению: у вопросов номер набран не основным шрифтом
     * (полужирный, другая гарнитура, мельче). Без меток — по форме: вопросы, если большинство
     * пунктов списка кончается «?» или начинается повелительной формой или вопросительным словом.
     */
    private fun itemIsQuestion(lines: List<Line>, idx: Int, ctx: Context): Boolean {
        if (ctx.styled) return lines[idx].marked
        // пункты списка от idx: номера подряд, текст пункта — до следующего номера
        val items = ArrayList<StringBuilder>()
        var expect = QUESTION.matchEntire(lines[idx].text)!!.groupValues[1].toInt()
        for (j in idx until lines.size) {
            val m = QUESTION.matchEntire(lines[j].text)
            val n = m?.groupValues?.get(1)?.toInt()
            if (n == expect) {
                items.add(StringBuilder(m.groupValues[2]))
                expect++
            } else if (items.isNotEmpty() && m == null) {
                items.last().append(' ').append(lines[j].text)
            } else {
                break
            }
        }
        val tasks = items.count { looksLikeTask(it.toString()) }
        return tasks * 2 > items.size
    }

    /** Вопросы страницы; [continuing] — прошлая страница кончилась внутри перечня заданий. */
    private class Extracted(
        val text: List<Line>,
        val questions: List<Pair<Int, String>>,
        val endsInList: Boolean,
        /** Последний вопрос страницы не закончен — его конец на следующей странице. */
        val endsOpen: Boolean,
        /** Начало страницы — конец вопроса прошлой страницы; приклеивается к нему. */
        val tail: String?,
    )

    /**
     * @param openBefore последний вопрос прошлой страницы оборван («…(кошка, собака,») — первые строки
     *   страницы, продолжающие его, уходят в [Extracted.tail].
     */
    private fun extractQuestions(lines: List<Line>, ctx: Context, continuing: Boolean, openBefore: String?): Extracted {
        val text = ArrayList<Line>()
        val questions = ArrayList<Pair<Int, String>>()
        var open: StringBuilder? = null
        var openPos = 0
        var startIndent = 0
        var hang = false
        var list = false // после «…:» идут пункты плана или «По небу плывут…»
        var blockIsQuestions = false // резервное правило: решение принято для всего списка
        var last = 0
        var prev = openBefore ?: ""
        var tail: String? = null
        // внутри перечня заданий («Составьте рассказ по картинкам» → «1. Осень в лесу.» → «1. Какая пора
        // года наступила?»): каждый нумерованный пункт — задание, любого шрифта. Перечень может начаться
        // на прошлой странице: «5. Что делает ёжик?» вверху страницы.
        var taskList = continuing
        if (openBefore != null) {
            open = StringBuilder()
            openPos = TAIL_POS
            startIndent = lines.firstOrNull()?.indent ?: 0
            list = openBefore.endsWith(":")
        }
        fun close() {
            open?.let { if (openPos == TAIL_POS) tail = it.toString().trim().ifEmpty { null } else questions.add(openPos to it.toString()) }
            open = null
            list = false
            hang = false
        }
        for ((idx, line) in lines.withIndex()) {
            val m = QUESTION.matchEntire(line.text)
            if (m != null) {
                val n = m.groupValues[1].toInt()
                val cur = open
                if (taskList) {
                    close()
                    open = StringBuilder(m.groupValues[2])
                    openPos = line.pos
                    startIndent = line.indent
                    prev = line.text
                    continue
                }
                // пункт плана внутри вопроса: «8. Перескажите по плану:» → «1. Жил мальчик-Огонёк.»
                if (cur != null && (list || prev.endsWith(":")) && !(ctx.styled && line.marked)) {
                    list = true
                    glue(cur, line.text, ctx)
                    prev = line.text
                    continue
                }
                val question = if (ctx.styled && line.marked) {
                    true
                } else if (ctx.styled) {
                    false
                } else {
                    // новый список — когда прежний закрыт или номер не продолжает его
                    if (!(blockIsQuestions && n == last + 1)) blockIsQuestions = itemIsQuestion(lines, idx, ctx)
                    blockIsQuestions
                }
                last = n
                if (question) {
                    close()
                    open = StringBuilder(m.groupValues[2])
                    openPos = line.pos
                    startIndent = line.indent
                    prev = line.text
                    continue
                }
                close()
                text.add(line)
                prev = line.text
                continue
            }
            val cur = open
            if (cur != null) {
                val terminal = prev.isNotEmpty() && prev.last() in TERMINATORS
                val continues = when {
                    // строка, набранная шрифтом заданий, после законченной — новое задание, а не продолжение
                    ctx.styled && terminal && line.marked && !list -> false
                    prev.endsWith("-") -> true
                    list && LETTER_ITEM.matches(line.text) -> true
                    !terminal -> true
                    list -> line.text.endsWith("…") || line.text.endsWith(";")
                    prev.endsWith(":") -> true
                    hang && line.indent >= startIndent + 2 -> true
                    // значок «вопросы» сдвигает первые строки; их продолжение стоит там же
                    startIndent >= 4 && line.indent == startIndent -> true
                    else -> false
                }
                if (continues) {
                    // висячий отступ: продолжение вопроса сдвинуто правее номера
                    if ((prev.endsWith("-") || (!terminal && !prev.endsWith(":"))) && !list && line.indent >= startIndent + 2) hang = true
                    list = list || prev.endsWith(":")
                    glue(cur, line.text, ctx)
                    prev = line.text
                    continue
                }
                close()
            }
            taskList = false
            if (ctx.styled && opensTaskList(lines, idx)) {
                open = StringBuilder(line.text)
                openPos = line.pos
                startIndent = line.indent
                prev = line.text
                taskList = true
                continue
            }
            text.add(line)
            prev = line.text
        }
        val endsInList = taskList || (open != null && list)
        val endsOpen = open != null && openPos != TAIL_POS && prev.isNotEmpty() && prev.last() !in TERMINATORS
        close()
        return Extracted(text, questions.map { (pos, q) -> pos to q.trim() }.filter { it.second.isNotEmpty() }, endsInList, endsOpen, tail)
    }

    // ---- текст ----

    /** Строки → куски: проза склеивается в строку, строки стихов остаются отдельными. */
    private fun chunk(lines: List<Line>, ctx: Context): List<Chunk> {
        val chunks = ArrayList<Chunk>()
        var cur: StringBuilder? = null
        var first: Line? = null
        var prev: Line? = null
        for (line in lines) {
            val p = prev
            if (cur != null && p != null && shouldJoin(p, line, ctx)) {
                glue(cur, line.text, ctx)
            } else {
                if (cur != null) chunks.add(Chunk(cur.toString().trim(), first!!))
                cur = StringBuilder(line.text)
                first = line
            }
            prev = line
        }
        if (cur != null) chunks.add(Chunk(cur.toString().trim(), first!!))
        return chunks.filter { it.text.isNotEmpty() }
    }

    private fun shouldJoin(prev: Line, line: Line, ctx: Context): Boolean {
        val pt = prev.text
        val lt = line.text
        if (isHeading(pt) || isHeading(lt)) return false
        // перенос слова «мас-/ла» склеивается при любом оформлении строк (значок или буквица в начале строки)
        if (pt.endsWith("-") && pt.length >= 2 && pt[pt.length - 2].isLetter() && lt[0].isLowerCase()) return true
        // смена оформления — другой кусок: пояснение, задание, подпись не склеиваются с текстом
        if (prev.small != line.small) return false
        if (line.marked && !prev.marked) return false
        val last = pt.last()
        val terminal = last in TERMINATORS
        // мелкий шрифт (пояснение, задание) — проза: строка со строчной буквы продолжает предыдущую
        if (prev.small && !terminal && lt[0].isLowerCase()) return true
        val full = ctx.measure > 0 && pt.length >= ctx.measure * 0.82
        if (lt[0] == '—' || lt[0] == '–') return !(terminal || last == ':' || !full)
        if (terminal) return false
        // Строка без знака в конце продолжается; после запятой — только если она заполнила всю ширину
        // (иначе это строка стиха: «…и в печке дрова» после «Стираю метлой»)
        val noPunct = last.isLetterOrDigit() || last == ACCENT
        if (lt[0].isLowerCase()) return noPunct || full
        return noPunct && full // перенос перед именем или числом посреди предложения
    }

    /** Присоединяет [next] к [cur]: перенос «сло-/во» склеивается, иначе через пробел. */
    private fun glue(cur: StringBuilder, next: String, ctx: Context) {
        if (cur.isEmpty()) {
            cur.append(next)
            return
        }
        if (cur.endsWith("-") && cur.length >= 2 && cur[cur.length - 2].isLetter() && next.isNotEmpty() && next[0].isLowerCase()) {
            val head = token(cur.substring(cur.lastIndexOf(' ') + 1).dropLast(1))
            val tail = token(next.substringBefore(' '))
            if (!keepHyphen(head, tail, ctx)) cur.setLength(cur.length - 1)
            cur.append(next)
        } else {
            cur.append(' ').append(next)
        }
    }

    /** Частицы, которые пишутся через дефис: «кто-то», «скажи-ка», «хоць-небудзь». */
    private val HYPHEN_PARTICLES = setOf("то", "либо", "нибудь", "ка", "таки", "небудзь", "сьці", "колечы")

    /** Приставки: «про-/читали», «пры-/зналі» — перенос внутри слова, а не два слова через дефис. */
    private val PREFIXES = setOf("про", "пере", "при", "под", "над", "раз", "рас", "без", "бес", "пред", "пры", "пера", "пад", "праз", "роз", "воз", "вз", "абы")

    /**
     * Дефис на конце строки: перенос слова (убрать) или дефис составного слова (оставить)?
     * Оставляется, только если такое слово через дефис есть в книге целиком, правая часть — частица,
     * или обе части — самостоятельные слова книги (не приставка) и склейка в книге не встречается.
     */
    private fun keepHyphen(head: String, tail: String, ctx: Context): Boolean {
        if (head.isEmpty() || tail.isEmpty()) return false
        if ("$head-$tail" in ctx.hyphenated || "$head-$tail" == "давным-давно") return true
        if ((head + tail) in ctx.words) return false
        // «-ка» — частица после гласной или «й» («скажи-ка», «давай-ка»), а не конец слова («комнат-/ка»)
        if (tail in HYPHEN_PARTICLES && (tail != "ка" || head.last() in "аеиоуыэюяйё")) return true
        if (head in PREFIXES) return false
        return head.length >= 3 && tail.length >= 3 && head in ctx.words && tail in ctx.words
    }

    /**
     * Словарное пояснение («Вся худоба́ — все болезни.»): «слово — толкование», слово из 1–3 слов.
     * В книге с метками шрифта — только набранное не основным шрифтом: мелким кеглем или с выделенным
     * словом с ударением. Предложение произведения основным шрифтом с тире («Шпако́ўня спадабалася
     * Вераб'ю — цёплая, утульная.») пояснением не считается. Без меток — короткая строка с ударением в слове.
     */
    private fun isGloss(c: Chunk, ctx: Context): Boolean {
        val chunk = c.text
        val i = chunk.indexOf(" — ").takeIf { it > 0 } ?: chunk.indexOf(" – ").takeIf { it > 0 } ?: return false
        val head = chunk.substring(0, i)
        if (head.split(' ').size > 3 || head.none { it.isLetter() } || head[0] == '—' || head[0] == '–' || ',' in head || chunk.endsWith("?") || isHeading(chunk)) return false
        if (ctx.styled) {
            // слово с ударением («Вы́рай — …») или одно слово с заглавной («Клін — …»); пословица и примета
            // мелким шрифтом («Жураўлі ляцяць нізка — зіма блізка.»), сноска «Р. М. Міронава. — Мінск» — не пояснения
            val word = ACCENT in head || (' ' !in head.trim() && head[0].isUpperCase() && head.all { it.isLetter() || it == '-' })
            return word && head[0].isUpperCase() && "..." !in chunk && (c.first.small || (c.first.other && ACCENT in head)) &&
                FragmentSplitter.words(chunk) <= 30
        }
        return ACCENT in head && FragmentSplitter.words(chunk) <= 15
    }

    // ---- главы ----

    /** Главы — десятки печатных страниц («Страницы 11–20»); страницы без текста по краям книги отбрасываются. */
    private fun chapters(built: List<Built>): List<BookChapter> {
        val first = built.indexOfFirst { it.hasContent }
        val last = built.indexOfLast { it.hasContent }
        if (first < 0) return emptyList()
        val groups = LinkedHashMap<Int, ArrayList<Built>>()
        var key = -1
        for (b in built.subList(first, last + 1)) {
            b.label?.toIntOrNull()?.let { key = (it - 1) / CHAPTER_PAGES }
            groups.getOrPut(key) { ArrayList() }.add(b)
        }
        val result = ArrayList<BookChapter>()
        for ((_, group) in groups) {
            val labels = group.mapNotNull { it.label?.toIntOrNull() }
            val title = when {
                labels.isEmpty() -> "Начало книги"
                labels.min() == labels.max() -> "Страница ${labels.min()}"
                else -> "Страницы ${labels.min()}–${labels.max()}"
            }
            val fragments = group.map { b ->
                BookFragment(
                    text = b.text,
                    // у каждого отрывка: по нему просмотр находит страницу PDF (у текстовых — только для просмотра)
                    pdfPage = b.index,
                    pageLabel = b.label,
                    questions = b.questions,
                    glossary = b.glossary,
                )
            }
            result.add(BookChapter(title, fragments))
        }
        return result
    }
}
