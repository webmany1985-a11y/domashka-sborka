package by.semya.domashka.core.reading

/**
 * Сверка прочитанного вслух с текстом страницы (критерий 3).
 *
 * Выдерживает: пропуск слова и строки, замену («прочитано иначе»), повтор и
 * самоисправление, лишние слова, ё/е, регистр, пунктуацию, кавычки, тире,
 * дефисные слова, числа цифрами в тексте и словами в распознанном (0–20),
 * искажённые окончания (близкое слово считается прочитанным).
 *
 * Алгоритм — выравнивание двух последовательностей слов динамическим
 * программированием (как расстояние Левенштейна, но с весами): пропуск слова
 * текста и лишнее слово в речи стоят дорого, замена на далёкое слово — дешевле
 * пары «пропуск + лишнее», замена на близкое — почти бесплатно. Повторённая
 * фраза — это лишние слова речи, они не сдвигают разбор хвоста текста.
 *
 * Недочитанный хвост (ребёнок нажал «Готово» на середине) помечается
 * SKIPPED, а [ReadingResult.notReachedCount] говорит, сколько из этих слов —
 * хвост, а не пропуск внутри.
 */
object ReadingAligner {
    private const val COST_SKIP = 1.0 // слово текста не прочитано
    private const val COST_EXTRA = 0.8 // лишнее слово в речи
    private const val COST_NEAR = 0.2 // близкая форма: считаем прочитанным
    private const val COST_FAR_MIN = 0.6 // далёкая замена: от 0.6 до 1.0

    private const val DIR_DIAG: Byte = 0
    private const val DIR_SKIP: Byte = 1
    private const val DIR_EXTRA: Byte = 2

    /**
     * @param reference текст страницы (после правки ребёнком/родителем).
     * @param spokenChunks итоговые фрагменты распознавания по порядку —
     *   по одному на каждый перезапуск распознавателя после паузы.
     * @param durationMs от нажатия «Читаю» до «Готово».
     */
    fun align(reference: String, spokenChunks: List<String>, durationMs: Long): ReadingResult {
        val refWords = tokenize(reference)
        if (refWords.isEmpty()) return ReadingResult(emptyList(), durationMs)

        // Дефисные слова разбираем по частям, итог собираем обратно по слову
        val refParts = ArrayList<String>()
        val owner = ArrayList<Int>()
        refWords.forEachIndexed { index, word ->
            word.parts.forEach { part ->
                refParts.add(part)
                owner.add(index)
            }
        }
        // Составное число («двадцать пять») — одна единица сверки: «25» в речи
        // соответствует сразу нескольким словам текста, и наоборот
        val refUnits = Numbers.merge(refParts)
        val spoken: List<String> =
            Numbers.merge(spokenChunks.flatMap { chunk -> tokenize(chunk).flatMap { it.parts } }).map { it.norm }

        val unitResults = alignParts(refUnits.map { it.norm }, spoken)
        val partStatus = arrayOfNulls<PartResult>(refParts.size)
        refUnits.forEachIndexed { u, unit ->
            for (p in unit.from..unit.to) partStatus[p] = unitResults[u]
        }

        val marks = refWords.mapIndexed { index, word ->
            val mine = partStatus.filterIndexed { i, _ -> owner[i] == index }.map { it!! }
            toMark(word.display, mine)
        }
        return ReadingResult(
            words = marks,
            durationMs = durationMs,
            notReachedCount = marks.takeLastWhile { it.status == WordStatus.SKIPPED }.size,
        )
    }

    // ---- слова ----

    private class Word(val display: String, val parts: List<String>)

    /** Результат выравнивания одной части слова. */
    private class PartResult(val status: WordStatus, val heard: String?)

    private fun tokenize(text: String): List<Word> {
        // Перенос «чи-\nтать» при ручном вводе и мягкий перенос — склеиваем
        val glued = text.replace(HYPHEN_BREAK, "").replace("\u00AD", "")
        val cleaned = StringBuilder(glued.length)
        for (i in glued.indices) {
            val c = glued[i]
            cleaned.append(
                when {
                    c in DASHES -> ' '
                    // «Мама,папа» без пробела — два слова; «1,5» остаётся числом
                    c in SPLITTERS && !(glued.getOrNull(i - 1)?.isDigit() == true && glued.getOrNull(i + 1)?.isDigit() == true) -> ' '
                    else -> c
                },
            )
        }
        val result = ArrayList<Word>()
        for (raw in cleaned.toString().split(WHITESPACE)) {
            // знак ударения (U+0301) — часть слова: «вода́» показывается с ним
            val display = raw.trim { !it.isLetterOrDigit() && Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
            if (display.isEmpty()) continue
            val ordinal = ORDINAL_DIGITS.matchEntire(display)
            val parts = if (ordinal != null) {
                listOf("#" + ordinal.groupValues[1]) // «2-го» — порядковое, как «второго»
            } else {
                val split = display.split('-', '\u2011').map(::normalize).filter { it.isNotEmpty() }
                // слово по слогам, как в учебнике 2 класса («пры-го-жы-я», «на-лі-ва-лі-ся»): сверяется целиком,
                // показывается как в книге; «кто-то», «из-за» (две части) по-прежнему по частям
                if (split.size >= 3 && split.all { it.length <= 3 && it.none(Char::isDigit) }) listOf(split.joinToString("")) else split
            }
            if (parts.isEmpty()) continue
            result.add(Word(display, parts))
        }
        return result
    }

    /** Регистр, ё→е, без знаков внутри слова (апостроф белорусских слов). і и ў остаются буквами. */
    internal fun normalize(word: String): String {
        val sb = StringBuilder(word.length)
        for (ch in word.lowercase()) {
            when {
                ch == 'ё' -> sb.append('е')
                ch.isLetterOrDigit() -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun toMark(display: String, parts: List<PartResult>): WordMark {
        if (parts.any { it.status == WordStatus.MISREAD }) {
            val heard = parts.mapNotNull { it.heard }.joinToString(" ")
            return WordMark(display, WordStatus.MISREAD, heard)
        }
        return if (parts.any { it.status == WordStatus.READ }) {
            WordMark(display, WordStatus.READ)
        } else {
            WordMark(display, WordStatus.SKIPPED)
        }
    }

    // ---- выравнивание ----

    private fun alignParts(ref: List<String>, spoken: List<String>): List<PartResult> {
        val n = ref.size
        val m = spoken.size
        val width = m + 1
        val dir = ByteArray((n + 1) * width)
        var prev = DoubleArray(width) { it * COST_EXTRA }
        var cur = DoubleArray(width)
        for (j in 1..m) dir[j] = DIR_EXTRA

        for (i in 1..n) {
            cur[0] = i * COST_SKIP
            dir[i * width] = DIR_SKIP
            for (j in 1..m) {
                val diag = prev[j - 1] + pairCost(ref[i - 1], spoken[j - 1])
                val skip = prev[j] + COST_SKIP
                val extra = cur[j - 1] + COST_EXTRA
                // при равенстве: сопоставление, затем пропуск, затем лишнее
                if (diag <= skip && diag <= extra) {
                    cur[j] = diag
                    dir[i * width + j] = DIR_DIAG
                } else if (skip <= extra) {
                    cur[j] = skip
                    dir[i * width + j] = DIR_SKIP
                } else {
                    cur[j] = extra
                    dir[i * width + j] = DIR_EXTRA
                }
            }
            val t = prev; prev = cur; cur = t
        }

        val result = arrayOfNulls<PartResult>(n)
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            when (dir[i * width + j]) {
                DIR_DIAG -> {
                    val r = ref[i - 1]
                    val s = spoken[j - 1]
                    result[i - 1] = if (isClose(r, s)) {
                        PartResult(WordStatus.READ, null)
                    } else {
                        PartResult(WordStatus.MISREAD, s)
                    }
                    i--; j--
                }
                DIR_SKIP -> {
                    result[i - 1] = PartResult(WordStatus.SKIPPED, null)
                    i--
                }
                else -> j--
            }
        }
        return result.map { it ?: PartResult(WordStatus.SKIPPED, null) }
    }

    private fun pairCost(a: String, b: String): Double = when {
        a == b -> 0.0
        isClose(a, b) -> COST_NEAR
        else -> {
            val d = distance(a, b)
            COST_FAR_MIN + 0.4 * minOf(1.0, d.toDouble() / maxOf(a.length, b.length))
        }
    }

    /** Близкое слово: окончание или буква искажены распознавателем/ребёнком. */
    internal fun isClose(a: String, b: String): Boolean {
        if (a == b) return true
        val fa = fold(a)
        val fb = fold(b)
        if (fa == fb) return true
        // Предлоги с беглой гласной: «в»/«во», «с»/«со», «к»/«ко», «о»/«об»/«обо»
        if (PREPOSITIONS.any { fa in it && fb in it }) return true
        // Порядковое и количественное одного числа: Google пишет «в 1 классе»,
        // «21 число» без окончания — «#21» и «21» считаем совпадением
        if (isNumber(fa) && isNumber(fb)) return fa.removePrefix("#") == fb.removePrefix("#")
        // Числа и очень короткие слова — только точно: «он»/«она», «3»/«5»
        if (fa.any { it.isDigit() } || fb.any { it.isDigit() }) return false
        val shorter = minOf(fa.length, fb.length)
        val longer = maxOf(fa.length, fb.length)
        if (shorter <= 2) return false

        val d = distance(fa, fb)
        val allowed = when {
            shorter <= 3 -> 0
            shorter <= 5 -> 1
            else -> minOf(2, longer / 3)
        }
        if (d <= allowed) return true

        // Другое окончание: слово начинается с другого целиком («дом»/«дома»)
        val prefix = commonPrefix(fa, fb)
        if (prefix == shorter && shorter >= 3 && longer - shorter <= if (shorter == 3) 1 else 2) return true
        // Общий корень
        return prefix >= 5 && prefix * 10 >= longer * 6
    }

    private fun commonPrefix(a: String, b: String): Int {
        var k = 0
        while (k < a.length && k < b.length && a[k] == b[k]) k++
        return k
    }

    /** Для сравнения буквы-близнецы русского и белорусского слитно: і=и, ў=у. */
    /** «21» или «#21» (порядковое) — число после свёртки числительных. */
    private fun isNumber(s: String): Boolean {
        val d = s.removePrefix("#")
        return d.isNotEmpty() && d.all { it.isDigit() }
    }

    private fun fold(s: String): String = s.replace('і', 'и').replace('ў', 'у')

    private fun distance(a: String, b: String): Int {
        val fa = fold(a)
        val fb = fold(b)
        var prev = IntArray(fb.length + 1) { it }
        var cur = IntArray(fb.length + 1)
        for (i in 1..fa.length) {
            cur[0] = i
            for (j in 1..fb.length) {
                val sub = prev[j - 1] + if (fa[i - 1] == fb[j - 1]) 0 else 1
                cur[j] = minOf(sub, prev[j] + 1, cur[j - 1] + 1)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[fb.length]
    }

    private val WHITESPACE = Regex("\\s+")
    private val HYPHEN_BREAK = Regex("[-\u2010\u2011]\\s*\\r?\\n\\s*")
    private val ORDINAL_DIGITS = Regex("(\\d+)-[^\\d\\-]{1,4}")
    private const val DASHES = "—–−―"
    private const val SPLITTERS = ".,;:!?…()[]{}«»\"“”„‘/\\|"
    private val PREPOSITIONS = listOf(
        setOf("в", "во"), setOf("с", "со"), setOf("к", "ко"), setOf("о", "об", "обо"),
        setOf("з", "са", "зо"), setOf("у", "ва"),
    )
}

/** Единица сверки: слово или составное число, занимающее части [from]..[to] текста. */
internal class RefUnit(val norm: String, val from: Int, val to: Int)

/**
 * Числительные русские и белорусские: количественные до 999 («двадцать пять»,
 * «сто двадцать три») и порядковые 1–31 по основе («первый», «второго», «двадцать
 * первое»). Число из слов сворачивается в цифры, порядковое — в «#N»; так «25»,
 * «двадцать пять» и «2-го»/«второго» сверяются как равные.
 */
internal object Numbers {
    private class Num(val value: Int, val cat: Int, val ordinal: Boolean = false, val teen: Boolean = false)

    // cat: 3 — сотни, 2 — десятки и 10–19, 1 — единицы
    private val words: Map<String, Num> = HashMap<String, Num>().apply {
        fun units(v: Int, vararg w: String) = w.forEach { put(it, Num(v, 1)) }
        fun teens(v: Int, vararg w: String) = w.forEach { put(it, Num(v, 2, teen = true)) }
        fun tens(v: Int, vararg w: String) = w.forEach { put(it, Num(v, 2)) }
        fun hundreds(v: Int, vararg w: String) = w.forEach { put(it, Num(v, 3)) }
        put("ноль", Num(0, 1)); put("нуль", Num(0, 1))
        units(1, "один", "одна", "одно", "адзін", "адна", "адно")
        units(2, "два", "две", "дзве")
        units(3, "три", "тры")
        units(4, "четыре", "чатыры")
        units(5, "пять", "пяць")
        units(6, "шесть", "шэсць")
        units(7, "семь", "сем")
        units(8, "восемь", "восем")
        units(9, "девять", "дзевяць")
        teens(10, "десять", "дзесяць")
        teens(11, "одиннадцать", "адзінаццаць")
        teens(12, "двенадцать", "дванаццаць")
        teens(13, "тринадцать", "трынаццаць")
        teens(14, "четырнадцать", "чатырнаццаць")
        teens(15, "пятнадцать", "пятнаццаць")
        teens(16, "шестнадцать", "шаснаццаць")
        teens(17, "семнадцать", "сямнаццаць")
        teens(18, "восемнадцать", "васямнаццаць")
        teens(19, "девятнадцать", "дзевятнаццаць")
        tens(20, "двадцать", "дваццаць")
        tens(30, "тридцать", "трыццаць")
        tens(40, "сорок", "сорак")
        tens(50, "пятьдесят", "пяцьдзесят")
        tens(60, "шестьдесят", "шэсцьдзесят")
        tens(70, "семьдесят", "семдзесят")
        tens(80, "восемьдесят", "восемдзесят")
        tens(90, "девяносто", "дзевяноста")
        hundreds(100, "сто")
        hundreds(200, "двести", "дзвесце")
        hundreds(300, "триста", "трыста")
        hundreds(400, "четыреста", "чатырыста")
        hundreds(500, "пятьсот", "пяцьсот")
        hundreds(600, "шестьсот", "шэсцьсот")
        hundreds(700, "семьсот", "сямсот")
        hundreds(800, "восемьсот", "восемсот")
        hundreds(900, "девятьсот", "дзевяцьсот")
    }

    // Окончания разные у русского и белорусского и у твёрдых/мягких основ: общий
    // список дал бы «семья», «шесты», «семей» порядковыми числами
    private val ruHard = setOf("ый", "ой", "ая", "ое", "ые", "ого", "ому", "ым", "ую", "ом", "ых", "ыми")
    private val ruThird = setOf("ий", "ья", "ье", "ьи", "ьего", "ьему", "ьим", "ьей", "ьем", "ьих")
    private val beHard = setOf("ы", "ая", "ае", "ыя", "ага", "аму", "ым", "ую", "ай", "ых", "ымі")
    private val beSoft = setOf("і", "яя", "яе", "ія", "яга", "яму", "ім", "юю", "яй", "іх", "імі")

    private class Stem(val stem: String, val num: Num, val endings: Set<String>)

    private val ordinalStems: List<Stem> = buildList {
        fun add(stem: String, v: Int, endings: Set<String>) {
            add(Stem(stem, Num(v, if (v >= 10) 2 else 1, ordinal = true, teen = v in 10..19), endings))
        }
        for ((st, v) in listOf(
            "перв" to 1, "втор" to 2, "четверт" to 4, "пят" to 5, "шест" to 6, "седьм" to 7,
            "восьм" to 8, "девят" to 9, "десят" to 10, "одиннадцат" to 11, "двенадцат" to 12,
            "тринадцат" to 13, "четырнадцат" to 14, "пятнадцат" to 15, "шестнадцат" to 16,
            "семнадцат" to 17, "восемнадцат" to 18, "девятнадцат" to 19, "двадцат" to 20, "тридцат" to 30,
        )) add(st, v, ruHard)
        add("трет", 3, ruThird)
        for ((st, v) in listOf(
            "перш" to 1, "чацверт" to 4, "пят" to 5, "шост" to 6, "восьм" to 8, "дзясят" to 10,
            "адзінаццат" to 11, "дванаццат" to 12, "трынаццат" to 13, "чатырнаццат" to 14,
            "пятнаццат" to 15, "шаснаццат" to 16, "сямнаццат" to 17, "васямнаццат" to 18,
            "дзевятнаццат" to 19, "дваццат" to 20, "трыццат" to 30,
        )) add(st, v, beHard)
        add("трэц", 3, beSoft)
    }

    private fun lookup(word: String): Num? {
        words[word]?.let { return it }
        for (st in ordinalStems) {
            if (word.length > st.stem.length && word.startsWith(st.stem) && word.substring(st.stem.length) in st.endings) {
                return st.num
            }
        }
        return null
    }

    /** Склеивает подряд идущие слова-числа в единицы; остальное — по слову. */
    fun merge(parts: List<String>): List<RefUnit> {
        val result = ArrayList<RefUnit>()
        var i = 0
        while (i < parts.size) {
            val parsed = parse(parts, i)
            if (parsed != null) {
                result.add(RefUnit(parsed.first, i, i + parsed.second - 1))
                i += parsed.second
            } else {
                result.add(RefUnit(parts[i], i, i))
                i++
            }
        }
        return result
    }

    /** Число с позиции [start]: (запись, сколько частей заняло) или null. */
    private fun parse(parts: List<String>, start: Int): Pair<String, Int>? {
        var i = start
        var total = 0
        var stage = 3 // сотни, затем десятки, затем единицы — по убыванию
        var ordinal = false
        while (i < parts.size && !ordinal) {
            val n = lookup(parts[i]) ?: break
            if (n.cat > stage) break
            if (n.value == 0 && !n.ordinal && i != start) break
            total += n.value
            ordinal = n.ordinal
            stage = if (n.teen) 0 else n.cat - 1
            i++
            if (n.value == 0) break
        }
        if (i == start) return null
        return (if (ordinal) "#$total" else total.toString()) to (i - start)
    }
}
