package by.semya.domashka.core.route

import by.semya.domashka.core.mesto.Geo
import by.semya.domashka.core.mesto.Point

/**
 * Живое движение ребёнка к остановке посадки (сборка 88, пожелание пользователя 16.11.2026: «его движение от школы в
 * сторону остановки, чтобы он мог онлайн видеть, как он идёт, если вдруг свернёт не туда»).
 *
 * Собирает точки телефона, пока открыт экран «Домой»: след пройденного пути ([trail]) и проверка «не туда» — расстояние
 * до остановки за последнюю минуту выросло больше чем на [WRONG_M] (по прямой: пешего пути у Яндекса в данных нет, у
 * пешего отрезка только время). Чтобы скачок точки GPS не поднял тревогу зря: точки с погрешностью больше
 * [MAX_ACC_M] не берутся, и рост должен держаться в двух точках подряд. Дошёл до остановки (ближе [WalkToStop.AT_STOP_M])
 * — проверка выключается до смены остановки: дальше он едет в автобусе, и расстояние до посадки растёт законно.
 *
 * Отвергнуто: сравнивать с линией пешего пути — её нет в данных, а своя прокладка пути по улицам — ещё одна служба.
 */
class WalkWatch(private val stop: Point) {
    data class Sample(val atMs: Long, val p: Point, val distM: Double)

    /** Итог для экрана: [wrong] — идёт не туда; [distM] — сколько до остановки по прямой сейчас. */
    data class State(val wrong: Boolean, val distM: Double, val reached: Boolean)

    private val window = ArrayDeque<Sample>()
    private val _trail = ArrayList<Point>()
    private var reached = false
    private var lastWrong = false

    /** Пройденный путь (точки не ближе [TRAIL_STEP_M] друг к другу, не больше [TRAIL_MAX]). */
    val trail: List<Point> get() = _trail.toList()

    /** Новая точка телефона: [atMs] — время по часам с загрузки, [accM] — погрешность, если известна. */
    fun add(atMs: Long, p: Point, accM: Float?): State? {
        if (!p.lat.isFinite() || !p.lon.isFinite()) return null
        if (accM != null && accM > MAX_ACC_M) return null
        val d = Geo.distanceM(p, stop)
        val last = _trail.lastOrNull()
        if (last == null || Geo.distanceM(last, p) >= TRAIL_STEP_M) {
            _trail += p
            if (_trail.size > TRAIL_MAX) _trail.removeAt(0)
        }
        if (d <= WalkToStop.AT_STOP_M) reached = true
        window.addLast(Sample(atMs, p, d))
        while (window.isNotEmpty() && atMs - window.first().atMs > WINDOW_MS) window.removeFirst()
        lastWrong = !reached && wrongNow()
        return State(lastWrong, d, reached)
    }

    private fun wrongNow(): Boolean {
        if (window.size < 3) return false
        val now = window.last()
        val prev = window[window.size - 2]
        // Минимум — по точкам до двух последних: рост держится в обеих
        val min = window.toList().dropLast(2).minOf { it.distM }
        return now.distM - min > WRONG_M && prev.distM - min > WRONG_M * 0.8
    }

    companion object {
        const val WRONG_M = 100.0
        const val WINDOW_MS = 60_000L
        const val MAX_ACC_M = 50f
        const val TRAIL_STEP_M = 5.0
        const val TRAIL_MAX = 600

        /** Строка для ребёнка: «Ты идёшь не туда! Остановка «У школы» — 320 м, иди по красной линии». */
        fun warning(stopName: String, distM: Double): String =
            "Ты идёшь не туда! Остановка «${stopName.ifBlank { "посадки" }}» — ${Geo.describe(distM)}, иди по красной линии на карте"
    }
}
