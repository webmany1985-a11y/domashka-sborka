package by.semya.domashka.core.route

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Автобус, заданный родителем (сборка 32): из вариантов маршрута Яндекса берётся тот, где он есть. Варианты —
 * карточки `.route-snippet-view` на странице маршрута, у каждой строки с номерами («323», «323Э», «413»); номер
 * варианта открывается адресом с `&rtn=N` (сверено 29.10.2026: rtn=3 — «30С → 311», rtn=5 — «323 → 311»).
 * Скрипт страницы отдаёт строки вариантов JSON-массивом массивов.
 */
object RouteChoice {
    private val json = Json { ignoreUnknownKeys = true }

    /** «323, 413» / «323 413» / «30с» → [«323», «413»] / [«30С»]; латиница, похожая на кириллицу, — кириллицей. */
    fun parseWanted(text: String): List<String> =
        text.split(',', ';', ' ', '\n').map(::norm).filter { it.isNotEmpty() }.distinct()

    fun parseVariants(body: String?): List<List<String>> = runCatching {
        (json.parseToJsonElement(body ?: return emptyList()) as JsonArray).map { v ->
            (v as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.orEmpty()
        }
    }.getOrDefault(emptyList())

    /**
     * Номер варианта с автобусами [wanted]: важнее всего первый названный, затем остальные; при равенстве — ранний
     * (Яндекс ставит быстрые выше). Ни в одном варианте нет ни одного — null (обычный маршрут).
     */
    fun best(variants: List<List<String>>, wanted: List<String>): Int? {
        if (wanted.isEmpty()) return null
        var bestIndex: Int? = null
        var bestScore = 0
        variants.forEachIndexed { i, lines ->
            // Строка после «На метро … линия» — номер линии метро («3»), не автобуса
            val have = lines.filterIndexed { k, _ -> !lines.getOrElse(k - 1) { "" }.startsWith("На метро") }.map(::norm).toSet()
            val score = wanted.withIndex().sumOf { (j, w) -> if (w in have) (if (j == 0) 100 else 1) else 0 }
            if (score > bestScore) { bestScore = score; bestIndex = i }
        }
        return bestIndex
    }

    /** Адрес маршрута с выбранным вариантом. */
    fun withVariant(url: String, index: Int): String = if (index <= 0) url else "$url&rtn=$index"

    private val LOOKALIKE = mapOf('A' to 'А', 'B' to 'В', 'C' to 'С', 'E' to 'Е', 'H' to 'Н', 'K' to 'К', 'M' to 'М',
        'O' to 'О', 'P' to 'Р', 'T' to 'Т', 'X' to 'Х', 'Y' to 'У')

    private fun norm(s: String): String = s.trim().uppercase().map { LOOKALIKE[it] ?: it }.joinToString("")
}
