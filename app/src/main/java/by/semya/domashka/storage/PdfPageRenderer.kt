package by.semya.domashka.storage

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import by.semya.domashka.core.book.BookFormatException
import by.semya.domashka.ui.viewmodel.PdfPages
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Низкий уровень: рисование страниц одного PDF. Вызывается только из одного потока. */
interface PageBackend {
    val pageCount: Int

    /** Нарисовать страницу шириной [widthPx] на белом фоне. */
    fun draw(page: Int, widthPx: Int): Bitmap

    fun close()
}

/**
 * Страницы PDF для показа: один [PdfRenderer] на просмотр, все вызовы — по очереди на одном потоке
 * (PdfRenderer не потокобезопасен и держит одну открытую страницу), нарисованное хранится в кэше
 * ограниченного размера в байтах: рядом с видимой страницей остаются соседние, дальние уходят.
 */
class PdfPageRenderer internal constructor(
    private val backend: PageBackend,
    private val executor: ExecutorService,
    maxCacheBytes: Int,
) : PdfPages {
    override val pageCount: Int = backend.pageCount

    private val dispatcher = executor.asCoroutineDispatcher()
    private val mutex = Mutex()
    private val cache = object : LruCache<Pair<Int, Int>, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: Pair<Int, Int>, value: Bitmap): Int = value.allocationByteCount.coerceAtLeast(1)
    }

    @Volatile
    private var closed = false

    /** Сколько байт сейчас в кэше (для проверок). */
    internal val cachedBytes: Int get() = cache.size()

    override suspend fun render(page: Int, widthPx: Int): Bitmap {
        if (page < 0 || page >= pageCount) throw BookFormatException("В PDF нет страницы ${page + 1}")
        val key = page to widthPx
        return mutex.withLock {
            if (closed) throw IOException("Просмотр закрыт")
            cache.get(key)?.let { return@withLock it }
            // рисуем и кладём в кэш на рабочем потоке: отмена после рисования страницу не теряет
            withContext(dispatcher) {
                try {
                    backend.draw(page, widthPx).also { if (!closed) cache.put(key, it) }
                } catch (e: OutOfMemoryError) {
                    cache.evictAll()
                    throw BookFormatException("Страница PDF слишком велика для этого телефона", e)
                }
            }
        }
    }

    override fun trim() {
        cache.evictAll()
    }

    override fun close() {
        if (closed) return
        closed = true
        cache.evictAll()
        // закрытие — тоже на рабочем потоке, после уже начатого рисования
        executor.execute { runCatching { backend.close() } }
        executor.shutdown()
    }

    companion object {
        private const val CACHE_BYTES = 48 * 1024 * 1024

        /**
         * Открыть [file]. Кэш — 48 МБ: три страницы шириной 1600 px (видимая и по одной с каждой стороны).
         * Пиксели Bitmap с Android 8 лежат в собственной памяти, а не в куче Java, поэтому предел
         * задан в байтах и от размера кучи не зависит.
         */
        suspend fun open(file: File): PdfPageRenderer {
            val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "pdf-pages").apply { isDaemon = true } }
            var created: PageBackend? = null
            try {
                withContext(executor.asCoroutineDispatcher()) { created = RendererBackend(file) }
                return PdfPageRenderer(created!!, executor, CACHE_BYTES)
            } catch (e: Throwable) {
                // отмена или сбой после открытия файла: закрываем на рабочем потоке, потом останавливаем его
                created?.let { b -> runCatching { executor.execute { runCatching { b.close() } } } }
                executor.shutdown()
                throw e
            }
        }
    }
}

/** Настоящий [PdfRenderer]; проверяется только на телефоне. */
private class RendererBackend(file: File) : PageBackend {
    private val fd: ParcelFileDescriptor
    private val renderer: PdfRenderer

    init {
        var opened: ParcelFileDescriptor? = null
        try {
            opened = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            fd = opened
            renderer = PdfRenderer(opened)
        } catch (e: SecurityException) {
            opened?.close()
            throw BookFormatException("PDF защищён паролем: страницы не показать", e)
        } catch (e: IOException) {
            opened?.close()
            throw BookFormatException("Не удалось открыть PDF", e)
        } catch (e: RuntimeException) {
            opened?.close()
            throw BookFormatException("Не удалось открыть PDF", e)
        }
    }

    override val pageCount: Int get() = renderer.pageCount

    override fun draw(page: Int, widthPx: Int): Bitmap {
        try {
            renderer.openPage(page).use { p ->
                var width = widthPx.coerceAtLeast(1)
                var height = (width.toLong() * p.height / p.width.coerceAtLeast(1)).toInt().coerceAtLeast(1)
                if (height > MAX_HEIGHT) {
                    // слишком вытянутая страница: уменьшаем и ширину, чтобы не сплющить
                    width = (width.toLong() * MAX_HEIGHT / height).toInt().coerceAtLeast(1)
                    height = MAX_HEIGHT
                }
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE) // без подложки прозрачные места станут чёрными
                p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return bitmap
            }
        } catch (e: BookFormatException) {
            throw e
        } catch (e: RuntimeException) {
            throw BookFormatException("Не удалось показать страницу PDF", e)
        }
    }

    override fun close() {
        runCatching { renderer.close() }
        runCatching { fd.close() }
    }

    private companion object {
        const val MAX_HEIGHT = 4000
    }
}
