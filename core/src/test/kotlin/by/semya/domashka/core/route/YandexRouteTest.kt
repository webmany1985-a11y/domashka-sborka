package by.semya.domashka.core.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Текст подробностей маршрута Яндекс Карт (yandex.by/maps, 29.10.2026; адреса заменены). */
class YandexRouteTest {
    private fun sample(name: String) = javaClass.getResource("/route/$name")!!.readText()

    @Test fun busWithTransfer() {
        val r = YandexRoute.parse(sample("yandex-323-413.txt"))!!
        assertEquals("12:06", r.arrival)
        assertEquals("2 ч 42 мин", r.total)
        assertEquals("11 мин", r.walkTime)
        assertEquals("900 м", r.walkDistance)
        assertEquals(2, r.legs.size)
        val a = r.legs[0]
        assertEquals("Студенческая деревня", a.stop)
        assertEquals("09:57", a.departure)
        assertEquals("323", a.number)
        assertEquals("Автобус", a.kind)
        assertEquals("Атолино", a.direction)
        assertEquals("22 мин", a.wait)
        assertNull(a.runsFrom)
        assertEquals(10, a.stops)
        assertEquals("Прилуки", a.exitStop)
        val b = r.legs[1]
        assertEquals("Прилуки", b.stop)
        assertEquals("11:45", b.departure)
        assertEquals("413", b.number)
        assertEquals("1 ч 22 мин", b.wait)
        assertEquals("11:45", b.runsFrom)
        assertEquals("Приморская-1", b.exitStop)
    }

    @Test fun marshrutkaAndBus() {
        val r = YandexRoute.parse(sample("yandex-marshrutka-413.txt"))!!
        assertEquals("12:06", r.arrival)
        assertEquals(listOf("3660СК", "413"), r.legs.map { it.number })
        assertEquals("Маршрутка", r.legs[0].kind)
        assertEquals("Станция метро Октябрьская", r.legs[0].stop)
        assertEquals("09:48", r.legs[0].runsFrom)
        assertEquals("Станция метро Слуцкий Гостинец", r.legs[1].stop)
        assertEquals("96 м", r.walkDistance)
    }

    @Test fun noDetailsNoRoute() {
        assertNull(YandexRoute.parse("Маршруты\n2 ч 43 мин\nНа автобусе 323"))
        assertNull(YandexRoute.parse(""))
    }
}
