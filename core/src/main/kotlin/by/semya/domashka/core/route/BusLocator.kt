package by.semya.domashka.core.route

import by.semya.domashka.core.mesto.Geo
import by.semya.domashka.core.mesto.Point
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Где сейчас автобус линии (сборка 68, просьба пользователя 13.11.2026: «нажав одну кнопку, быстро понять, где
 * находится автобус»). Страница линии Яндекса сама запрашивает автобусы для видимой области карты
 * (`getVehiclesInfoWithRegion`); приложение открывает её в невидимом большом окне (≈11×11 км на масштабе 14 —
 * проверено 13.11.2026: окно 2000×2000 — 10 автобусов линии 100 за 3 с) и только читает полученный страницей ответ.
 *
 * Формат ответа (сверен 13.11.2026): `data.vehicles[]` — у каждого `properties.VehicleMetaData.Transport` (`id`,
 * `threadId`, `name`) и `features[]` — отрезки траектории `LineString` (`coordinates: [[долгота, широта], …]`) со
 * временем `TrajectorySegmentMetaData.time` (с). Первая точка — где автобус сейчас, последняя — куда он едет в
 * ближайшую минуту.
 */
object BusLocator {
    /** [speed] — средняя скорость по траектории (м/с): длина пути / сумма `TrajectorySegmentMetaData.duration`; null — нет данных. */
    data class Bus(
        val id: String, val threadId: String, val number: String, val now: Point, val next: Point, val time: Long,
        val speed: Double? = null,
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(text: String?): List<Bus> = runCatching {
        val root = json.parseToJsonElement(text ?: return emptyList()) as JsonObject
        val list = ((root["data"] as? JsonObject)?.get("vehicles") as? JsonArray).orEmpty()
        list.mapNotNull { v -> runCatching { bus(v as JsonObject) }.getOrNull() }
    }.getOrDefault(emptyList())

    private fun bus(v: JsonObject): Bus? {
        val t = ((v["properties"] as? JsonObject)?.get("VehicleMetaData") as? JsonObject)?.get("Transport") as? JsonObject ?: return null
        val feats = (v["features"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val points = feats.flatMap { f -> ((f["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray).orEmpty().mapNotNull(::point) }
        if (points.isEmpty()) return null
        val time = feats.firstOrNull()?.let { ((it["properties"] as? JsonObject)?.get("TrajectorySegmentMetaData") as? JsonObject)?.get("time") }
            ?.let { (it as? JsonPrimitive)?.longOrNull } ?: 0L
        val duration = feats.sumOf { f ->
            (((f["properties"] as? JsonObject)?.get("TrajectorySegmentMetaData") as? JsonObject)?.get("duration") as? JsonPrimitive)
                ?.doubleOrNull ?: 0.0
        }
        val length = points.zipWithNext { a, b -> Geo.distanceM(a, b) }.sum()
        val speed = if (duration > 0 && length > 0) length / duration else null
        return Bus(t.str("id") ?: return null, t.str("threadId").orEmpty(), t.str("name").orEmpty(), points.first(), points.last(), time, speed)
    }

    private fun point(e: kotlinx.serialization.json.JsonElement): Point? {
        val a = e as? JsonArray ?: return null
        val lon = (a.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return null
        val lat = (a.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return null
        return Point(lat, lon)
    }

    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.content

    /**
     * Автобус, который едет к остановке [stop]: из приближающихся (за ближайшую минуту станет ближе хотя бы на
     * [MIN_APPROACH_M]) — ближайший; никто не приближается (стоит на конечной, все уехали) — null. [number] — номер
     * линии («311»), чужие номера не берутся. Встречный автобус по другой стороне улицы тоже приближается — направление
     * по траектории не различить; он отсеивается, только когда уже проехал остановку.
     */
    fun approaching(buses: List<Bus>, stop: Point, number: String? = null): Bus? =
        buses.asSequence()
            .filter { number == null || it.number.isEmpty() || it.number.equals(number, ignoreCase = true) }
            .filter { Geo.distanceM(it.now, stop) - Geo.distanceM(it.next, stop) >= MIN_APPROACH_M }
            .minByOrNull { Geo.distanceM(it.now, stop) }

    /** Приближение меньше этого (м) — стоит или едет мимо. */
    const val MIN_APPROACH_M = 15.0

    /** Куда автобус движется относительно остановки за ближайшую минуту. */
    enum class Heading { TO_STOP, AWAY, STANDING }

    fun heading(bus: Bus, stop: Point): Heading {
        val d = Geo.distanceM(bus.now, stop) - Geo.distanceM(bus.next, stop)
        return when {
            d >= MIN_APPROACH_M -> Heading.TO_STOP
            d <= -MIN_APPROACH_M -> Heading.AWAY
            else -> Heading.STANDING
        }
    }

    /**
     * Автобус линии [number] для кнопки «Где 311?» (сборка 80, пожелание пользователя 16.11.2026: «кнопка просто
     * находила, где движется автобус по своему маршруту»): подъезжающий к [stop] — ближайший из них; нет таких —
     * ближайший из любых автобусов линии (уехал, стоит на конечной). Нет автобусов линии — null.
     */
    fun pick(buses: List<Bus>, stop: Point, number: String? = null): Bus? {
        val line = buses.filter { number == null || it.number.isEmpty() || it.number.equals(number, ignoreCase = true) }
        return approaching(line, stop) ?: line.minByOrNull { Geo.distanceM(it.now, stop) }
    }

    /** Шаг сетки участков поиска, м: окно 2000 px на масштабе 14 — ≈11 км, шаг меньше — участки с перекрытием. */
    const val SCAN_STEP_M = 10_000.0

    /**
     * Центры участков поиска вокруг [stop]: сама остановка, затем 8 соседних (сетка 3×3, ≈33×33 км — весь
     * пригородный маршрут). Яндекс отдаёт автобусы только для видимой части приближенной карты ([BusOnMap.ZOOM]).
     */
    fun scanCenters(stop: Point, stepM: Double = SCAN_STEP_M): List<Point> {
        val dLat = stepM / 111_320.0
        val dLon = stepM / (111_320.0 * Math.cos(Math.toRadians(stop.lat)))
        val order = listOf(0 to 0, -1 to 0, 1 to 0, 0 to -1, 0 to 1, -1 to -1, -1 to 1, 1 to -1, 1 to 1)
        return order.map { (y, x) -> Point(stop.lat + y * dLat, stop.lon + x * dLon) }
    }

    /**
     * Участки поиска вдоль линии (сборка 86, пожелание пользователя 16.11.2026: «чтобы на конечной тоже автобус
     * отображался»): сетка у остановки посадки [stop] ([scanCenters]) и, по линии посадка → выход [exit], — у выхода и
     * дальше за ним на [beyond] шагов (там конечная, куда едет автобус), и столько же в обратную сторону за посадкой
     * (другая конечная). Участки ближе [SCAN_STEP_M]/2 к уже взятым не повторяются.
     */
    fun lineCenters(stop: Point, exit: Point?, beyond: Int = 2, stepM: Double = SCAN_STEP_M): List<Point> {
        val out = ArrayList(scanCenters(stop, stepM))
        if (exit != null) {
            val d = Geo.distanceM(stop, exit)
            if (d > 500) {
                val dLat = (exit.lat - stop.lat) / d * stepM
                val dLon = (exit.lon - stop.lon) / d * stepM
                val along = listOf(exit) + (1..beyond).map { k -> Point(exit.lat + k * dLat, exit.lon + k * dLon) } +
                    (1..beyond).map { k -> Point(stop.lat - (k + 1) * dLat, stop.lon - (k + 1) * dLon) }
                for (p in along) if (out.none { Geo.distanceM(it, p) < stepM / 2 }) out += p
            }
        }
        return out
    }

    /** Куда смотрит автобус: градусы по часовой стрелке от севера, по траектории (где сейчас → где через минуту). */
    fun bearing(bus: Bus): Double {
        val dy = (bus.next.lat - bus.now.lat) * 111_320.0
        val dx = (bus.next.lon - bus.now.lon) * 111_320.0 * Math.cos(Math.toRadians(bus.now.lat))
        return (Math.toDegrees(Math.atan2(dx, dy)) + 360.0) % 360.0
    }

    /** Направление для цвета значка (сборка 87): к дому, к школе, стоит. */
    enum class Way { HOME, SCHOOL, STANDING }

    /**
     * В какую сторону едет автобус (пожелание пользователя 16.11.2026: «в сторону дома синего цвета, в сторону школы
     * красного»): движение по ходу маршрута посадка [board] → выход [exit] — к дому, против — к школе; сдвиг за
     * минуту меньше [MIN_APPROACH_M] — стоит.
     */
    fun way(bus: Bus, board: Point, exit: Point): Way {
        val k = Math.cos(Math.toRadians(bus.now.lat))
        val mx = (bus.next.lon - bus.now.lon) * k; val my = bus.next.lat - bus.now.lat
        if (Geo.distanceM(bus.now, bus.next) < MIN_APPROACH_M) return Way.STANDING
        val rx = (exit.lon - board.lon) * k; val ry = exit.lat - board.lat
        return if (mx * rx + my * ry >= 0) Way.HOME else Way.SCHOOL
    }

    /** Свести автобусы нескольких участков: один автобус ([Bus.id]) — одна запись, самая свежая по [Bus.time]. */
    fun merge(lists: List<List<Bus>>): List<Bus> =
        lists.flatten().groupBy { it.id }.values.map { same -> same.maxBy { it.time } }

    /** Скорость для оценки времени (м/с): по траектории, в пределах [MIN_SPEED]–[MAX_SPEED]; нет данных — [DEFAULT_SPEED]. */
    fun speedOf(bus: Bus): Double = bus.speed?.coerceIn(MIN_SPEED, MAX_SPEED) ?: DEFAULT_SPEED

    /** Через сколько минут автобус у остановки (по прямой и скорости из траектории), не меньше 1. */
    fun etaMin(bus: Bus, stop: Point): Int = maxOf(1, Math.round(Geo.distanceM(bus.now, stop) / speedOf(bus) / 60.0).toInt())

    const val MIN_SPEED = 3.0
    const val MAX_SPEED = 15.0
    const val DEFAULT_SPEED = 7.0

    /**
     * Главная строка, когда автобус найден (сборка 70, просьба пользователя 13.11.2026: «путаница с расписанием»):
     * «🚌 311 едет к тебе: 890 м, ≈ 2 мин» / «🚌 311 уже у остановки». Расписание при этом — мелко, отдельно.
     */
    fun describe(number: String, bus: Bus, stop: Point): String {
        val d = Geo.distanceM(bus.now, stop)
        return when {
            d < 150 -> "🚌 $number уже у остановки"
            heading(bus, stop) == Heading.TO_STOP -> "🚌 $number едет к тебе: ${Geo.describe(d)}, ≈ ${etaMin(bus, stop)} мин"
            heading(bus, stop) == Heading.AWAY -> "🚌 $number сейчас в ${Geo.describe(d)} от остановки — едет от неё"
            else -> "🚌 $number сейчас в ${Geo.describe(d)} от остановки — стоит"
        }
    }

    /**
     * Скрипт до загрузки страницы: сохраняет последний ответ с автобусами в `window.__dmVeh` (страница запрашивает
     * их сама и повторяет, пока открыта). Запросы страницы не меняются — только читается ответ.
     */
    const val HOOK_JS = """(function(){if(window.__dmVehHook)return;window.__dmVehHook=1;
function keep(u,t){try{if(String(u||'').indexOf('getVehiclesInfo')>=0&&typeof t==='string'&&t.indexOf('vehicles')>=0)window.__dmVeh=t;}catch(e){}}
var f=window.fetch;if(f)window.fetch=function(i,o){var u=typeof i==='string'?i:(i&&i.url);var p=f.apply(this,arguments);
try{if(String(u||'').indexOf('getVehiclesInfo')>=0)p.then(function(r){r.clone().text().then(function(t){keep(u,t);});}).catch(function(){});}catch(e){}return p;};
var X=window.XMLHttpRequest&&XMLHttpRequest.prototype;if(X){var op=X.open,sd=X.send;X.open=function(m,u){this.__dmVu=u;return op.apply(this,arguments);};
X.send=function(){var x=this;try{if(String(x.__dmVu||'').indexOf('getVehiclesInfo')>=0)x.addEventListener('load',function(){try{keep(x.__dmVu,(x.responseType===''||x.responseType==='text')?x.responseText:JSON.stringify(x.response));}catch(e){}});}catch(e){}
return sd.apply(this,arguments);};}})()"""
}
