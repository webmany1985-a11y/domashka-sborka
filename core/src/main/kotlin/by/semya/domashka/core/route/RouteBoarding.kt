package by.semya.domashka.core.route

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Остановка посадки — из данных маршрута в самой странице Яндекса (сборка 71, вопрос пользователя 13.11.2026:
 * «почему подойдёт по расписанию показывает разное время?» — 17:44 у остановки и 17:55 в маршруте).
 *
 * Причина расхождения: до сборки 71 остановкой посадки считался первый `stop__N` в коде страницы. Но в странице
 * лежат ВСЕ варианты маршрута (`routerResponse.routes[]`, сверено 13.11.2026 на странице, скачанной телефоном: 7
 * вариантов), и первый `stop__N` — посадка варианта №0 (а если он начинается с поезда `station__…` — вообще
 * остановка из другого варианта). Когда выбран вариант с автобусом родителя (`&rtn=N`), расписание и поиск автобуса
 * брались у чужой остановки.
 *
 * Формат (сверен 13.11.2026): `routerResponse.routes[i].paths[0].segments[]`, у поездки `type: "transport"`,
 * `stops[]` (`id`, `name`, `coordinates: [долгота, широта]`), `beginTime.text` («16:31»), `transports[].name`.
 * Образец — `core/src/test/resources/route/router-minsk-2026-11-13.html`.
 */
object RouteBoarding {
    data class Boarding(
        val stopId: String,
        val name: String,
        val lat: Double,
        val lon: Double,
        /** Отправление по плану Яндекса «ЧЧ:ММ»; null — нет. */
        val departure: String?,
        /** Номера на этой поездке («311», «1076ТК»). */
        val lines: List<String>,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private const val KEY = "\"routerResponse\":"

    /** Скрипт: кусок страницы от `"routerResponse":` (объект вырезает [extract]); нет — пустая строка. */
    const val PAGE_JS = """(function(){var h=document.documentElement.innerHTML;var i=h.indexOf('"routerResponse":');return i<0?'':h.substr(i,700000);})()"""

    /** Объект `routerResponse` из текста страницы (по парным скобкам, с учётом строк); нет — null. */
    fun extract(text: String?): String? {
        val t = text ?: return null
        val k = t.indexOf(KEY)
        if (k < 0) return null
        val start = t.indexOf('{', k + KEY.length)
        if (start < 0) return null
        var depth = 0
        var inStr = false
        var esc = false
        for (i in start until t.length) {
            val c = t[i]
            if (inStr) {
                when {
                    esc -> esc = false
                    c == '\\' -> esc = true
                    c == '"' -> inStr = false
                }
            } else when (c) {
                '"' -> inStr = true
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return t.substring(start, i + 1) }
            }
        }
        return null
    }

    /** Посадки каждого варианта по порядку (по поездке на каждую пересадку); не разобралось — пусто. */
    fun variants(text: String?): List<List<Boarding>> = runCatching {
        val root = json.parseToJsonElement(extract(text) ?: return emptyList()) as JsonObject
        (root["routes"] as? JsonArray).orEmpty().map { r ->
            val path = ((r as? JsonObject)?.get("paths") as? JsonArray)?.firstOrNull() as? JsonObject
            (path?.get("segments") as? JsonArray).orEmpty().mapNotNull { s -> boarding(s as? JsonObject) }
        }
    }.getOrDefault(emptyList())

    private fun boarding(s: JsonObject?): Boarding? {
        if (s == null || s.str("type") != "transport") return null
        val stop = (s["stops"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val c = stop["coordinates"] as? JsonArray ?: return null
        val lon = (c.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return null
        val lat = (c.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return null
        val lines = (s["transports"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name") }
        return Boarding(
            stop.str("id") ?: return null, stop.str("name").orEmpty(), lat, lon,
            (s["beginTime"] as? JsonObject)?.str("text"), lines,
        )
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.content

    /**
     * Первая посадка выбранного варианта [variant] (тот, что открыт `&rtn=N`), если её название совпадает с
     * остановкой из текста маршрута [stopName]; иначе — первая посадка любого варианта с этим названием и номером
     * [number]; иначе — выбранного варианта как есть. Поезда (`station__…`) отбрасываются: у них карточки с прибытием
     * нет. Номер остановки бывает и без приставки (сборка 72, 13.11.2026: посадка «Поселок Юбилейный» — `1670270692`;
     * сборка 71 принимала только `stop__…` и брала чужую остановку).
     */
    fun pick(variants: List<List<Boarding>>, variant: Int, stopName: String?, number: String?): Boarding? {
        fun ok(b: Boarding?) = b != null && b.stopId.isNotBlank() && !b.stopId.startsWith("station__")
        fun sameName(b: Boarding) = stopName == null || norm(b.name) == norm(stopName)
        fun hasLine(b: Boarding) = number == null || b.lines.any { it.equals(number, ignoreCase = true) }
        val chosen = variants.getOrNull(variant)?.firstOrNull()
        if (ok(chosen) && sameName(chosen!!)) return chosen
        variants.mapNotNull { it.firstOrNull() }.firstOrNull { ok(it) && sameName(it) && hasLine(it) }?.let { return it }
        variants.mapNotNull { it.firstOrNull() }.firstOrNull { ok(it) && sameName(it) }?.let { return it }
        return chosen?.takeIf { ok(it) }
    }

    private fun norm(s: String) = s.lowercase().replace('ё', 'е').replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    /**
     * Время «Подойдёт» у остановки [stopFirst] + [stopNext] («17:44», «18:22, 19:23») и отправление по маршруту
     * [routeDeparture] («17:55») — об одной остановке ли они: время маршрута есть среди рейсов остановки (±1 мин).
     * Нет данных для сравнения — true (сомнений нет).
     */
    fun agree(stopFirst: String, stopNext: String, routeDeparture: String?): Boolean {
        val dep = minutes(routeDeparture ?: return true) ?: return true
        val times = Regex("\\d{1,2}:\\d{2}").findAll("$stopFirst $stopNext").mapNotNull { minutes(it.value) }.toList()
        if (times.isEmpty()) return true
        return times.any { Math.abs(it - dep) <= 1 }
    }

    private fun minutes(hhmm: String): Int? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(hhmm.trim()) ?: return null
        return m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
    }
}
