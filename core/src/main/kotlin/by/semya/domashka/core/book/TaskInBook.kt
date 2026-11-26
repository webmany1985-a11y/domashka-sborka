package by.semya.domashka.core.book

/**
 * Где в учебнике задание из дневника, если в нём нет номера страницы (задача 2026-10-22-domashka-raspisanie-uchebniki,
 * дополнение по сборке 17). Задания в schools.by чаще всего — «§10,11, упр. 82», «§12», «№105», «№1.339 в,г»
 * (журнал с телефона 22.10.2026): страница в них указана в трёх заданиях из двадцати. Поэтому задание ищется
 * по тексту учебника постранично: упражнение — по строке «Упражнение 82» / «Практыкаванне 82» / «82.» в начале
 * строки, параграф — по заголовку «§ 12» в начале строки. Упражнение ищется от страницы параграфа, если он
 * указан: номера упражнений в начале строки встречаются и в других перечнях.
 */
object TaskInBook {
    /** Что искать: параграф (первый из указанных) и номер упражнения (первый). */
    data class Refs(val paragraph: String?, val exercise: String?) {
        val isEmpty: Boolean get() = paragraph == null && exercise == null

        /** Для сообщения: «§ 12, упр. 82». */
        fun describe(): String = listOfNotNull(paragraph?.let { "§ $it" }, exercise?.let { "упр. $it" }).joinToString(", ")
    }

    private val PARAGRAPH = Regex("§\\s*(\\d+(?:\\.\\d+)?)")
    /** «п. 12» (пункт) — параграф, если знака «§» в задании нет; «пр.»/«упр.» сюда не попадают. */
    private val POINT = Regex("(?<![\\p{L}])п\\.\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
    private val EXERCISE = Regex(
        "(?<![\\p{L}\\d])(?:упражнени\\p{L}*|упр\\.?|пр\\.|практыкаванн\\p{L}*|практ\\.?|задани\\p{L}*|задач\\p{L}*|№)\\s*(\\d+(?:\\.\\d+)?)",
        RegexOption.IGNORE_CASE,
    )

    fun refs(text: String): Refs =
        Refs(
            (PARAGRAPH.find(text) ?: POINT.find(text))?.groupValues?.get(1),
            EXERCISE.find(text)?.groupValues?.get(1),
        )

    /**
     * Страница PDF (с 0) с заданием; null — не нашлось. [pages] — текст страниц PDF по номеру страницы.
     * Найден только параграф — его страница; упражнение найдено — страница упражнения.
     */
    fun find(pages: Map<Int, String>, refs: Refs, requireExercise: Boolean = false): Int? {
        if (refs.isEmpty) return null
        val ordered = pages.toSortedMap()
        val paragraphPage = refs.paragraph?.let { p -> paragraphPage(ordered, p) }
        val exercisePage = refs.exercise?.let { e ->
            val n = Regex.escape(e)
            val named = Regex(
                "(?imu)^\\s*(?:упражнение|упр\\.|практыкаванне|задание|задача|№)\\s*$n(?![\\d.]*\\d)",
            )
            // «82.» / «1.339.» в начале строки — только с номером, в котором есть точка, или после страницы параграфа
            val bare = Regex("(?m)^\\s*$n[.)]\\s")
            val from = paragraphPage ?: Int.MIN_VALUE
            val after = ordered.tailMap(from).entries
            // Сначала внутри самого параграфа (до страницы следующего «§» включительно — вопросы к параграфу бывают на
            // ней): «§ 12 Задания 3, 7» по химии находило «Задание 3» практической работы в конце книги, а вопросы
            // параграфа пронумерованы «3.» (сборка 66, проверка по всем заданиям)
            val inside = paragraphPage?.let { pp ->
                val next = refs.paragraph?.substringBefore('.')?.toIntOrNull()?.let { paragraphPage(ordered.tailMap(pp + 1), (it + 1).toString()) }
                ordered.subMap(pp, (next ?: (pp + MAX_PARAGRAPH_PAGES)) + 1).entries
            }
            inside?.firstOrNull { named.containsMatchIn(it.value) || bare.containsMatchIn(it.value) }?.key
                ?: after.firstOrNull { named.containsMatchIn(it.value) }?.key
                ?: ordered.entries.firstOrNull { named.containsMatchIn(it.value) }?.key
                ?: if (paragraphPage != null || e.contains('.') || (e.toIntOrNull() ?: 0) >= 20) after.firstOrNull { bare.containsMatchIn(it.value) }?.key else null
        }
        if (requireExercise) return exercisePage
        return exercisePage ?: paragraphPage
    }

    /**
     * Страница заголовка параграфа [p]. Строки оглавления («§ 5. Оператор цикла . . . 32») не считаются —
     * иначе «§5» открывал оглавление. Страница оглавления (три строки с отточием и больше) не просматривается
     * вовсе: длинная строка оглавления переносится («§ 12. Электризация тел. Взаимодей-» / «ствие зарядов . . . 52»),
     * и её первая половина без отточия выглядела заголовком — «§12» по физике 8 класса открывал оглавление
     * (сборка 65, задача 2026-11-13-domashka-bagi-i-proverka-dz). Заголовок ищется в начале строки («§ 6.»), а не
     * нашёлся — в конце строки: в учебнике физики знак параграфа извлекается после названия
     * («Взаимодействие зарядов§ 12.»). Пункт параграфа («5.2») в учебниках старших классов озаглавлен без «§»:
     * «5.2. Оператор цикла с параметром» (информатика 8 класса, журнал с телефона 22.10.2026). Такой заголовок
     * ищется только внутри «§ 5» (от его страницы до «§ 6»): «1.2. Решите…» в начале строки — это и
     * нумерация упражнений. Пункт не нашёлся — страница самого «§ 5».
     */
    private fun paragraphPage(all: java.util.SortedMap<Int, String>, p: String): Int? {
        val ordered = all.filterValues { !isTocPage(it) }.toSortedMap()
        fun firstHeading(pages: Map<Int, String>, head: Regex): Int? = pages.entries.firstOrNull { (_, t) ->
            t.lineSequence().any { head.containsMatchIn(it) && !TOC_LEADER.containsMatchIn(it) }
        }?.key
        fun heading(pages: Map<Int, String>, n: String): Int? {
            val e = Regex.escape(n)
            return firstHeading(pages, Regex("^\\s*§\\s*$e(?![\\d.]*\\d)"))
                ?: firstHeading(pages, Regex("§\\s*$e\\.\\s*$"))
        }
        heading(ordered, p)?.let { return it }
        if (!p.contains('.')) return null
        val parent = p.substringBefore('.')
        val from = heading(ordered, parent) ?: return null
        val next = parent.toIntOrNull()?.let { heading(ordered.tailMap(from + 1), (it + 1).toString()) }
        val inside = if (next != null) ordered.subMap(from, next + 1) else ordered.tailMap(from)
        return firstHeading(inside, Regex("^\\s*${Regex.escape(p)}\\.?\\s+\\p{L}")) ?: from
    }

    /** Страница оглавления: три строки с отточием и больше. */
    private fun isTocPage(text: String): Boolean = text.lineSequence().count { TOC_LEADER.containsMatchIn(it) } >= 3

    /** Отточие оглавления: «. . . .», «....», «.  .  .  .» или «…» перед номером страницы в конце строки. */
    private val TOC_LEADER = Regex("(?:\\.\\s*){4}|…\\s*\\d+\\s*$")

    /**
     * Страница по печатному номеру из текста страницы: строка из одного этого числа в начале или в конце
     * страницы (колонтитул). Для учебника, открытого страницами-картинками, — печатных номеров в отрывках нет.
     * Номера отдельной строкой нет — номер в колонтитуле слит с названием главы («Электромагнитные явления 55»,
     * «Тепловые явления8» — физика 8 класса, задание «§12, с. 55» открывало оглавление): по первым строкам
     * страниц находится сдвиг «страница файла − печатный номер», общий для большинства колонтитулов.
     */
    fun pageByPrintedNumber(pages: Map<Int, String>, number: Int): Int? {
        val n = number.toString()
        val sorted = pages.toSortedMap()
        sorted.entries.firstOrNull { (_, t) ->
            val lines = t.lines().map { it.trim() }.filter { it.isNotEmpty() }
            lines.take(2).any { it == n } || lines.takeLast(2).any { it == n }
        }?.key?.let { return it }
        val offset = runningHeaderOffset(sorted) ?: return null
        return (number + offset).takeIf { it in sorted }
    }

    /**
     * Сдвиг «страница файла − печатный номер» по колонтитулам: первая непустая строка страницы, кончающаяся
     * числом (одно число или название и число). Сдвиг принимается, если его дали не меньше
     * [MIN_HEADER_VOTES] страниц и не меньше пятой части страниц с текстом — случайные «Рис. 3» его не дают.
     */
    internal fun runningHeaderOffset(pages: Map<Int, String>): Int? {
        val votes = HashMap<Int, Int>()
        var textPages = 0
        for ((index, text) in pages) {
            val first = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: continue
            textPages++
            if (first.length > MAX_HEADER_LENGTH) continue
            val number = HEADER_NUMBER.matchEntire(first)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (number < 1) continue
            votes.merge(index - number, 1, Int::plus)
        }
        val best = votes.maxByOrNull { it.value } ?: return null
        return best.key.takeIf { best.value >= MIN_HEADER_VOTES && best.value * 5 >= textPages }
    }

    /** Колонтитул с номером: «55», «Тепловые явления 9», «Тепловые явления8». */
    private val HEADER_NUMBER = Regex("(?:.*\\p{L}\\s*)?(\\d{1,3})")
    private const val MAX_HEADER_LENGTH = 60
    /** Следующего параграфа нет (последний в книге) — упражнение ищется в стольких страницах от заголовка. */
    private const val MAX_PARAGRAPH_PAGES = 8
    private const val MIN_HEADER_VOTES = 5

    /** На странице [text] есть пункт с номером [n] в начале строки: «1.», «1)», «№ 1», «Упражнение 1». */
    fun hasNumberedItem(text: String, n: String): Boolean {
        val e = Regex.escape(n)
        return Regex("(?imu)^\\s*(?:(?:№|упражнение|упр\\.|задание)\\s*$e(?![\\d.]*\\d)|$e[.)]\\s)").containsMatchIn(text)
    }

    /** До [limit] строк со строкой [needle] (для журнала: как в учебнике записаны параграфы). */
    fun sampleLines(pages: Map<Int, String>, needle: String, limit: Int = 6): List<String> =
        pages.toSortedMap().entries.asSequence()
            .flatMap { (p, t) -> t.lines().filter { it.contains(needle) }.map { "стр. файла ${p + 1}: ${it.trim().take(60)}" } }
            .take(limit).toList()

    /** Текст страниц PDF книги: отрывки с известной страницей ([PdfPageMap]), склеенные по странице. */
    fun pageTexts(chapters: List<BookChapter>): Map<Int, String> {
        val map = PdfPageMap(chapters)
        val out = HashMap<Int, StringBuilder>()
        chapters.forEachIndexed { c, ch ->
            ch.fragments.forEachIndexed { f, fr ->
                val page = map.pageOfFragment(c, f) ?: return@forEachIndexed
                // Пронумерованные строки учебник выносит в вопросы ([BookFragment.questions]): «82. Спишите…» — там
                val parts = listOf(fr.text) + fr.questions
                for (p in parts) if (p.isNotBlank()) out.getOrPut(page) { StringBuilder() }.append(p).append('\n')
            }
        }
        return out.mapValues { it.value.toString() }
    }
}
