package by.semya.domashka.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeRouteTest {
    @Test fun yandexTransitRouteToAddress() {
        // Ссылка того же вида открыла на телефоне маршрут «Моё местоположение → Примерная улица, 5» (29.10.2026)
        assertEquals(
            "https://yandex.by/maps/?rtext=~%D0%9F%D1%80%D0%B8%D0%BC%D0%B5%D1%80%D0%BD%D0%B0%D1%8F%205&rtt=mt",
            HomeRoute.yandexUrl("  Примерная 5 "),
        )
        assertNull(HomeRoute.yandexUrl("   "))
        assertEquals(
            "https://yandex.by/maps/?rtext=53.858400%2C27.487800~%D0%94%D0%BE%D0%BC&rtt=mt",
            HomeRoute.yandexUrl("Дом", 53.8584 to 27.4878),
        )
    }

    @Test fun stopRoundTrip() {
        val s = HomeRoute.formatStop(53.85842, 27.48781, "У школы")
        assertEquals("53.858420,27.487810|У школы", s)
        assertEquals((53.85842 to 27.48781) to "У школы", HomeRoute.parseStop(s))
        assertNull(HomeRoute.parseStop(""))
        assertNull(HomeRoute.parseStop("абв|x"))
        assertNull(HomeRoute.parseStop("95,10|x"))
    }

    @Test fun severalStopsAndOldSingleValue() {
        // Запись сборок 29–30 — одна остановка без номера — читается как список из одной
        assertEquals(listOf(SavedStop(53.85842, 27.48781, "У школы")), HomeRoute.parseStops("53.858420,27.487810|У школы"))
        val two = listOf(
            SavedStop(53.8584, 27.4878, "У школы", "stop__10044948"),
            SavedStop(53.75, 27.43, "У бабушки"),
        )
        val text = HomeRoute.formatStops(two)
        assertEquals("53.858400,27.487800|У школы|stop__10044948\n53.750000,27.430000|У бабушки", text)
        assertEquals(two, HomeRoute.parseStops(text))
        assertEquals((53.8584 to 27.4878) to "У школы", HomeRoute.parseStop(text.lines()[0]))
        assertEquals(emptyList<SavedStop>(), HomeRoute.parseStops(""))
    }

    @Test fun stopFromYandexCardUrl() {
        assertEquals(
            Triple("stop__10044948", 53.858412, 27.487801),
            HomeRoute.stopFromYandexUrl("https://yandex.by/maps/157/minsk/stops/stop__10044948/?ll=27.487801%2C53.858412&z=17"),
        )
        assertEquals(
            Triple("stop__1", 53.9, 27.5),
            HomeRoute.stopFromYandexUrl("https://yandex.by/maps/stops/stop__1/?z=16&ll=27.5,53.9"),
        )
        assertEquals(
            Triple("1543325438", 53.793444, 27.452997),
            HomeRoute.stopFromYandexUrl("https://yandex.by/maps/214174/priluki/stops/1543325438/?ll=27.452997,53.793444&tab=overview&z=16"),
        )
        assertNull(HomeRoute.stopFromYandexUrl("https://yandex.by/maps/157/minsk/?ll=27.5%2C53.9"))
        assertNull(HomeRoute.stopFromYandexUrl("https://yandex.by/maps/157/minsk/stops/stop__1/"))
    }
}
