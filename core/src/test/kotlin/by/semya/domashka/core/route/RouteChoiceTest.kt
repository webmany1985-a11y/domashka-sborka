package by.semya.domashka.core.route

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Варианты маршрута «Студенческая деревня → Приморская» (yandex.by/maps, 29.10.2026). */
class RouteChoiceTest {
    private val body = """[
        ["1 ч 13 мин","На автобусе 323","323","На автобусе 413","413"],
        ["1 ч 13 мин","На автобусе 323","323","323Э","На автобусе 413","413"],
        ["3 ч 33 мин","На метро Московская линия","1","На метро Зеленолужская линия","3","На автобусе 311","311"],
        ["3 ч 33 мин","На автобусе 30С","30С","104","30аС","На автобусе 311","311"],
        ["3 ч 34 мин","На автобусе 323","323","На автобусе 311","311"]]"""

    @Test fun picksVariantWithWantedBus() {
        val v = RouteChoice.parseVariants(body)
        assertEquals(5, v.size)
        assertEquals(0, RouteChoice.best(v, RouteChoice.parseWanted("323")))
        assertEquals(1, RouteChoice.best(v, RouteChoice.parseWanted("323э")))
        // латинская «C» и строчная — тот же 30С
        assertEquals(3, RouteChoice.best(v, RouteChoice.parseWanted("30c")))
        // первый названный важнее: 311 есть в трёх вариантах, с 323 — в последнем
        assertEquals(4, RouteChoice.best(v, RouteChoice.parseWanted("311, 323")))
        assertEquals(2, RouteChoice.best(v, RouteChoice.parseWanted("311")))
        assertNull(RouteChoice.best(v, RouteChoice.parseWanted("999")))
        // «3» в третьем варианте — линия метро, не автобус 3
        assertNull(RouteChoice.best(v, RouteChoice.parseWanted("3")))
        assertNull(RouteChoice.best(v, RouteChoice.parseWanted("  ")))
        assertEquals(listOf("323", "413"), RouteChoice.parseWanted("323; 413 323"))
    }

    @Test fun variantUrl() {
        assertEquals("u&rtt=mt", RouteChoice.withVariant("u&rtt=mt", 0))
        assertEquals("u&rtt=mt&rtn=3", RouteChoice.withVariant("u&rtt=mt", 3))
        assertEquals(emptyList<List<String>>(), RouteChoice.parseVariants("не json"))
    }
}
