package by.semya.domashka.core.reading

import java.time.LocalDate

/**
 * «Проверка чтения» (задача 2026-10-29-domashka-novyj-vid): только литература (русская и белорусская) и только
 * ученик 2 класса; скорость сравнивается с нормой по полугодию.
 *
 * Норма — 1 полугодие 40–50, 2 полугодие 50–60 слов в минуту. В учебных программах 2 класса на 2026 г. (adu.by,
 * русская и белорусская литература) числа нет — только «читать целыми словами вслух в темпе, который не
 * препятствует пониманию прочитанного»; числа — по белорусским вторичным источникам (miory.by), они расходятся,
 * поэтому родитель может поправить норму в настройках.
 */
object ReadingNorm {
    data class Range(val min: Int, val max: Int) {
        override fun toString() = "$min–$max"
    }

    val DEFAULT_H1 = Range(40, 50)
    val DEFAULT_H2 = Range(50, 60)

    enum class Verdict { BELOW, IN, ABOVE }

    /** Предмет — литература или литературное чтение, русское или белорусское. */
    fun isLiterature(subjectName: String): Boolean {
        val s = subjectName.lowercase().replace('ё', 'е')
        return listOf("литерат", "літарат", "чтени", "чытанн", "чытан").any { it in s }
    }

    /** Показывать кнопку «Проверка чтения»: литература и 2 класс; класс неизвестен — нет. */
    fun applies(subjectName: String, grade: Int?): Boolean = grade == 2 && isLiterature(subjectName)

    /** Полугодие: сентябрь–декабрь — 1, январь–август — 2. */
    fun half(date: LocalDate): Int = if (date.monthValue >= 9) 1 else 2

    fun forDate(date: LocalDate, h1: Range = DEFAULT_H1, h2: Range = DEFAULT_H2): Range = if (half(date) == 1) h1 else h2

    fun verdict(wpm: Int, r: Range): Verdict = when {
        wpm < r.min -> Verdict.BELOW
        wpm > r.max -> Verdict.ABOVE
        else -> Verdict.IN
    }

    /** «52 слова в минуту · норма 2 класса, 1 полугодие — 40–50 · ✅ выше нормы». */
    fun describe(wpm: Int, date: LocalDate, r: Range): String {
        val mark = when (verdict(wpm, r)) {
            Verdict.BELOW -> "🔸 ниже нормы"
            Verdict.IN -> "✅ в норме"
            Verdict.ABOVE -> "🌟 выше нормы"
        }
        return "$wpm ${wordsWord(wpm)} в минуту · норма 2 класса, ${half(date)} полугодие — $r · $mark"
    }

    /** «40-50», «40–50», «40 50» → диапазон; неверное — null. */
    fun parse(text: String): Range? {
        val n = Regex("\\d+").findAll(text).map { it.value.toInt() }.toList()
        if (n.size != 2 || n[0] <= 0 || n[1] < n[0] || n[1] > 300) return null
        return Range(n[0], n[1])
    }

    fun wordsWord(n: Int): String {
        val m10 = n % 10; val m100 = n % 100
        return when {
            m10 == 1 && m100 != 11 -> "слово"
            m10 in 2..4 && m100 !in 12..14 -> "слова"
            else -> "слов"
        }
    }

    /**
     * Чтение на ходу: сколько слов текста уже пройдено (по сверке с услышанным) и скорость. Слова загораются по
     * мере того, как ребёнок читает.
     */
    data class Live(val reached: Int, val wpm: Int, val reachedEnd: Int = 0)

    fun live(reference: String, heard: List<String>, elapsedMs: Long): Live {
        if (heard.all { it.isBlank() }) return Live(0, 0)
        val r = ReadingAligner.align(reference, heard, elapsedMs.coerceAtLeast(1))
        val reached = r.words.size - r.notReachedCount
        return Live(reached, r.wordsPerMinute, endOf(reference, r.words.take(reached).map { it.text }))
    }

    /**
     * Где в тексте кончается пройденное: слова ищутся по порядку от предыдущего; не нашлось (слово, склеенное из
     * переноса) — пропускается. Возвращает индекс знака после последнего найденного слова.
     */
    fun endOf(text: String, words: List<String>): Int {
        var at = 0
        var end = 0
        for (w in words) {
            if (w.isEmpty()) continue
            val i = text.indexOf(w, at, ignoreCase = true)
            if (i < 0) continue
            at = i + w.length
            end = at
        }
        return end
    }
}
