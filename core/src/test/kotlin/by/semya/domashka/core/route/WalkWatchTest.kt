package by.semya.domashka.core.route

import by.semya.domashka.core.mesto.Point
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkWatchTest {
    // Остановка; 1° широты ≈ 111 км, 0,0001° ≈ 11 м
    private val stop = Point(53.9000, 27.5600)
    private fun north(m: Double) = Point(stop.lat + m / 111_195.0, stop.lon)

    @Test fun идёт_к_остановке_не_тревога() {
        val w = WalkWatch(stop)
        var t = 0L
        var last: WalkWatch.State? = null
        for (m in 600 downTo 100 step 20) { last = w.add(t, north(m.toDouble()), 8f); t += 3_000 }
        assertFalse(last!!.wrong)
        assertEquals(100.0, last.distM, 2.0)
    }

    @Test fun уходит_от_остановки_больше_100_м_за_минуту_тревога() {
        val w = WalkWatch(stop)
        var t = 0L
        var last: WalkWatch.State? = null
        // 300 м → 450 м за 45 с (шаг 10 м в 3 с — бегом не надо, это ~12 км/ч только для краткости теста)
        for (m in 300..450 step 10) { last = w.add(t, north(m.toDouble()), 8f); t += 3_000 }
        assertTrue(last!!.wrong)
    }

    @Test fun рост_меньше_100_м_не_тревога() {
        val w = WalkWatch(stop)
        var t = 0L
        var last: WalkWatch.State? = null
        for (m in 300..380 step 4) { last = w.add(t, north(m.toDouble()), 8f); t += 3_000 }
        assertFalse(last!!.wrong)
    }

    @Test fun повернул_обратно_тревога_снимается() {
        val w = WalkWatch(stop)
        var t = 0L
        for (m in 300..450 step 10) { w.add(t, north(m.toDouble()), 8f); t += 3_000 }
        var last: WalkWatch.State? = null
        for (m in 450 downTo 400 step 10) { last = w.add(t, north(m.toDouble()), 8f); t += 3_000 }
        assertFalse(last!!.wrong)
    }

    @Test fun одиночный_скачок_точки_не_тревога() {
        val w = WalkWatch(stop)
        var t = 0L
        for (m in 400 downTo 300 step 10) { w.add(t, north(m.toDouble()), 8f); t += 3_000 }
        val jump = w.add(t, north(600.0), 30f); t += 3_000
        assertFalse(jump!!.wrong)
        val back = w.add(t, north(290.0), 8f)
        assertFalse(back!!.wrong)
    }

    @Test fun неточная_точка_не_берётся() {
        val w = WalkWatch(stop)
        assertEquals(null, w.add(0, north(300.0), 120f))
        assertTrue(w.trail.isEmpty())
    }

    @Test fun дошёл_до_остановки_и_уехал_не_тревога() {
        val w = WalkWatch(stop)
        var t = 0L
        for (m in 200 downTo 0 step 20) { w.add(t, north(m.toDouble()), 8f); t += 3_000 }
        var last: WalkWatch.State? = null
        // Сел в автобус — едет прочь от посадки
        for (m in 0..1500 step 100) { last = w.add(t, north(m.toDouble()), 8f); t += 3_000 }
        assertTrue(last!!.reached)
        assertFalse(last.wrong)
    }

    @Test fun след_без_повторов_на_месте() {
        val w = WalkWatch(stop)
        repeat(10) { w.add(it * 3_000L, north(300.0), 5f) }
        w.add(30_000, north(280.0), 5f)
        assertEquals(2, w.trail.size)
    }

    @Test fun строка_предупреждения() {
        assertEquals(
            "Ты идёшь не туда! Остановка «У школы» — 320 м, иди по красной линии на карте",
            WalkWatch.warning("У школы", 325.0),
        )
    }
}
