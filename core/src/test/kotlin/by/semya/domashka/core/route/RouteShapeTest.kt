package by.semya.domashka.core.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteShapeTest {
    private val page = javaClass.getResource("/route/router-minsk-2026-11-13.html")!!.readText()

    @Test fun legsWithAllStopsFromRealPage() {
        val v = RouteShape.variants(page)
        assertTrue(v.size >= 2)
        val first = v.first { it.isNotEmpty() }.first()
        assertTrue(first.stops.size >= 2)
        // Все остановки — в Минске и окрестностях, координаты не перепутаны местами
        v.flatten().flatMap { it.stops }.forEach { assertTrue(it.lat in 53.5..54.2 && it.lon in 27.0..28.0) }
    }

    @Test fun variantChosenByBoardingStop() {
        val v = RouteShape.variants(page)
        // Посадка, с которой начинается один-единственный вариант, — выбирается он, какой бы номер ни был открыт
        val firstIds = v.map { it.firstOrNull()?.stops?.firstOrNull()?.id }
        val unique = v.indices.first { i -> firstIds[i] != null && firstIds.count { it == firstIds[i] } == 1 }
        assertEquals(v[unique], RouteShape.legs(page, firstIds[unique], if (unique == 0) 1 else 0))
        // Одна посадка у нескольких вариантов — открытый вариант впереди
        val shared = v.indices.firstOrNull { i -> firstIds[i] != null && firstIds.count { it == firstIds[i] } > 1 }
        if (shared != null) {
            val other = v.indices.last { firstIds[it] == firstIds[shared] }
            assertEquals(v[other], RouteShape.legs(page, firstIds[shared], other))
        }
        assertEquals(v[0], RouteShape.legs(page, "нет-такой", 0))
    }
}
