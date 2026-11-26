package by.semya.domashka.core.route

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Путь маршрута для своей карты (сборка 83, пожелание пользователя 16.11.2026: «полностью свою карту местности… на
 * одной карте и маршрут, и 311»). Из тех же данных страницы Яндекса, что и [RouteBoarding]: у каждой поездки варианта
 * — все остановки по порядку с координатами; линия через них — путь автобуса. Пешие отрезки в данных без линии —
 * рисуются прямой.
 */
object RouteShape {
    data class Stop(val id: String, val name: String, val lat: Double, val lon: Double)
    data class Leg(val lines: List<String>, val stops: List<Stop>)

    private val json = Json { ignoreUnknownKeys = true }

    /** Поездки всех вариантов маршрута; не разобралось — пусто. */
    fun variants(text: String?): List<List<Leg>> = runCatching {
        val root = json.parseToJsonElement(RouteBoarding.extract(text) ?: return emptyList()) as JsonObject
        (root["routes"] as? JsonArray).orEmpty().map { r ->
            val path = ((r as? JsonObject)?.get("paths") as? JsonArray)?.firstOrNull() as? JsonObject
            (path?.get("segments") as? JsonArray).orEmpty().mapNotNull { leg(it as? JsonObject) }
        }
    }.getOrDefault(emptyList())

    /**
     * Поездки варианта, который начинается с посадки [boardingStopId] (так же выбирает посадку [RouteBoarding.pick]);
     * такого нет — вариант [variant].
     */
    fun legs(text: String?, boardingStopId: String?, variant: Int): List<Leg> {
        val all = variants(text)
        fun starts(v: List<Leg>) = boardingStopId != null && v.firstOrNull()?.stops?.firstOrNull()?.id == boardingStopId
        // Одна посадка бывает у нескольких вариантов — выбранный впереди
        all.getOrNull(variant)?.takeIf { starts(it) }?.let { return it }
        return all.firstOrNull { starts(it) } ?: all.getOrNull(variant) ?: emptyList()
    }

    private fun leg(s: JsonObject?): Leg? {
        if (s == null || (s["type"] as? JsonPrimitive)?.content != "transport") return null
        val stops = (s["stops"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val c = o["coordinates"] as? JsonArray ?: return@mapNotNull null
            val lon = (c.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            val lat = (c.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            Stop((o["id"] as? JsonPrimitive)?.content.orEmpty(), (o["name"] as? JsonPrimitive)?.content.orEmpty(), lat, lon)
        }
        if (stops.size < 2) return null
        val lines = (s["transports"] as? JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.content }
        return Leg(lines, stops)
    }
}
