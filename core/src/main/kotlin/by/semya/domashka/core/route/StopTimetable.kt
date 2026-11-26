package by.semya.domashka.core.route

import java.time.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Отправление по расписанию: «13:49» и момент в секундах от 1970 (0 — неизвестен, только часы). */
data class Departure(val time: String, val at: Long)

/**
 * Расписание маршрута на остановке на день — вкладка «Расписание» карточки остановки Яндекс Карт
 * (`…/stops/stop__N/?tab=timetable`, задача 2026-11-13-domashka-raspisanie-na-den). Данные страницы устроены как
 * состояние карточки остановки (сверено по странице 13.11.2026): `transports[]` — {name: «323», threads[]: {description,
 * EssentialStops[] (последняя — `info.lastStop`), BriefSchedule.Events[].Scheduled {value, text}}}. Ответ вкладки
 * перехватывается в окне на телефоне; где лежит массив `transports`, не важно — ищется на любой глубине.
 * Запасной путь — строки вёрстки вкладки `[{n, d, t}]` (`masstransit-timetable-view__time`).
 */
object StopTimetable {
    private val json = Json { ignoreUnknownKeys = true }
    private val CLOCK = Regex("^\\d{1,2}:\\d{2}$")

    /** Отправления маршрута [number] в сторону [direction] из данных страницы; по времени, без повторов. */
    fun parseData(body: String?, number: String, direction: String?): List<Departure> = runCatching {
        val root = json.parseToJsonElement(body ?: return emptyList())
        val threads = ArrayList<JsonObject>()
        transports(root).filter { (it["name"] as? JsonPrimitive)?.contentOrNull?.trim().equals(number, ignoreCase = true) }
            .forEach { t -> (t["threads"] as? JsonArray)?.forEach { th -> (th as? JsonObject)?.let(threads::add) } }
        val towards = direction?.let { d -> threads.filter { same(lastStop(it), d) || same(s(it, "description"), d) } }.orEmpty()
        (towards.ifEmpty { threads }).flatMap { th ->
            val events = ((th["BriefSchedule"] as? JsonObject)?.get("Events") as? JsonArray).orEmpty()
            events.mapNotNull { e ->
                val sch = (e as? JsonObject)?.get("Scheduled") as? JsonObject ?: return@mapNotNull null
                val text = s(sch, "text").takeIf { CLOCK.matches(it) } ?: return@mapNotNull null
                Departure(text, s(sch, "value").toLongOrNull() ?: 0L)
            }
        }.distinct().sortedWith(compareBy({ it.at }, { minutes(it.time) }))
    }.getOrDefault(emptyList())

    /** Запасной путь: строки вёрстки вкладки `[{n, d, t}]` — по порядку страницы, время только часами. */
    fun parseRows(body: String?, number: String, direction: String?): List<Departure> = runCatching {
        val rows = (json.parseToJsonElement(body ?: return emptyList()) as JsonArray).mapNotNull { it as? JsonObject }
            .filter { s(it, "n").equals(number, ignoreCase = true) && CLOCK.matches(s(it, "t")) }
        val towards = direction?.let { d -> rows.filter { same(s(it, "d"), d) } }.orEmpty()
        (towards.ifEmpty { rows }).map { Departure(s(it, "t"), 0L) }.distinct().sortedBy { minutes(it.time) }
    }.getOrDefault(emptyList())

    /** Ещё не ушедшие: по моменту, если он есть, иначе по часам (минута в минуту — ещё не ушёл). */
    fun upcoming(all: List<Departure>, nowEpochSec: Long, now: LocalTime): List<Departure> {
        val clock = now.hour * 60 + now.minute
        return all.filter { if (it.at > 0) it.at >= nowEpochSec - 59 else minutes(it.time) >= clock }
    }

    fun url(stopId: String): String = StopArrivals.cardUrl(stopId) + "?tab=timetable"

    private fun transports(e: JsonElement): List<JsonObject> = when (e) {
        is JsonObject -> e.entries.flatMap { (k, v) ->
            if (k == "transports" && v is JsonArray) v.mapNotNull { it as? JsonObject } + v.flatMap(::transports) else transports(v)
        }
        is JsonArray -> e.flatMap(::transports)
        else -> emptyList()
    }

    private fun lastStop(th: JsonObject): String =
        (th["EssentialStops"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?.lastOrNull { ((it["info"] as? JsonObject)?.get("lastStop") as? JsonPrimitive)?.contentOrNull == "true" }
            ?.let { s(it, "name") }.orEmpty()

    private fun s(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun norm(x: String) = x.lowercase().replace('ё', 'е').removePrefix("до ").trim('«', '»', ' ')

    private fun same(a: String, b: String) = a.isNotBlank() && b.isNotBlank() && norm(a) == norm(b)

    private fun minutes(t: String): Int = t.split(':').let { (it[0].toIntOrNull() ?: 0) * 60 + (it.getOrNull(1)?.toIntOrNull() ?: 0) }
}
