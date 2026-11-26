package by.semya.domashka.core.route

import by.semya.domashka.core.mesto.Geo
import by.semya.domashka.core.mesto.Point

/**
 * Экран-«дорожка» для ребёнка (сборка 82, пожелание пользователя 16.11.2026: «своя упрощённая карта… значок автобуса,
 * чтобы Ивану было интересно следить, как едет автобус, через сколько он будет на остановке и когда следующий»).
 * Без карт: дорожка от автобуса до остановки, значок движется по мере приближения. Данные — где автобус ([BusLocator],
 * ответ страницы Яндекса) и прибытие/расписание остановки ([Arrival]).
 */
object BusTrack {
    sealed interface State {
        /** Едет к остановке: [distM] по прямой, [etaMin] примерно. */
        data class Coming(val distM: Double, val etaMin: Int) : State
        data object AtStop : State
        /** Автобус линии есть, но к остановке не едет (уехал или стоит). */
        data class Elsewhere(val distM: Double, val heading: BusLocator.Heading) : State
        /** Автобуса линии не видно. */
        data object None : State
    }

    /** Ближе этого (м) — «уже у остановки». */
    const val AT_STOP_M = 150.0

    fun state(bus: BusLocator.Bus?, stop: Point): State {
        bus ?: return State.None
        val d = Geo.distanceM(bus.now, stop)
        if (d < AT_STOP_M) return State.AtStop
        val h = BusLocator.heading(bus, stop)
        return if (h == BusLocator.Heading.TO_STOP) State.Coming(d, BusLocator.etaMin(bus, stop)) else State.Elsewhere(d, h)
    }

    /**
     * Где значок на дорожке: 0 — в начале (дальше всего, [maxM] — самое большое расстояние, с которого автобус
     * отслеживается), 1 — у остановки.
     */
    fun progress(distM: Double, maxM: Double): Float =
        if (maxM <= AT_STOP_M) 1f else (1.0 - (distM - AT_STOP_M).coerceAtLeast(0.0) / (maxM - AT_STOP_M)).toFloat().coerceIn(0f, 1f)

    /** Главная строка — крупно. */
    fun headline(number: String, s: State, firstTime: String?): String = when (s) {
        is State.Coming -> "🚌 $number будет у остановки через ≈ ${s.etaMin} мин"
        State.AtStop -> "🚌 $number уже у остановки!"
        is State.Elsewhere -> if (s.heading == BusLocator.Heading.AWAY) "🚌 $number уехал от остановки" else "🚌 $number стоит в ${Geo.describe(s.distM)} от остановки"
        State.None -> "🚌 $number пока не видно" + (firstTime?.let { " — " + schedule(it) } ?: "")
    }

    /** «по расписанию в 15:36» / «по расписанию через 5 мин»; пусто — null. */
    fun schedule(first: String): String {
        val t = first.trim()
        return if (CLOCK.matches(t)) "по расписанию в $t" else "по расписанию через $t"
    }

    /** Следующие рейсы: «Следующий — в 17:55, потом 18:33»; нет — null. */
    fun next(times: String): String? {
        val list = times.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (list.isEmpty()) return null
        val fmt = { t: String -> if (CLOCK.matches(t)) "в $t" else "через $t" }
        return "Следующий — ${fmt(list[0])}" + (list.getOrNull(1)?.let { ", потом ${fmt(it)}" } ?: "")
    }

    private val CLOCK = Regex("""\d{1,2}:\d{2}""")
}
