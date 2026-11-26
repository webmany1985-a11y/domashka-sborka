package by.semya.domashka.core.route

import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * «Иди на остановку — сколько идти» от **текущего места телефона** (сборка 66, задача 2026-11-13-domashka-bagi-i-proverka-dz,
 * пункт 4). До 66 время пешком бралось из маршрута Яндекса, а маршрут строился от остановки родителя («У школы») или
 * от последнего известного места до 10 минут давности — время и место, от которого считали, не совпадали с тем, где
 * ребёнок. Теперь: свежая точка телефона (не старше [MAX_FIX_AGE_MS]) и точка остановки посадки; точки нет или она
 * старая — времени нет (строка не показывается), ни от дома, ни от школы оно не считается.
 *
 * Расчёт — по прямой с поправкой на улицы ([DETOUR]) и шагом второклассника ([CHILD_M_PER_MIN] — 3,6 км/ч, медленнее
 * взрослых 4,5–5 км/ч). Отвергнуто: пеший маршрут Яндекса от точки телефона — ещё одна страница в фоне каждую минуту
 * на слабом телефоне Ивана ради поправки в 1–2 минуты.
 */
object WalkToStop {
    const val MAX_FIX_AGE_MS = 2 * 60_000L
    const val DETOUR = 1.3
    const val CHILD_M_PER_MIN = 60.0
    /** Ближе — «ты на остановке». С учётом погрешности точки по сети. */
    const val AT_STOP_M = 40.0

    /** Точка телефона: [ageMs] — сколько ей миллисекунд, [accuracyM] — погрешность, если известна. */
    data class Fix(val lat: Double, val lon: Double, val ageMs: Long, val accuracyM: Float? = null)

    /** Итог: [minutes] пешком, [meters] — путь с поправкой; [atStop] — уже на остановке. */
    data class Walk(val minutes: Int, val meters: Int, val atStop: Boolean)

    fun estimate(fix: Fix?, stopLat: Double?, stopLon: Double?): Walk? {
        if (fix == null || stopLat == null || stopLon == null) return null
        if (fix.ageMs < 0 || fix.ageMs > MAX_FIX_AGE_MS) return null
        if (!fix.lat.isFinite() || !fix.lon.isFinite() || !stopLat.isFinite() || !stopLon.isFinite()) return null
        val straight = distanceM(fix.lat, fix.lon, stopLat, stopLon)
        if (straight <= AT_STOP_M) return Walk(0, straight.roundToInt(), atStop = true)
        val path = straight * DETOUR
        return Walk(maxOf(1, ceil(path / CHILD_M_PER_MIN).toInt()), roundMeters(path), atStop = false)
    }

    /** Расстояние по поверхности Земли, метры (формула гаверсинусов). */
    fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val dp = p2 - p1
        val dl = Math.toRadians(lon2 - lon1)
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * r * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    /** Метры для подписи: до 1 км — десятками, дальше — сотнями. */
    private fun roundMeters(m: Double): Int = if (m < 1000) ((m / 10).roundToInt() * 10) else ((m / 100).roundToInt() * 100)

    /** Подпись: «от тебя сейчас ~7 мин, 450 м»; «ты уже на остановке»; 1 км и больше — «1,2 км». */
    fun describe(w: Walk): String =
        if (w.atStop) "ты уже на остановке"
        else "от тебя сейчас ~${w.minutes} мин, " + if (w.meters < 1000) "${w.meters} м" else String.format(java.util.Locale("ru"), "%.1f км", w.meters / 1000.0)
}
