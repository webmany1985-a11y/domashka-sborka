package by.semya.domashka.core.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BusOnMapTest {
    // Адрес линии 311 с карточки остановки (вид сверен 13.11.2026)
    private val line311 = "/maps/157/minsk/routes/bus_311/796d617073626d313a2f2f7472616e7369742f6c696e653f69643d31373034383633343930/"

    @Test fun lineOpensZoomedAtBoardingStopNotWholeRoute() {
        // Остановка «Приморская-1» (≈ 53.7964, 27.4619)
        assertEquals(
            "https://yandex.by$line311?ll=27.461937%2C53.796109&z=14",
            BusOnMap.url(line311, 53.796109, 27.461937),
        )
    }

    @Test fun zoomIsWhereYandexDrawsBuses() {
        // На 12 автобусов нет, с 14 есть — кнопка не должна открывать мельче
        assert(BusOnMap.ZOOM >= 14)
        assert(BusOnMap.url(line311, 53.8, 27.4)!!.endsWith("&z=14"))
    }

    @Test fun oldCenterAndZoomAndTabAreReplaced() {
        val u = BusOnMap.url("$line311?ll=27.57%2C53.90&tab=stops&z=11&mode=x", 53.796109, 27.461937)!!
        assertEquals("https://yandex.by$line311?mode=x&ll=27.461937%2C53.796109&z=14", u)
    }

    @Test fun noPointStillZooms() {
        assertEquals("https://yandex.by$line311?z=14", BusOnMap.url(line311, null, null))
        assertEquals("https://yandex.by$line311?z=14", BusOnMap.url(line311, 95.0, 27.0))
    }

    @Test fun badLineIsNull() {
        assertNull(BusOnMap.url("", 53.8, 27.4))
        assertNull(BusOnMap.url("javascript:x", 53.8, 27.4))
    }
}
