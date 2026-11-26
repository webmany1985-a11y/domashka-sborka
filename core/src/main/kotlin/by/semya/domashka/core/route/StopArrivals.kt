package by.semya.domashka.core.route

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Прибытие на остановку из карточки остановки Яндекс Карт (yandex.by/maps/…/stops/stop__N/, 29.10.2026): по каждому
 * маршруту — первое прибытие («6 мин» или «11:27»), признак живого прогноза (зелёная точка, класс `_live`) и
 * следующие («38 мин, 10:57»). Строки собирает скрипт страницы в JSON `[{n, d, t, live, next, h}]`; [line] — адрес
 * страницы линии маршрута («/maps/214174/priluki/routes/bus_323/…/»): там видно, где едут автобусы (сборка 31).
 */
data class Arrival(val number: String, val direction: String, val first: String, val live: Boolean, val next: String, val line: String = "")

object StopArrivals {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String?): List<Arrival> = runCatching {
        (json.parseToJsonElement(body ?: return emptyList()) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val n = s("n").ifEmpty { return@mapNotNull null }
            Arrival(n, s("d").removePrefix("до ").trim('«', '»', ' '), s("t"), (o["live"] as? JsonPrimitive)?.booleanOrNull == true, s("next"),
                s("h").takeIf { it.startsWith("/maps/") }.orEmpty())
        }
    }.getOrDefault(emptyList())

    /**
     * Прибытие маршрута [number] (без учёта регистра); при нескольких — то, что в сторону [direction].
     * [strict] — только в сторону [direction]: у остановок по разные стороны дороги одно название (Прилуки, 29.10.2026).
     */
    fun pick(all: List<Arrival>, number: String, direction: String?, strict: Boolean = false): Arrival? {
        val same = all.filter { it.number.equals(number, ignoreCase = true) }
        val exact = same.firstOrNull { direction != null && it.direction.equals(direction, ignoreCase = true) }
        return if (strict) exact else exact ?: same.firstOrNull()
    }

    /**
     * Точка самой остановки из карточки: `"masstransitStop":{"id":"…","coordinates":[долгота,широта]` (состояние
     * страницы, сверено 13.11.2026). Сборка 60: точка, поставленная родителем на карте, у «Поселок Юбилейный» лежала
     * в 43 м от посадки, на стороне ул. Коммунальной — Яндекс вёл «2 мин, 171 м» в обход. Возвращает (широта, долгота).
     */
    fun coordinates(html: String?): Pair<Double, Double>? {
        val m = Regex("\"masstransitStop\":\\{\"id\":\"[^\"]*\",\"coordinates\":\\[([-0-9.]+),([-0-9.]+)\\]").find(html ?: return null) ?: return null
        val lon = m.groupValues[1].toDoubleOrNull() ?: return null
        val lat = m.groupValues[2].toDoubleOrNull() ?: return null
        return lat to lon
    }

    /** Карточка остановки по номеру: «stop__10044948» (страница маршрута) и «1543325438» (поиск) — оба вида открываются. */
    fun cardUrl(stopId: String): String = "https://yandex.by/maps/157/minsk/stops/$stopId/"
}

/** Остановка из выдачи поиска Яндекса: номер, название, точка. */
data class FoundStop(val id: String, val name: String, val lat: Double, val lon: Double)

/**
 * Поиск остановки по названию (yandex.by/maps/…/search/остановка Прилуки/, 29.10.2026): номер остановки — из ссылки
 * «masstransit[stopId]=N», точка — из data-coordinates («долгота,широта»). Скрипт страницы отдаёт `[{id, name, ll}]`.
 * Нужен для пересадки: номера её остановки на странице маршрута нет.
 */
object StopSearch {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(body: String?): List<FoundStop> = runCatching {
        (json.parseToJsonElement(body ?: return emptyList()) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val id = s("id").takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return@mapNotNull null
            val ll = s("ll").split(',').map { it.trim().toDoubleOrNull() }
            val lon = ll.getOrNull(0) ?: return@mapNotNull null
            val lat = ll.getOrNull(1) ?: return@mapNotNull null
            FoundStop(id, s("name"), lat, lon)
        }.distinctBy { it.id }
    }.getOrDefault(emptyList())

    /** Остановки с названием [name] (без учёта регистра и «ё»), ближние к [near] — первыми. */
    fun named(all: List<FoundStop>, name: String, near: Pair<Double, Double>?): List<FoundStop> {
        fun norm(x: String) = x.lowercase().replace('ё', 'е').trim()
        val same = all.filter { norm(it.name) == norm(name) }
        return if (near == null) same else same.sortedBy { (it.lat - near.first) * (it.lat - near.first) + (it.lon - near.second) * (it.lon - near.second) }
    }

    fun url(name: String, near: Pair<Double, Double>?): String {
        val q = java.net.URLEncoder.encode("остановка $name", "UTF-8").replace("+", "%20")
        val ll = near?.let { (lat, lon) -> String.format(java.util.Locale.ROOT, "?ll=%.6f%%2C%.6f&z=12", lon, lat) }.orEmpty()
        return "https://yandex.by/maps/157/minsk/search/$q/$ll"
    }
}
