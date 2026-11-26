package by.semya.domashka.core.poem

/**
 * «Стихотворение наизусть» (задача 2026-11-13-domashka-bagi-i-proverka-dz, сборка 75): сверка того, что
 * ребёнок рассказывает, с текстом стихотворения — по словам, по мере распознавания. Чистая логика, без Android.
 *
 * Распознаватель отдаёт текст сеанса (между паузами) нарастающим: [onPartial] — промежуточный (последнее слово
 * ещё может измениться — не берётся), [onFinal] — итог сеанса; дальше начинается новый сеанс с пустого текста.
 * Новые слова сверяются с ожидаемым:
 * - совпало (с допуском на окончания и ошибки распознавания — [PoemWords.same]) — дальше;
 * - повтор предыдущего слова (запнулся или повторил после правки) — не ошибка;
 * - распознаватель «съел» короткое слово («и», «в», «на») — пропуск без замечания;
 * - пропущено длинное слово, а следующее сказано — [PoemEvent.Skipped] (правка голосом);
 * - первые [PoemRules.restartWords] слов совпали с началом стихотворения — начал сначала: [PoemEvent.Restarted],
 *   прогресс обнуляется, слушание продолжается;
 * - иначе — [PoemEvent.Wrong]: правильное слово голосом, место сдвигается на следующее слово.
 * Пауза дольше [PoemRules.hintAfterMs] — [tick] даёт [PoemEvent.Hint] со следующим словом (вторая подсказка —
 * два слова, третья и дальше — три); время, пока говорит телефон, не считается ([touch] после речи).
 */
class PoemTracker(poem: String, startedAt: Long, private val rules: PoemRules = PoemRules()) {
    val words: List<PoemWord> = PoemWords.split(poem)

    /** Индекс следующего ожидаемого слова. */
    var position: Int = 0
        private set
    var mistakes: Int = 0
        private set
    var hints: Int = 0
        private set
    var restarts: Int = 0
        private set
    val finished: Boolean get() = position >= words.size

    /** Слова, отмеченные как сказанные с ошибкой или подсказанные (для показа на экране). */
    val flagged: Set<Int> get() = _flagged
    private val _flagged = mutableSetOf<Int>()

    private var consumed = 0
    private var lastActivity = startedAt
    private var hintsHere = 0
    /** Слова, совпавшие с началом стихотворения, — ждём следующие, чтобы понять, начал ли он сначала. */
    private val pendingStart = mutableListOf<String>()
    private var pendingFrom = -1

    fun onPartial(text: String, at: Long): List<PoemEvent> {
        val all = PoemWords.normalizeAll(text)
        // Последнее слово промежуточного текста ещё меняется — берётся только устоявшееся
        return take(all.dropLast(1), at)
    }

    fun onFinal(text: String, at: Long): List<PoemEvent> {
        val events = take(PoemWords.normalizeAll(text), at)
        consumed = 0
        return events
    }

    /** Распознаватель перезапущен (после речи телефона или сбоя) без итогового текста — новый сеанс. */
    fun newSession() {
        consumed = 0
    }

    /** Телефон договорил — пауза отсчитывается заново. */
    fun touch(at: Long) {
        lastActivity = at
    }

    /** Проверка паузы: подсказка или null. */
    fun tick(at: Long): PoemEvent.Hint? {
        if (finished || at - lastActivity < rules.hintAfterMs) return null
        lastActivity = at
        val count = (hintsHere + 1).coerceAtMost(rules.maxHintWords)
        hintsHere++
        hints++
        _flagged += position
        val text = words.subList(position, (position + count).coerceAtMost(words.size)).joinToString(" ") { it.shown }
        return PoemEvent.Hint(position, text)
    }

    private fun take(heard: List<String>, at: Long): List<PoemEvent> {
        if (heard.size <= consumed) return emptyList()
        val fresh = heard.subList(consumed, heard.size)
        consumed = heard.size
        val out = mutableListOf<PoemEvent>()
        for (w in fresh) {
            if (finished) break
            lastActivity = at
            out += word(w)
        }
        if (finished && out.none { it is PoemEvent.Finished }) out += PoemEvent.Finished(mistakes, hints, restarts)
        return out
    }

    private fun word(w: String): List<PoemEvent> {
        if (pendingStart.isNotEmpty()) {
            val n = pendingStart.size
            if (n < words.size && PoemWords.same(w, words[n].norm)) {
                pendingStart += w
                if (pendingStart.size < rules.restartWords.coerceAtMost(words.size)) return emptyList()
                // «Начал сначала»: первые слова совпали с началом стихотворения
                position = pendingStart.size
                pendingStart.clear()
                restarts++
                hintsHere = 0
                return listOf(PoemEvent.Restarted)
            }
            // Не начало — первое из отложенных слов было ошибкой на прежнем месте, остальные — по порядку
            val replay = pendingStart.drop(1) + w
            val first = pendingStart.first()
            pendingStart.clear()
            return wrong(first, pendingFrom) + replay.flatMap { word(it) }
        }
        val p = position
        if (PoemWords.same(w, words[p].norm)) return advance(p + 1, PoemEvent.Correct(p))
        // Повтор предыдущего слова — запнулся или повторил за подсказкой
        if (p > 0 && PoemWords.same(w, words[p - 1].norm)) return emptyList()
        // Распознаватель часто теряет короткие слова; пропуск длинного — замечание
        for (k in 1..rules.maxSkip) {
            val i = p + k
            if (i >= words.size) break
            if (!PoemWords.same(w, words[i].norm)) continue
            val skipped = (p until i)
            val long = skipped.filter { words[it].norm.length > rules.shortWord }
            if (long.isEmpty()) return advance(i + 1, PoemEvent.Correct(i))
            if (k == 1) {
                mistakes++
                _flagged += p
                return advance(i + 1, PoemEvent.Skipped(p, words[p].shown))
            }
        }
        if (p >= rules.restartMinProgress && PoemWords.same(w, words[0].norm)) {
            if (rules.restartWords <= 1) {
                position = 1
                restarts++
                hintsHere = 0
                return listOf(PoemEvent.Restarted)
            }
            pendingStart += w
            pendingFrom = p
            return emptyList()
        }
        if (w in FILLERS) return emptyList()
        return wrong(w, p)
    }

    private fun wrong(heard: String, at: Int): List<PoemEvent> {
        if (at >= words.size) return emptyList()
        mistakes++
        _flagged += at
        val e = PoemEvent.Wrong(at, heard, words[at].shown)
        position = at + 1
        hintsHere = 0
        return listOf(e) + if (finished) listOf(PoemEvent.Finished(mistakes, hints, restarts)) else emptyList()
    }

    private fun advance(to: Int, e: PoemEvent): List<PoemEvent> {
        position = to
        hintsHere = 0
        return listOf(e)
    }

    private companion object {
        val FILLERS = setOf("э", "ээ", "эээ", "эм", "мм", "ммм", "хм", "ам")
    }
}

/** Пороги режима — настраиваемые (тест проверяет значения по умолчанию). */
data class PoemRules(
    /** Пауза до подсказки: второклассник говорит медленно — не меньше 8 с. */
    val hintAfterMs: Long = 8_000,
    /** Сколько первых слов стихотворения подряд означают «начал сначала». */
    val restartWords: Int = 2,
    /** «Начал сначала» распознаётся, когда сказано хотя бы столько слов. */
    val restartMinProgress: Int = 3,
    /** На сколько слов вперёд искать сказанное слово (пропуски). */
    val maxSkip: Int = 2,
    /** Слово такой длины и короче распознаватель может потерять — пропуск без замечания. */
    val shortWord: Int = 2,
    /** Наибольшая подсказка — столько слов. */
    val maxHintWords: Int = 3,
)

sealed interface PoemEvent {
    data class Correct(val index: Int) : PoemEvent

    /** Сказано не то слово: правильное — [expected] (произносится голосом). */
    data class Wrong(val index: Int, val heard: String, val expected: String) : PoemEvent

    /** Пропущено слово [expected], а следующее сказано. */
    data class Skipped(val index: Int, val expected: String) : PoemEvent

    data object Restarted : PoemEvent

    /** Подсказка после паузы: [text] — следующее слово (или несколько). */
    data class Hint(val index: Int, val text: String) : PoemEvent

    data class Finished(val mistakes: Int, val hints: Int, val restarts: Int) : PoemEvent
}

/** Слово стихотворения: как напечатано и для сверки. */
data class PoemWord(val shown: String, val norm: String)

object PoemWords {
    private val WORD = Regex("[\\p{L}\\p{N}]+(?:[-'’ʼ][\\p{L}\\p{N}]+)*")

    fun norm(w: String): String = w.lowercase().replace('ё', 'е').replace(Regex("[-'’ʼ]"), "")

    fun split(text: String): List<PoemWord> = WORD.findAll(text).map { m ->
        PoemWord(m.value, norm(m.value))
    }.filter { it.norm.isNotEmpty() }.toList()

    fun normalizeAll(text: String): List<String> = WORD.findAll(text).map { norm(it.value) }.filter { it.isNotEmpty() }.toList()

    /**
     * Одно и то же слово с допуском: окончание («лесу»/«лесом») и ошибка распознавания в одну-две буквы.
     * Короткие слова (до 3 букв) — только точно.
     */
    fun same(heard: String, expected: String): Boolean {
        if (heard == expected) return true
        val a = norm(heard).replace('ў', 'у').replace('і', 'и')
        val b = norm(expected).replace('ў', 'у').replace('і', 'и')
        if (a == b) return true
        val min = minOf(a.length, b.length)
        if (min <= 3) return false
        val prefix = a.zip(b).takeWhile { (x, y) -> x == y }.size
        // Разные окончания: общая основа — всё, кроме последних 2 букв короткого слова
        if (prefix >= 3 && prefix >= min - 2 && kotlin.math.abs(a.length - b.length) <= 2) return true
        // Ошибка распознавания — не в первой букве: «день» и «сень» — разные слова
        if (a[0] != b[0]) return false
        val allowed = if (maxOf(a.length, b.length) >= 7) 2 else 1
        return distance(a, b, allowed) <= allowed
    }

    /** Расстояние Левенштейна с отсечкой. */
    internal fun distance(a: String, b: String, cap: Int): Int {
        if (kotlin.math.abs(a.length - b.length) > cap) return cap + 1
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            }
            prev = cur
        }
        return prev[b.length]
    }
}
