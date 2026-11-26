package by.semya.domashka.core.diary

/** Страница и номер упражнения из текста задания: «с. 34 упр. 5» → ("34", "5"). Не нашлось — null. */
object HomeworkRefs {
    private val PAGE_KW = Regex(
        "(?<![\\p{L}\\d])(?:страниц\\p{L}*|стр\\.?|с\\.|бач\\.|старонк\\p{L}*|стар\\.)\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val NUMBER_KW = Regex(
        "(?<![\\p{L}\\d])(?:упражнени\\p{L}*|упр\\.?|практыкаванн\\p{L}*|практ\\.?|задач\\p{L}*|номер\\p{L}*|№)\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val PAGE_DIGITS = Regex("\\d+(?:\\s*[-–—]\\s*\\d+)?")
    private val NUMBER_DIGITS = Regex("\\d+(?:\\s*(?:[,;]|[-–—]|\\s[иі]\\s)\\s*\\d+)*")
    private val WORDS = Regex("\\p{L}+(?:\\s+\\p{L}+)*")

    fun extract(text: String): Pair<String?, String?> {
        val page = PAGE_KW.findAll(text).firstNotNullOfOrNull { tail(text, it.range.last + 1, PAGE_DIGITS) }
            ?.replace(Regex("\\s*[-–—]\\s*"), "-")
        val numbers = NUMBER_KW.findAll(text).mapNotNull { tail(text, it.range.last + 1, NUMBER_DIGITS) }
            .map { normList(it) }.distinct().toList()
        return page to numbers.joinToString(", ").ifEmpty { null }
    }

    private fun normList(s: String): String =
        s.replace(Regex("\\s*[;,]\\s*"), ", ").replace(Regex("\\s+[иі]\\s+"), ", ")
            .replace(Regex("\\s*[-–—]\\s*"), "-")

    private fun tail(text: String, from: Int, digits: Regex): String? {
        if (from >= text.length) return null
        val rest = text.substring(from)
        digits.matchAt(rest, 0)?.let { return it.value }
        val words = WORDS.matchAt(rest, 0)?.value ?: return null
        return wordsToNumber(words.lowercase().replace('ё', 'е').split(Regex("\\s+")))?.toString()
    }

    /** Простые числительные 1–999: сотни, потом десятки, потом единицы. Иначе (или не число) — null. */
    private fun wordsToNumber(words: List<String>): Int? {
        var sum = 0
        var stage = 3 // 3 — можно сотни, 2 — десятки/«-надцать», 1 — единицы, 0 — конец
        var taken = 0
        for (w in words) {
            val h = HUNDREDS[w]; val t = TENS[w]; val teen = TEENS[w]; val u = UNITS[w]
            when {
                h != null && stage >= 3 -> { sum += h; stage = 2 }
                t != null && stage >= 2 -> { sum += t; stage = 1 }
                teen != null && stage >= 2 -> { sum += teen; stage = 0 }
                u != null && stage >= 1 -> { sum += u; stage = 0 }
                else -> break
            }
            taken++
            if (stage == 0) break
        }
        return if (taken > 0 && sum > 0) sum else null
    }

    private fun map(vararg p: Pair<String, Int>) = p.toMap()
    private val UNITS = map(
        "один" to 1, "одна" to 1, "одно" to 1, "адзін" to 1, "адна" to 1, "адно" to 1,
        "два" to 2, "две" to 2, "дзве" to 2, "три" to 3, "тры" to 3, "четыре" to 4, "чатыры" to 4,
        "пять" to 5, "пяць" to 5, "шесть" to 6, "шэсць" to 6, "семь" to 7, "сем" to 7,
        "восемь" to 8, "восем" to 8, "девять" to 9, "дзевяць" to 9,
    )
    private val TEENS = map(
        "десять" to 10, "дзесяць" to 10, "одиннадцать" to 11, "адзінаццаць" to 11,
        "двенадцать" to 12, "дванаццаць" to 12, "тринадцать" to 13, "трынаццаць" to 13,
        "четырнадцать" to 14, "чатырнаццаць" to 14, "пятнадцать" to 15, "пятнаццаць" to 15,
        "шестнадцать" to 16, "шаснаццаць" to 16, "семнадцать" to 17, "сямнаццаць" to 17,
        "восемнадцать" to 18, "васемнаццаць" to 18, "девятнадцать" to 19, "дзевятнаццаць" to 19,
    )
    private val TENS = map(
        "двадцать" to 20, "дваццаць" to 20, "тридцать" to 30, "трыццаць" to 30, "сорок" to 40,
        "пятьдесят" to 50, "пяцьдзесят" to 50, "шестьдесят" to 60, "шэсцьдзесят" to 60,
        "семьдесят" to 70, "семдзесят" to 70, "восемьдесят" to 80, "восемдзесят" to 80,
        "девяносто" to 90, "дзевяноста" to 90,
    )
    private val HUNDREDS = map(
        "сто" to 100, "двести" to 200, "дзвесце" to 200, "триста" to 300, "трыста" to 300,
        "четыреста" to 400, "чатырыста" to 400, "пятьсот" to 500, "пяцьсот" to 500,
        "шестьсот" to 600, "шэсцьсот" to 600, "семьсот" to 700, "семсот" to 700,
        "восемьсот" to 800, "васемсот" to 800, "девятьсот" to 900, "дзевяцьсот" to 900,
    )
}
