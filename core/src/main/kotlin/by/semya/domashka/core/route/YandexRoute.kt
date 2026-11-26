package by.semya.domashka.core.route

/**
 * Маршрут домой из подробностей маршрута Яндекс Карт (текст страницы, задача 2026-10-29-domashka-transport-i-geolokaciya).
 * Образцы — `core/src/test/resources/route/` (страница yandex.by/maps, 29.10.2026). Разбор по словам страницы,
 * а не по классам вёрстки: «Прибытие в 12:06», «323Автобус», «В направлении: «Атолино»», «Подождать 22 мин»,
 * «Ходит с 11:45», «Пройти 900 м». Не разобралось — null (экран покажет карту и «обновить»).
 */
data class RouteLeg(
    /** Остановка посадки. */
    val stop: String,
    /** Время отправления «ЧЧ:ММ» по Яндексу. */
    val departure: String?,
    /** Номер маршрута («323», «3660СК») и вид транспорта («Автобус», «Маршрутка»…). */
    val number: String,
    val kind: String,
    /** Направление («Атолино»); null — нет. */
    val direction: String?,
    /** Сколько ждать на остановке («22 мин», «1 ч 22 мин»); null — сразу. */
    val wait: String?,
    /** «Ходит с 11:45» — первый рейс позже; null — нет. */
    val runsFrom: String?,
    /** Остановок до выхода (из «Ещё N остановок» + 1); null — неизвестно. */
    val stops: Int?,
    /** Остановка выхода; null — неизвестна. */
    val exitStop: String?,
)

data class RouteSummary(
    /** Пешком до первой остановки: «11 мин», «900 м»; null — нет. */
    val walkTime: String?,
    val walkDistance: String?,
    val legs: List<RouteLeg>,
    /** Прибытие домой «ЧЧ:ММ»; в пути «2 ч 42 мин». */
    val arrival: String?,
    val total: String?,
)

object YandexRoute {
    private val KINDS = listOf("Автобус", "Маршрутка", "Троллейбус", "Трамвай", "Метро", "Электричка", "Поезд")
    private val TIME = Regex("^\\d{1,2}:\\d{2}$")
    private val LEG = Regex("^(.+?)(" + KINDS.joinToString("|") + ")$")

    fun parse(pageText: String): RouteSummary? {
        // Яндекс ставит неразрывные пробелы («96 м») — к обычным
        val all = pageText.replace('\u00A0', ' ').replace('\u202F', ' ').lines().map { it.trim() }.filter { it.isNotEmpty() }
        // Подробности начинаются после «Подробный маршрут»; без них — разбора нет
        val start = all.indexOf("Подробный маршрут").takeIf { it >= 0 } ?: return null
        val lines = all.subList(start, all.size)
        val arrival = lines.firstNotNullOfOrNull { Regex("^Прибытие в (\\d{1,2}:\\d{2})$").find(it)?.groupValues?.get(1) }
        val total = lines.getOrNull(1)?.takeIf { it.matches(Regex("^(\\d+ ч )?\\d+ мин$")) }
        val legs = ArrayList<RouteLeg>()
        for ((i, l) in lines.withIndex()) {
            val m = LEG.find(l) ?: continue
            val number = m.groupValues[1].trim()
            // Перед строкой маршрута: остановка и время отправления («Студенческая деревня», «09:57»)
            val time = lines.getOrNull(i - 1)?.takeIf { TIME.matches(it) }
            val stop = (if (time != null) lines.getOrNull(i - 2) else lines.getOrNull(i - 1)) ?: continue
            if (number.isEmpty() || number.length > 12) continue
            var direction: String? = null
            var wait: String? = null
            var runsFrom: String? = null
            var stops: Int? = null
            var exitStop: String? = null
            var j = i + 1
            while (j < lines.size) {
                val x = lines[j]
                if (LEG.matches(x) || x == "Пересадка" || x.startsWith("Пройти ")) {
                    // Перед «Пересадка»/«Пройти» — время выхода и минуты пешком, перед ними — остановка выхода
                    var k = j - 1
                    while (k > i && (TIME.matches(lines[k]) || lines[k].endsWith(" мин"))) k--
                    if (k > i) exitStop = lines[k]
                    break
                }
                Regex("^В направлении: «(.+)»$").find(x)?.let { direction = it.groupValues[1] }
                Regex("^Подождать (.+)$").find(x)?.let { wait = it.groupValues[1] }
                Regex("^Ходит с (\\d{1,2}:\\d{2})$").find(x)?.let { runsFrom = it.groupValues[1] }
                Regex("^Ещё (\\d+) останов").find(x)?.let { stops = it.groupValues[1].toInt() + 1 }
                j++
            }
            if (exitStop == null && j >= lines.size) exitStop = lines.lastOrNull { !TIME.matches(it) }
            legs += RouteLeg(stop, time, number, m.groupValues[2], direction, wait, runsFrom, stops, exitStop)
        }
        if (legs.isEmpty()) return null
        // Пешком до первой остановки: «Пройти 900 м» до первой посадки, перед ним — «11 мин»
        val firstLeg = lines.indexOfFirst { LEG.matches(it) }
        val walkIdx = lines.subList(0, firstLeg).indexOfLast { it.startsWith("Пройти ") }
        val walkDistance = if (walkIdx >= 0) lines[walkIdx].removePrefix("Пройти ").trim() else null
        val walkTime = if (walkIdx > 0) lines[walkIdx - 1].takeIf { it.endsWith("мин") } else null
        return RouteSummary(walkTime, walkDistance, legs, arrival, total)
    }
}
