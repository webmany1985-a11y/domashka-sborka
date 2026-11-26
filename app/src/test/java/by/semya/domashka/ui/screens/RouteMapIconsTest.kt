package by.semya.domashka.ui.screens

import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Значки своей карты (сборка 87): рисуются, подпись добавляет высоту; картинки — в build/ для осмотра. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RouteMapIconsTest {
    @Test fun busIconsAndLabels() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val out = java.io.File("build/route-icons").apply { mkdirs() }
        listOf(Triple(0xFF2D6CDF.toInt(), 225.0, "4 мин"), Triple(0xFFE03C31.toInt(), 45.0, null), Triple(0xFF7A808A.toInt(), 90.0, "у остановки"))
            .forEachIndexed { i, (c, b, l) ->
                val (d, v) = busIcon(ctx, c, b, l, 56, "311")
                assertTrue(d.bitmap.width > 0 && v in 0f..1f)
                if (l != null) assertTrue(v < 0.9f)
                java.io.FileOutputStream(java.io.File(out, "bus$i.png")).use { d.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
        val t = textLabel(ctx, "Поселок Юбилейный")
        assertTrue(t.bitmap.width > t.bitmap.height)
        java.io.FileOutputStream(java.io.File(out, "label.png")).use { t.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Сборка 88: ребёнок на карте родителя — значок и имя под ним
        val k = kidIcon(ctx, "Иван")
        assertTrue(k.bitmap.height > k.bitmap.width / 2 && k.bitmap.width > 0)
        java.io.FileOutputStream(java.io.File(out, "kid.png")).use { k.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Сборка 91: имя и время точки
        val kt = kidIcon(ctx, "Иван · 15:40")
        assertTrue(kt.bitmap.width > k.bitmap.width)
        java.io.FileOutputStream(java.io.File(out, "kid-time.png")).use { kt.bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
