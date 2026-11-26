package by.semya.domashka.core.route

import by.semya.domashka.core.mesto.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BusTrackTest {
    private val stop = Point(53.90, 27.50)

    @Test fun statesAndHeadlines() {
        val coming = BusLocator.Bus("1", "t", "311", Point(53.9162, 27.50), Point(53.915, 27.50), 0)
        val s = BusTrack.state(coming, stop)
        assertTrue(s is BusTrack.State.Coming)
        assertEquals("🚌 311 будет у остановки через ≈ 4 мин", BusTrack.headline("311", s, "5 мин"))
        assertEquals(BusTrack.State.AtStop, BusTrack.state(coming.copy(now = Point(53.9005, 27.50)), stop))
        val away = BusLocator.Bus("2", "t", "311", Point(53.91, 27.50), Point(53.92, 27.50), 0)
        assertEquals("🚌 311 уехал от остановки", BusTrack.headline("311", BusTrack.state(away, stop), null))
        assertEquals("🚌 311 пока не видно — по расписанию в 15:36", BusTrack.headline("311", BusTrack.state(null, stop), "15:36"))
        assertEquals("🚌 311 пока не видно — по расписанию через 5 мин", BusTrack.headline("311", BusTrack.State.None, "5 мин"))
    }

    @Test fun progressAndNext() {
        assertEquals(0f, BusTrack.progress(5_000.0, 5_000.0), 0.001f)
        assertEquals(1f, BusTrack.progress(100.0, 5_000.0), 0.001f)
        assertEquals(0.5f, BusTrack.progress(2_575.0, 5_000.0), 0.01f)
        assertEquals("Следующий — в 17:55, потом в 18:33", BusTrack.next("17:55, 18:33"))
        assertEquals("Следующий — в 17:55", BusTrack.next("17:55"))
        assertNull(BusTrack.next(" "))
    }
}
