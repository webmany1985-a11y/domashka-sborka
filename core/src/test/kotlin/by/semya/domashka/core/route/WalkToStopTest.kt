package by.semya.domashka.core.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkToStopTest {
    // Минск: точка в ~350 м к северу от остановки (0,00315° широты ≈ 350 м)
    private val stopLat = 53.9000
    private val stopLon = 27.5600

    @Test fun distanceIsMeters() {
        assertEquals(350.0, WalkToStop.distanceM(stopLat, stopLon, stopLat + 0.003147, stopLon), 2.0)
        assertEquals(0.0, WalkToStop.distanceM(stopLat, stopLon, stopLat, stopLon), 0.001)
    }

    @Test fun freshFixGivesChildWalkingTime() {
        val w = WalkToStop.estimate(WalkToStop.Fix(stopLat + 0.003147, stopLon, ageMs = 30_000), stopLat, stopLon)!!
        // 350 м × 1,3 = 455 м; 60 м/мин → 8 мин
        assertEquals(8, w.minutes)
        assertEquals(450, w.meters)
        assertEquals("от тебя сейчас ~8 мин, 450 м", WalkToStop.describe(w))
    }

    @Test fun oldOrMissingFixGivesNothing() {
        // старше 2 минут — не считается (не от дома, не от школы, не от старой точки)
        assertNull(WalkToStop.estimate(WalkToStop.Fix(stopLat + 0.003, stopLon, ageMs = 2 * 60_000L + 1), stopLat, stopLon))
        assertNull(WalkToStop.estimate(null, stopLat, stopLon))
        assertNull(WalkToStop.estimate(WalkToStop.Fix(stopLat, stopLon, ageMs = 1000), null, stopLon))
        assertNull(WalkToStop.estimate(WalkToStop.Fix(Double.NaN, stopLon, ageMs = 1000), stopLat, stopLon))
        assertNull(WalkToStop.estimate(WalkToStop.Fix(stopLat, stopLon, ageMs = -5), stopLat, stopLon))
    }

    @Test fun atStopAndFarAway() {
        val near = WalkToStop.estimate(WalkToStop.Fix(stopLat + 0.0002, stopLon, ageMs = 0), stopLat, stopLon)!!
        assertTrue(near.atStop)
        assertEquals("ты уже на остановке", WalkToStop.describe(near))
        // ~1,5 км по прямой → ~1,9 км, 33 мин
        val far = WalkToStop.estimate(WalkToStop.Fix(stopLat + 0.0135, stopLon, ageMs = 0), stopLat, stopLon)!!
        assertEquals("от тебя сейчас ~33 мин, 2,0 км", WalkToStop.describe(far))
    }
}
