package by.semya.domashka.storage

import android.graphics.Bitmap
import by.semya.domashka.core.book.BookFormatException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** Подделка рисовальщика: помнит порядок вызовов, потоки и одновременность. */
private class FakeBackend(override val pageCount: Int = 20, val side: Int = 100) : PageBackend {
    val drawn = mutableListOf<Pair<Int, Int>>()
    val threads = mutableSetOf<Long>()
    val running = AtomicInteger()
    var maxRunning = 0
    var closed = 0
    var failOn: Throwable? = null

    override fun draw(page: Int, widthPx: Int): Bitmap {
        val now = running.incrementAndGet()
        synchronized(this) { maxRunning = maxOf(maxRunning, now); threads += Thread.currentThread().id }
        try {
            Thread.sleep(5)
            failOn?.let { throw it }
            synchronized(this) { drawn += page to widthPx }
            return Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        } finally {
            running.decrementAndGet()
        }
    }

    override fun close() {
        closed++
    }
}

/**
 * Критерий 4: кэш и освобождение. PdfRenderer под Robolectric не рисует — проверяется слой над ним
 * (порядок вызовов, кэш по байтам, закрытие) на подделке.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PdfPageRendererTest {
    private val backend = FakeBackend()
    private val bytesPerPage = 100 * 100 * 4
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "pdf-pages-test") }

    private fun renderer(pagesInCache: Int = 3) = PdfPageRenderer(backend, executor, bytesPerPage * pagesInCache)

    @After
    fun tearDown() {
        executor.shutdownNow()
    }

    @Test
    fun repeatedPageComesFromCache() = runBlocking {
        val r = renderer()
        val a = r.render(1, 800)
        val b = r.render(1, 800)
        assertTrue(a === b)
        assertEquals(listOf(1 to 800), backend.drawn)
    }

    @Test
    fun otherWidthIsDrawnAgain() = runBlocking {
        val r = renderer()
        r.render(1, 800)
        r.render(1, 1200)
        assertEquals(listOf(1 to 800, 1 to 1200), backend.drawn)
    }

    @Test
    fun cacheKeepsVisibleAndNeighboursAndDropsFarOnes() = runBlocking {
        val r = renderer(pagesInCache = 3)
        for (p in 0..4) r.render(p, 800)
        assertTrue(r.cachedBytes <= bytesPerPage * 3)
        backend.drawn.clear()
        // видимая 4 и соседи 3, 2 — в кэше
        r.render(4, 800); r.render(3, 800); r.render(2, 800)
        assertTrue(backend.drawn.isEmpty())
        // дальняя 0 ушла из кэша — рисуется заново
        r.render(0, 800)
        assertEquals(listOf(0 to 800), backend.drawn)
    }

    @Test
    fun allCallsGoOneByOneOnOneThread() = runBlocking {
        val r = renderer(pagesInCache = 10)
        (0 until 8).map { p -> async(Dispatchers.Default) { r.render(p, 800) } }.awaitAll()
        assertEquals(1, backend.maxRunning)
        assertEquals(1, backend.threads.size)
        assertEquals(8, backend.drawn.size)
    }

    @Test
    fun samePageRequestedTwiceAtOnceIsDrawnOnce() = runBlocking {
        val r = renderer()
        listOf(async(Dispatchers.Default) { r.render(2, 800) }, async(Dispatchers.Default) { r.render(2, 800) }).awaitAll()
        assertEquals(1, backend.drawn.size)
    }

    @Test
    fun pageOutsideFileIsRefusedWithoutDrawing() = runBlocking {
        val r = renderer()
        try {
            r.render(20, 800)
            fail()
        } catch (e: BookFormatException) {
            assertTrue(e.message!!.contains("21"))
        }
        try {
            r.render(-1, 800)
            fail()
        } catch (e: BookFormatException) {
            // ожидаемо
        }
        assertTrue(backend.drawn.isEmpty())
    }

    @Test
    fun failureIsNotCachedAndNextAttemptDraws() = runBlocking {
        val r = renderer()
        backend.failOn = BookFormatException("Не удалось показать страницу PDF")
        try {
            r.render(1, 800)
            fail()
        } catch (e: BookFormatException) {
            // ожидаемо
        }
        backend.failOn = null
        r.render(1, 800)
        assertEquals(listOf(1 to 800), backend.drawn)
    }

    @Test
    fun outOfMemoryBecomesReadableErrorAndClearsCache() = runBlocking {
        val r = renderer()
        r.render(0, 800)
        backend.failOn = OutOfMemoryError()
        try {
            r.render(1, 800)
            fail()
        } catch (e: BookFormatException) {
            assertTrue(e.message!!.contains("слишком велика"))
        }
        assertEquals(0, r.cachedBytes)
    }

    @Test
    fun closeReleasesFileOnceAndMemory() = runBlocking {
        val r = renderer()
        r.render(0, 800)
        r.close()
        r.close()
        executor.awaitTermination(2, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(1, backend.closed)
        assertEquals(0, r.cachedBytes)
        try {
            r.render(0, 800)
            fail()
        } catch (e: IOException) {
            assertFalse(e.message.isNullOrBlank())
        }
    }

    @Test
    fun trimDropsCacheButFileStaysOpen() = runBlocking {
        val r = renderer()
        r.render(0, 800)
        r.trim()
        assertEquals(0, r.cachedBytes)
        r.render(0, 800) // рисуется заново, рендерер жив
        assertEquals(2, backend.drawn.size)
        assertEquals(0, backend.closed)
    }

    @Test
    fun pageCountComesFromFile() {
        assertEquals(20, renderer().pageCount)
    }
}
