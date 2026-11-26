package by.semya.domashka.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.core.app.ApplicationProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Графика — настоящая (NATIVE): уменьшение и поворот проверяются по пикселям. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [33])
class PhotoFilesTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun jpeg(name: String, w: Int, h: Int, orientation: Int?): File {
        val dir = File(context.cacheDir, PhotoFiles.DIR).apply { mkdirs() }
        val file = File(dir, name)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // левая половина красная, правая синяя — по ним видно поворот
        for (x in 0 until w) for (y in 0 until h) bmp.setPixel(x, y, if (x < w / 2) Color.RED else Color.BLUE)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        if (orientation != null) {
            ExifInterface(file.absolutePath).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
        }
        return file
    }

    @Test
    fun bigPhotoScaledTo1600() {
        val image = PhotoFiles(context).readForModel(Uri.fromFile(jpeg("big.jpg", 4000, 3000, null)))
        assertEquals("image/jpeg", image.mimeType)
        val out = BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size)
        assertEquals(1600, out.width)
        assertEquals(1200, out.height)
    }

    @Test
    fun notebookPhotoScaledTo2000() {
        val image = PhotoFiles(context).readForModel(
            Uri.fromFile(jpeg("tetrad.jpg", 4000, 3000, null)),
            PhotoFiles.NOTEBOOK_MAX_SIDE,
        )
        val out = BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size)
        assertEquals(2000, out.width)
        assertEquals(1500, out.height)
    }

    @Test
    fun smallPhotoNotEnlarged() {
        val image = PhotoFiles(context).readForModel(Uri.fromFile(jpeg("small.jpg", 800, 600, null)))
        val out = BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size)
        assertEquals(800, out.width)
        assertEquals(600, out.height)
    }

    @Test
    fun exifRotation() {
        val image = PhotoFiles(context).readForModel(
            Uri.fromFile(jpeg("rot.jpg", 3000, 1500, ExifInterface.ORIENTATION_ROTATE_90)),
        )
        val out = BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size)
        assertEquals(800, out.width)
        assertEquals(1600, out.height)
        // поворот на 90° по часовой: левая (красная) половина стала верхней
        val top = out.getPixel(out.width / 2, out.height / 4)
        val bottom = out.getPixel(out.width / 2, out.height * 3 / 4)
        assertTrue(Color.red(top) > 150 && Color.blue(top) < 100)
        assertTrue(Color.blue(bottom) > 150 && Color.red(bottom) < 100)
    }

    @Test
    fun oldPhotosCleaned() {
        val old = jpeg("old.jpg", 100, 100, null).apply { setLastModified(System.currentTimeMillis() - 3 * 3_600_000L) }
        val fresh = jpeg("fresh.jpg", 100, 100, null)
        PhotoFiles(context).readForModel(Uri.fromFile(fresh))
        assertFalse(old.exists())
        assertTrue(fresh.exists())
    }

    @Test
    fun notAPhotoGivesIoError() {
        val bad = File(context.cacheDir, "bad.jpg").apply { writeText("не картинка") }
        val e = runCatching { PhotoFiles(context).readForModel(Uri.fromFile(bad)) }.exceptionOrNull()
        assertTrue(e is java.io.IOException)
    }
}
