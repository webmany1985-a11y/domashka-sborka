package by.semya.domashka.core.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageZoomTest {
    // Рамка телефона 1080×1700, страница учебника 1600×2263 (A4): вписана по ширине, сверху и снизу поля
    private val frame = PageZoom.Frame(1080f, 1700f, 1600f, 2263f)
    private val shown = 2263f * (1080f / 1600f) // высота страницы на экране при масштабе 1 ≈ 1527

    @Test fun liftingLastFingerDoesNotLosePage() {
        // Было: точка «не задана» (NaN) при отрыве пальца → сдвиг NaN → страница исчезала
        val z = PageZoom().transform(frame, 300f, 400f, 3f, 0f, 0f)
        assertTrue(z.zoomed)
        val after = z.transform(frame, Float.NaN, Float.NaN, 1f, 0f, 0f)
        assertEquals(z, after)
        assertEquals(z, z.transform(frame, 10f, 10f, Float.NaN, 0f, 0f))
        assertEquals(z, z.transform(frame, 10f, 10f, 1f, Float.POSITIVE_INFINITY, 0f))
        assertEquals(z, z.transform(frame, 10f, 10f, 0f, 0f, 0f))
        assertEquals(z, z.transform(PageZoom.Frame(0f, 0f, 1600f, 2263f), 10f, 10f, 2f, 0f, 0f))
    }

    @Test fun panIsLimitedByPageEdges() {
        var z = PageZoom().transform(frame, 540f, 850f, 2f, 0f, 0f)
        assertEquals(2f, z.scale, 1e-4f)
        // палец тащит страницу далеко вправо и вниз — край страницы останавливается у края рамки
        z = z.transform(frame, 540f, 850f, 1f, 5000f, 5000f)
        assertEquals((1080f * 2f - 1080f) / 2f, z.offsetX, 0.5f)
        assertEquals((shown * 2f - 1700f) / 2f, z.offsetY, 0.5f)
        z = z.transform(frame, 540f, 850f, 1f, -9000f, -9000f)
        assertEquals(-(1080f * 2f - 1080f) / 2f, z.offsetX, 0.5f)
        assertEquals(-(shown * 2f - 1700f) / 2f, z.offsetY, 0.5f)
    }

    @Test fun focusStaysUnderFingers() {
        // точка (200, 300) до и после увеличения в 2 раза — та же точка страницы
        val z = PageZoom().transform(frame, 200f, 300f, 2f, 0f, 0f)
        val cx = 540f
        val cy = 850f
        val pageXBefore = 200f - cx
        val pageYBefore = 300f - cy
        assertEquals(200f, cx + pageXBefore * 2f + z.offsetX, 0.5f)
        assertEquals(300f, cy + pageYBefore * 2f + z.offsetY, 0.5f)
    }

    @Test fun scaleLimitsAndDoubleTap() {
        val big = PageZoom().transform(frame, 540f, 850f, 50f, 0f, 0f)
        assertEquals(PageZoom.MAX_SCALE, big.scale, 1e-4f)
        // уменьшить ниже 1 нельзя: возвращается исходный вид без сдвига
        assertEquals(PageZoom(), big.transform(frame, 0f, 0f, 0.01f, 0f, 0f))
        val tapped = PageZoom().doubleTap(frame, 100f, 100f)
        assertEquals(PageZoom.DOUBLE_TAP_SCALE, tapped.scale, 1e-4f)
        assertEquals(PageZoom(), tapped.doubleTap(frame, 500f, 500f))
        assertFalse(PageZoom().zoomed)
    }

    @Test fun frameShrinksOffsetIsClampedAgain() {
        val z = PageZoom().transform(frame, 540f, 850f, 2f, 0f, -5000f)
        val smaller = PageZoom.Frame(1080f, 1100f, 1600f, 2263f)
        val f = z.fit(smaller)
        assertTrue(kotlin.math.abs(f.offsetY) <= smaller.maxY(2f) + 0.01f)
        assertEquals(z.scale, f.scale, 1e-6f)
    }
}
