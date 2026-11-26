package by.semya.domashka.core.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteBoardingTest {
    /** Данные маршрута из страницы yandex.by/maps, скачанной телефоном 13.11.2026 (Минск, 7 вариантов; урезано). */
    private val page = javaClass.getResource("/route/router-minsk-2026-11-13.html")!!.readText()

    @Test fun readsAllVariantsFromRealPage() {
        val v = RouteBoarding.variants(page)
        assertEquals(7, v.size)
        val first = v[0].first()
        assertEquals("stop__10045771", first.stopId)
        assertEquals("Ландера", first.name)
        assertEquals("16:31", first.departure)
        assertEquals(listOf("1076ТК"), first.lines)
        assertEquals(53.841380052, first.lat, 1e-9)
        assertEquals(27.484907682, first.lon, 1e-9)
        // Вариант 3: поезд от «Роща», затем маршрутка от «Курасовщина»
        assertEquals("station__lh_9614926", v[3][0].stopId)
        assertEquals("stop__10045773", v[3][1].stopId)
    }

    @Test fun chosenVariantNotTheFirstOnPage() {
        // Ошибка до сборки 71: брался первый stop__ страницы (Ландера), хотя посадка другая
        val v = listOf(
            listOf(RouteBoarding.Boarding("stop__1", "Ландера", 53.84, 27.48, "17:44", listOf("311"))),
            listOf(RouteBoarding.Boarding("stop__2", "Поселок Юбилейный", 53.85, 27.49, "17:55", listOf("311"))),
        )
        assertEquals("stop__2", RouteBoarding.pick(v, 1, "Поселок Юбилейный", "311")!!.stopId)
        // Номер варианта неизвестен (0), но название из текста маршрута — находит по нему
        assertEquals("stop__2", RouteBoarding.pick(v, 0, "Посёлок Юбилейный", "311")!!.stopId)
    }

    @Test fun stopIdWithoutPrefixIsAccepted() {
        // Маршрут от «Поселок Юбилейный» 13.11.2026 (страница со скачанного телефоном): номер без «stop__»
        val v = listOf(listOf(RouteBoarding.Boarding("1670270692", "Поселок Юбилейный", 53.819378822, 27.514586955, "17:55", listOf("311"))))
        assertEquals("1670270692", RouteBoarding.pick(v, 0, "Поселок Юбилейный", "311")!!.stopId)
    }

    @Test fun trainStationIsNotABusStop() {
        val v = RouteBoarding.variants(page)
        assertNull(RouteBoarding.pick(v, 3, "Роща", null))
    }

    @Test fun brokenPage() {
        assertEquals(emptyList<List<RouteBoarding.Boarding>>(), RouteBoarding.variants(null))
        assertEquals(emptyList<List<RouteBoarding.Boarding>>(), RouteBoarding.variants("<html>нет данных</html>"))
        assertEquals(emptyList<List<RouteBoarding.Boarding>>(), RouteBoarding.variants("\"routerResponse\":{\"routes\":[{\"paths\""))
        // Скобка внутри строки не обрывает объект
        assertEquals("""{"a":"} {"}""", RouteBoarding.extract("""x"routerResponse":{"a":"} {"},"b":1"""))
    }

    @Test fun stopAndRouteTimesAgree() {
        // Снимок 13.11.2026: у остановки 17:44, 18:22, 19:23, в маршруте 17:55 — не об одной остановке
        assertFalse(RouteBoarding.agree("17:44", "18:22, 19:23", "17:55"))
        assertTrue(RouteBoarding.agree("17:44", "17:55, 18:22", "17:55"))
        assertTrue(RouteBoarding.agree("17:54", "", "17:55"))
        assertTrue(RouteBoarding.agree("5 мин", "", "17:55"))
        assertTrue(RouteBoarding.agree("17:44", "", null))
    }
}
