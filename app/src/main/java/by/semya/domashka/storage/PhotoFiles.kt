package by.semya.domashka.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.core.content.FileProvider
import by.semya.domashka.core.ai.PageImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

/**
 * Фото страницы. Камера пишет в cache/foto/ по ссылке FileProvider
 * (ActivityResultContracts.TakePicture) — разрешение CAMERA не нужно.
 */
class PhotoFiles(context: Context) {
    private val app = context.applicationContext

    /** Новая ссылка для TakePicture. Предыдущие фото удаляются. */
    fun newPhotoUri(): Uri {
        val dir = File(app.cacheDir, DIR).apply {
            deleteRecursively()
            mkdirs()
        }
        val file = File(dir, "stranica-${System.currentTimeMillis()}.jpg")
        return FileProvider.getUriForFile(app, "${app.packageName}.files", file)
    }

    /**
     * Фото (с камеры или из галереи, PickVisualMedia) → JPEG для модели:
     * уменьшить до [maxSide] px по длинной стороне (по умолчанию [MAX_SIDE];
     * для тетради — [NOTEBOOK_MAX_SIDE]: рукопись мелкая, при 1600 px тонкие
     * штрихи букв и запятые сливаются; JPEG при этом ~0,5 МБ), учесть поворот EXIF,
     * сжать JPEG с качеством [QUALITY]. Старые фото в cache/foto чистятся.
     * Вызывать не на главном потоке.
     * @throws IOException фото не открылось или не разобралось (сообщение — для показа).
     */
    fun readForModel(uri: Uri, maxSide: Int = MAX_SIDE): PageImage {
        val bytes = try {
            app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            throw IOException("Не удалось открыть фото", e)
        } ?: throw IOException("Не удалось открыть фото")

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Это не похоже на фото")

        val options = BitmapFactory.Options().apply {
            inSampleSize = PhotoSizing.sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw IOException("Не удалось разобрать фото")

        val orientation = runCatching {
            ExifInterface(ByteArrayInputStream(bytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        val matrix = PhotoSizing.orientationMatrix(orientation)
        val scale = PhotoSizing.scale(decoded.width, decoded.height, maxSide)
        if (scale < 1f) matrix.postScale(scale, scale)

        val result = if (matrix.isIdentity) {
            decoded
        } else {
            Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        }
        val out = ByteArrayOutputStream()
        try {
            result.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        } finally {
            if (result !== decoded) decoded.recycle()
            result.recycle()
        }
        cleanOld()
        return PageImage(out.toByteArray(), "image/jpeg")
    }

    /** Фото старше часа в cache/foto не нужны: страница уже распознана. */
    private fun cleanOld() {
        val cutoff = System.currentTimeMillis() - MAX_AGE_MS
        File(app.cacheDir, DIR).listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
    }

    companion object {
        const val DIR = "foto"
        const val MAX_SIDE = 1600

        /** Фото тетради: рукописный текст требует больше пикселей, чем печатная страница. */
        const val NOTEBOOK_MAX_SIDE = 2000
        const val QUALITY = 85
        private const val MAX_AGE_MS = 60 * 60 * 1000L
    }
}

/** Арифметика уменьшения и поворота фото — отдельно, чтобы проверять без графики. */
internal object PhotoSizing {
    /** Степень двойки для inSampleSize: сторона после декодирования не меньше [maxSide]. */
    fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
        val longSide = maxOf(width, height)
        var sample = 1
        while (longSide / (sample * 2) >= maxSide) sample *= 2
        return sample
    }

    /** Коэффициент до [maxSide]; не больше 1 (маленькие фото не растягиваем). */
    fun scale(width: Int, height: Int, maxSide: Int): Float {
        val longSide = maxOf(width, height)
        return if (longSide <= maxSide) 1f else maxSide.toFloat() / longSide
    }

    fun orientationMatrix(orientation: Int): Matrix {
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                m.postRotate(90f)
                m.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                m.postRotate(270f)
                m.postScale(-1f, 1f)
            }
        }
        return m
    }
}
