package by.semya.domashka.core.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Строки карточки остановки «Студенческая деревня» (yandex.by/maps, 29.10.2026). */
class StopArrivalsTest {
    private val body = """[
        {"n":"74С","d":"до «ДС Малиновка-4»","t":"1 мин","live":true,"next":"13, 33 мин"},
        {"n":"323","d":"до «Атолино»","t":"6 мин","live":true,"next":"38 мин, 10:57"},
        {"n":"492","d":"до «Коммунальная»","t":"11:27","live":false,"next":"13:22, 15:42"}]"""

    @Test fun pickRouteWithLiveMark() {
        val all = StopArrivals.parse(body)
        assertEquals(3, all.size)
        val a = StopArrivals.pick(all, "323", "Атолино")!!
        assertEquals("6 мин", a.first)
        assertTrue(a.live)
        assertEquals("38 мин, 10:57", a.next)
        assertEquals("Атолино", a.direction)
        assertEquals(false, StopArrivals.pick(all, "492", null)!!.live)
        assertNull(StopArrivals.pick(all, "413", null))
        assertEquals(emptyList<Arrival>(), StopArrivals.parse("не json"))
        assertEquals(emptyList<Arrival>(), StopArrivals.parse(null))
    }

    @Test fun lineLinkAndStrictDirection() {
        val all = StopArrivals.parse("""[{"n":"413","d":"до «Мариполь»","t":"11:45","live":false,"next":"","h":"/maps/214174/priluki/routes/bus_413/7965/"},
            {"n":"413","d":"до «Минск»","t":"5 мин","live":true,"next":"","h":"javascript:x"}]""")
        assertEquals("/maps/214174/priluki/routes/bus_413/7965/", StopArrivals.pick(all, "413", "Мариполь")!!.line)
        assertEquals("", StopArrivals.pick(all, "413", "Минск")!!.line)
        assertNull(StopArrivals.pick(all, "413", "Атолино", strict = true))
        assertEquals("Мариполь", StopArrivals.pick(all, "413", "Атолино")!!.direction)
        assertEquals("https://yandex.by/maps/157/minsk/stops/1543325438/", StopArrivals.cardUrl("1543325438"))
    }

    /** Состояние карточки «Поселок Юбилейный» (yandex.by/maps/…/stops/1670270692/, 13.11.2026): точка самой остановки. */
    @Test fun stopPointFromCard() {
        val html = """…"region":{},"masstransitStop":{"id":"1670270692","coordinates":[27.514586955,53.819378822],"currentTime":1794521639230,…"""
        assertEquals(53.819378822 to 27.514586955, StopArrivals.coordinates(html))
        assertNull(StopArrivals.coordinates("<html>нет состояния</html>"))
        assertNull(StopArrivals.coordinates(null))
    }

    /** Выдача поиска «остановка Прилуки» (29.10.2026): две остановки по разные стороны дороги, ряды повторяются. */
    @Test fun searchFindsBothSidesNearestFirst() {
        val body = javaClass.getResource("/route/yandex-poisk-priluki.json")!!.readText()
        val all = StopSearch.parse(body)
        assertEquals(listOf("1543325451", "1543325438"), all.map { it.id })
        assertEquals(53.793444, all[1].lat, 1e-9)
        assertEquals(27.452997, all[1].lon, 1e-9)
        val near = StopSearch.named(all, "ПРИЛУКИ", 53.7935 to 27.4531)
        assertEquals("1543325438", near.first().id)
        assertEquals(emptyList<FoundStop>(), StopSearch.named(all, "Лесная", null))
        assertEquals(
            "https://yandex.by/maps/157/minsk/search/%D0%BE%D1%81%D1%82%D0%B0%D0%BD%D0%BE%D0%B2%D0%BA%D0%B0%20%D0%9F%D1%80%D0%B8%D0%BB%D1%83%D0%BA%D0%B8/?ll=27.487800%2C53.858400&z=12",
            StopSearch.url("Прилуки", 53.8584 to 27.4878),
        )
    }
}
