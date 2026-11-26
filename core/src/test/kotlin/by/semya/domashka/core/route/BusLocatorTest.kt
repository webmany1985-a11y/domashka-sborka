package by.semya.domashka.core.route

import by.semya.domashka.core.mesto.Geo
import by.semya.domashka.core.mesto.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BusLocatorTest {
    /** Настоящий ответ страницы линии 100 (Минск, 13.11.2026, окно 2000×2000, масштаб 14). */
    private val real = javaClass.getResource("/route/vehicles-100-2026-11-13.json")!!.readText()

    @Test fun parsesRealYandexAnswer() {
        val buses = BusLocator.parse(real)
        assertEquals(10, buses.size)
        val b = buses.first()
        assertEquals("100", b.number)
        assertEquals("64675|00444960", b.id)
        assertEquals("4962467186", b.threadId)
        assertEquals(Point(53.915644, 27.583644), b.now)
        assertEquals(Point(53.913328, 27.580474), b.next)
        assertTrue(b.time > 1_794_000_000L)
        // Все в Минске
        buses.forEach { assertTrue(it.now.lat in 53.8..54.0 && it.now.lon in 27.4..27.8) }
    }

    @Test fun picksNearestBusDrivingTowardsStop() {
        val buses = BusLocator.parse(real)
        // Остановка чуть по ходу первого автобуса (он едет на юго-запад)
        val stop = Point(53.9105, 27.5768)
        val b = BusLocator.approaching(buses, stop, "100")
        assertNotNull(b)
        assertTrue(Geo.distanceM(b!!.now, stop) > Geo.distanceM(b.next, stop))
        // Ближе него приближающихся нет
        buses.filter { Geo.distanceM(it.now, stop) - Geo.distanceM(it.next, stop) >= BusLocator.MIN_APPROACH_M }
            .forEach { assertTrue(Geo.distanceM(it.now, stop) >= Geo.distanceM(b.now, stop)) }
    }

    @Test fun busThatPassedTheStopIsNotChosen() {
        val stop = Point(53.90, 27.50)
        val away = BusLocator.Bus("1", "t", "311", Point(53.901, 27.501), Point(53.905, 27.505), 0) // уезжает
        val coming = BusLocator.Bus("2", "t", "311", Point(53.95, 27.55), Point(53.948, 27.548), 0) // едет к остановке
        assertEquals("2", BusLocator.approaching(listOf(away, coming), stop, "311")!!.id)
        assertNull(BusLocator.approaching(listOf(away), stop, "311"))
    }

    @Test fun standingBusAndOtherNumbersIgnored() {
        val stop = Point(53.90, 27.50)
        val standing = BusLocator.Bus("1", "t", "311", Point(53.91, 27.51), Point(53.91, 27.51), 0)
        val other = BusLocator.Bus("2", "t", "323", Point(53.92, 27.52), Point(53.915, 27.515), 0)
        assertNull(BusLocator.approaching(listOf(standing, other), stop, "311"))
    }

    @Test fun brokenAnswerIsEmpty() {
        assertEquals(emptyList<BusLocator.Bus>(), BusLocator.parse(null))
        assertEquals(emptyList<BusLocator.Bus>(), BusLocator.parse("мусор"))
        assertEquals(emptyList<BusLocator.Bus>(), BusLocator.parse("""{"data":{"vehicles":[{"features":[]}]}}"""))
    }

    @Test fun textForMark() {
        val stop = Point(53.90, 27.50)
        val b = BusLocator.Bus("1", "t", "311", Point(53.9162, 27.50), Point(53.915, 27.50), 0)
        // 1,8 км без данных о скорости — 7 м/с: ≈ 4 мин
        assertEquals("🚌 311 едет к тебе: 1,8 км, ≈ 4 мин", BusLocator.describe("311", b, stop))
        assertEquals("🚌 311 уже у остановки", BusLocator.describe("311", b.copy(now = Point(53.9005, 27.50)), stop))
    }

    @Test fun speedFromRealTrajectory() {
        val b = BusLocator.parse(real).first()
        val v = b.speed!!
        // Длина траектории / сумма duration (42 + 53 с) — городской автобус
        assertTrue("скорость $v", v in 1.0..20.0)
    }

    @Test fun etaUsesSpeedWithinLimits() {
        val stop = Point(53.90, 27.50)
        val b = BusLocator.Bus("1", "t", "311", Point(53.9081, 27.50), Point(53.9075, 27.50), 0) // ≈ 900 м
        assertEquals(2, BusLocator.etaMin(b, stop)) // 7 м/с по умолчанию
        assertEquals(5, BusLocator.etaMin(b.copy(speed = 0.5), stop)) // стоял в пробке — не меньше 3 м/с
        assertEquals(1, BusLocator.etaMin(b.copy(speed = 40.0), stop)) // сбой — не больше 15 м/с
        assertEquals(1, BusLocator.etaMin(b.copy(now = Point(53.9001, 27.50)), stop)) // не меньше минуты
        assertEquals("🚌 311 едет к тебе: 900 м, ≈ 2 мин", BusLocator.describe("311", b, stop))
    }

    @Test fun mapOpensAtTheBus() {
        val b = BusLocator.Bus("1", "t", "311", Point(53.9162, 27.4619), Point(53.915, 27.46), 0)
        assertEquals("https://yandex.by/maps/157/minsk/routes/bus_311/x/?ll=27.461900%2C53.916200&z=15",
            BusOnMap.url("/maps/157/minsk/routes/bus_311/x/", b.now.lat, b.now.lon, BusOnMap.BUS_ZOOM))
    }

    // Сборка 80: «Где 311?» — где автобус на маршруте, даже если он не едет к остановке
    @Test fun pickAnyBusOfLineWhenNoneApproaching() {
        val stop = Point(53.90, 27.50)
        val away = BusLocator.Bus("1", "t", "311", Point(53.95, 27.50), Point(53.96, 27.50), 0)
        val standing = BusLocator.Bus("2", "t", "311", Point(53.80, 27.50), Point(53.80, 27.50), 0)
        val other = BusLocator.Bus("3", "t", "323", Point(53.901, 27.50), Point(53.9005, 27.50), 0)
        assertEquals("1", BusLocator.pick(listOf(away, standing, other), stop, "311")!!.id) // ближайший из 311
        val coming = BusLocator.Bus("4", "t", "311", Point(54.00, 27.50), Point(53.99, 27.50), 0)
        assertEquals("4", BusLocator.pick(listOf(away, standing, coming), stop, "311")!!.id) // подъезжающий важнее
        assertNull(BusLocator.pick(listOf(other), stop, "311"))
        assertEquals("🚌 311 сейчас в 5,6 км от остановки — едет от неё", BusLocator.describe("311", away, stop))
        assertEquals("🚌 311 сейчас в 11,1 км от остановки — стоит", BusLocator.describe("311", standing, stop))
    }

    @Test fun scanGridCoversAboutThirtyKm() {
        val stop = Point(53.7000, 27.4000)
        val c = BusLocator.scanCenters(stop)
        assertEquals(9, c.size)
        assertEquals(stop, c.first())
        c.drop(1).forEach { val d = Geo.distanceM(stop, it); assertTrue(d in 9_900.0..14_200.0) }
        // соседние участки по 10 км — окна по ≈11 км перекрываются
        assertEquals(10_000.0, Geo.distanceM(c[0], c[1]), 50.0)
    }

    @Test fun mergeKeepsOneRecordPerBus() {
        val a = BusLocator.Bus("1", "t", "311", Point(53.9, 27.5), Point(53.9, 27.5), 10)
        val b = a.copy(now = Point(53.91, 27.5), time = 20)
        val m = BusLocator.merge(listOf(listOf(a), listOf(b, a.copy(id = "2"))))
        assertEquals(2, m.size)
        assertEquals(20L, m.first { it.id == "1" }.time)
    }

    // Сборка 86: конечная за выходом Ивана — участки вдоль линии в обе стороны
    @Test fun lineCentersReachTerminals() {
        val board = Point(53.8279, 27.5080) // посадка
        val exit = Point(53.7000, 27.4000)  // «Приморская», ≈11 км к юго-западу
        val c = BusLocator.lineCenters(board, exit)
        assertTrue(c.size > 9)
        // самый дальний участок за выходом — ещё ≈20 км дальше по той же линии
        val far = c.maxBy { Geo.distanceM(board, it) }
        assertTrue(Geo.distanceM(board, far) > 28_000)
        // участки не дублируются
        c.forEachIndexed { i, a -> c.drop(i + 1).forEach { b -> assertTrue(Geo.distanceM(a, b) >= 4_900) } }
        assertEquals(9, BusLocator.lineCenters(board, null).size)
    }

    // Сборка 87: поворот значка и цвет по направлению
    @Test fun bearingAndWay() {
        val north = BusLocator.Bus("1", "t", "311", Point(53.90, 27.50), Point(53.91, 27.50), 0)
        assertEquals(0.0, BusLocator.bearing(north), 1.0)
        val east = north.copy(next = Point(53.90, 27.52))
        assertEquals(90.0, BusLocator.bearing(east), 1.0)
        assertEquals(270.0, BusLocator.bearing(north.copy(next = Point(53.90, 27.48))), 1.0)
        // Маршрут посадка → выход на юго-запад (как у Ивана): едет на юго-запад — к дому, на северо-восток — к школе
        val board = Point(53.8279, 27.5080); val exit = Point(53.7000, 27.4000)
        val sw = BusLocator.Bus("2", "t", "311", Point(53.80, 27.48), Point(53.795, 27.475), 0)
        assertEquals(BusLocator.Way.HOME, BusLocator.way(sw, board, exit))
        assertEquals(BusLocator.Way.SCHOOL, BusLocator.way(sw.copy(now = sw.next, next = sw.now), board, exit))
        assertEquals(BusLocator.Way.STANDING, BusLocator.way(sw.copy(next = sw.now), board, exit))
    }
}
