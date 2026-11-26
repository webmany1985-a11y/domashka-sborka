package by.semya.domashka.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookSourceException
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.ui.viewmodel.TextbookDownloadState
import by.semya.domashka.ui.viewmodel.TextbookSource
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class FakeSystem : SystemDownloads {
    class Enqueued(val url: String, val dir: String, val fileName: String, val title: String)

    // Опросчик загрузчика читает и пишет из Dispatchers.IO, тест — из своего потока
    val enqueued: MutableList<Enqueued> = java.util.concurrent.CopyOnWriteArrayList()
    val rows = java.util.concurrent.ConcurrentHashMap<Long, SystemDownloadRow>()
    val removed: MutableList<Long> = java.util.concurrent.CopyOnWriteArrayList()
    @Volatile var next = 100L
    var failEnqueue: IOException? = null
    @Volatile var queries = 0
    var target: File? = null

    override fun enqueue(url: String, dir: String, fileName: String, title: String): Long {
        failEnqueue?.let { throw it }
        enqueued += Enqueued(url, dir, fileName, title)
        val id = next++
        rows[id] = SystemDownloadRow(SystemStatus.PENDING, 0, 0, null, null)
        return id
    }

    override fun query(ids: Collection<Long>): Map<Long, SystemDownloadRow> {
        queries++
        return ids.mapNotNull { id -> rows[id]?.let { id to it } }.toMap()
    }
    override fun remove(id: Long) {
        removed += id
        rows.remove(id)
    }

    override fun targetFile(dir: String, fileName: String): File? = target
}

private class FakePortal(private val response: String) : PortalTransport {
    val asked = ArrayList<String>()
    var gate: java.util.concurrent.CountDownLatch? = null
    val entered = java.util.concurrent.CountDownLatch(1)
    var failures = ArrayList<IOException>()
    override fun openSession() {}
    override fun postForm(fields: List<Pair<String, String>>) = ""
    override fun download(id: String, target: File, maxBytes: Long, onProgress: (Long, Long?) -> Unit): PortalDownload =
        throw IOException("не должен вызываться")

    override fun bookUrl(id: String): String {
        asked += id
        gate?.let { entered.countDown(); it.await() }
        if (failures.isNotEmpty()) throw failures.removeAt(0)
        return response
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TextbookDownloaderTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val system = FakeSystem()
    private val journal = java.util.concurrent.CopyOnWriteArrayList<JournalEntry>()
    private lateinit var library: FileBookLibrary
    private lateinit var portal: FakePortal
    private var pdfSupport: PdfSupport = object : PdfSupport {
        override fun extractText(file: File) = PdfText("Биология", null, listOf("Страница с текстом, достаточно длинным для книги."))
        override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(1), "image/jpeg")
    }

    private val entry970 = TextbookEntry("970", "Биология. 7 класс", "Лисов, В. Н.", 2022, 7, "Русский", Language.RU)

    private fun resource(name: String) = TextbookDownloaderTest::class.java.getResourceAsStream("/portal/$name")!!.use { String(it.readBytes()) }

    @Before fun setUp() {
        context.getSharedPreferences("textbook_downloads", Context.MODE_PRIVATE).edit().clear().commit()
        portal = FakePortal(resource("getbookurl-970.txt"))
        newLibrary()
    }

    @After fun tearDown() = scope.cancel()

    private fun newLibrary() {
        library = FileBookLibrary(context, pdfSupport, File(tmp.root, "books"))
    }

    private fun downloader(fallback: TextbookSource? = null, sys: SystemDownloads = system) = TextbookDownloader(
        library = library,
        system = sys,
        prefs = TextbookDownloader.prefs(context),
        transport = portal,
        fallback = fallback,
        journal = JournalSink { journal += it },
        scope = scope,
        pause = { delay(1) }, // опрос и повторы — с уступкой потока, без горячего цикла
        pollMs = 10,
    )

    private fun pdfFile(name: String = "970.pdf", body: ByteArray = "%PDF-1.4".toByteArray() + ByteArray(64)) =
        File(tmp.newFolder(), name).apply { writeBytes(body) }

    private fun await(d: TextbookDownloader, id: String = "970", pred: (TextbookDownloadState?) -> Boolean): TextbookDownloadState? =
        runBlocking { withTimeout(10_000) { d.states.first { pred(it[id]) }[id] } }

    private fun setRow(id: Long, status: SystemStatus, reason: Int = 0, bytes: Long = 0, total: Long? = null, path: String? = null) {
        system.rows[id] = SystemDownloadRow(status, reason, bytes, total, path)
    }

    @Test
    fun startAsksPortalForDirectLinkAndQueuesSystemDownload() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        assertEquals(listOf("970"), portal.asked)
        val q = system.enqueued.single()
        assertEquals("https://e-padruchnik.adu.by/books/biologija/Biologiya_7kl_Lisov_rus_2022.pdf", q.url)
        assertEquals("uchebniki", q.dir)
        assertEquals("970.pdf", q.fileName)
        assertEquals("Биология. 7 класс", q.title)
        assertEquals(TextbookDownloadState.Queued, d.states.value["970"])
        assertTrue(journal.any { it.kind == JournalKind.LESSON_EVENT && it.operation.contains("поставлено") })
    }

    @Test
    fun hugeFileIsNotRefusedAndProgressIsMappedToRunning() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        val big = 58L * 1024 * 1024
        setRow(100, SystemStatus.RUNNING, bytes = 10L * 1024 * 1024, total = big)
        runBlocking { d.refresh() }
        assertEquals(TextbookDownloadState.Running(10L * 1024 * 1024, big), await(d) { it is TextbookDownloadState.Running })
        assertTrue(system.removed.isEmpty())
    }

    @Test
    fun pausedByNetworkIsShownInRussianAndKeepsBytes() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        setRow(100, SystemStatus.PAUSED, reason = 2, bytes = 5000, total = 9000)
        runBlocking { d.refresh() }
        val st = await(d) { it is TextbookDownloadState.Paused } as TextbookDownloadState.Paused
        assertEquals(5000L, st.bytes)
        assertEquals(9000L, st.total)
        assertEquals("Нет связи — продолжит сам с того же места", st.reason)
        assertTrue(journal.any { it.operation.contains("пауза") })
        // связь вернулась — загрузка идёт дальше с тех же байт, запись не пересоздавалась
        setRow(100, SystemStatus.RUNNING, bytes = 6000, total = 9000)
        assertEquals(TextbookDownloadState.Running(6000, 9000), await(d) { it is TextbookDownloadState.Running })
        assertEquals(1, system.enqueued.size)
    }

    @Test
    fun failedStatusGivesClearTextAndRetryIsPossible() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        setRow(100, SystemStatus.FAILED, reason = 1006)
        runBlocking { d.refresh() }
        val st = await(d) { it is TextbookDownloadState.Failed } as TextbookDownloadState.Failed
        assertTrue(st.message, st.message.contains("не хватает места"))
        assertTrue(100L in system.removed)
        assertTrue(journal.any { it.kind == JournalKind.ERROR })
        runBlocking { d.start(entry970) } // повтор после сбоя — новая загрузка
        assertEquals(2, system.enqueued.size)
    }

    @Test
    fun finishedFileIsImportedIntoMyBooksThenRemovedFromSystem() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        val file = pdfFile()
        setRow(100, SystemStatus.SUCCESSFUL, bytes = 72, total = 72, path = file.path)
        runBlocking { d.refresh() }
        val done = await(d) { it is TextbookDownloadState.Done } as TextbookDownloadState.Done
        val book = runBlocking { library.findBySource("970") }
        assertNotNull(book)
        assertEquals(book!!.id, done.bookId)
        assertEquals("Биология. 7 класс", book.title)
        assertEquals("Лисов, В. Н.", book.author)
        assertFalse(file.exists())
        assertTrue(100L in system.removed)
        assertFalse(TextbookDownloader.hasPending(context))
        assertTrue(journal.any { it.operation.contains("готово") })
    }

    @Test
    fun downloadFinishedWhileAppWasClosedIsPickedUpAfterRestart() {
        val first = downloader()
        runBlocking { first.start(entry970) }
        // «Процесс убит»: слежение остановлено и дождались его конца — старый опросчик
        // не увидит SUCCESSFUL раньше нового экземпляра (настоящий процесс умирает целиком)
        runBlocking { scope.coroutineContext[Job]!!.children.toList().forEach { it.cancelAndJoin() } }
        assertTrue(TextbookDownloader.hasPending(context))
        val file = pdfFile()
        setRow(100, SystemStatus.SUCCESSFUL, path = file.path)

        newLibrary()
        val second = downloader() // новый экземпляр с теми же настройками, как после запуска приложения
        assertNull(second.states.value["970"])
        runBlocking { second.refresh() }
        assertTrue(await(second) { it is TextbookDownloadState.Done } is TextbookDownloadState.Done)
        assertNotNull(runBlocking { library.findBySource("970") })
        assertEquals(1, system.enqueued.size) // заново не ставилась
    }

    @Test
    fun hugePdfThatTextParsingCannotHoldBecomesImageBookThroughDownload() {
        pdfSupport = object : PdfSupport {
            override fun extractText(file: File): PdfText = throw OutOfMemoryError("pdfbox")
            override fun pageCount(file: File) = 41
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(1), "image/jpeg")
        }
        newLibrary()
        val d = downloader()
        runBlocking { d.start(entry970) }
        setRow(100, SystemStatus.SUCCESSFUL, path = pdfFile().path)
        runBlocking { d.refresh() }
        await(d) { it is TextbookDownloadState.Done }
        val info: BookInfo = runBlocking { library.findBySource("970")!! }
        assertTrue(info.textless)
        assertEquals(5, info.chapterCount)
    }

    @Test
    fun notAPdfIsFailureAndFileIsCleanedUp() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        val html = pdfFile("970.pdf", "<html>ошибка портала</html>".toByteArray())
        setRow(100, SystemStatus.SUCCESSFUL, path = html.path)
        runBlocking { d.refresh() }
        val st = await(d) { it is TextbookDownloadState.Failed } as TextbookDownloadState.Failed
        assertTrue(st.message, st.message.contains("другую страницу"))
        assertFalse(html.exists())
        assertNull(runBlocking { library.findBySource("970") })
        assertFalse(TextbookDownloader.hasPending(context))
    }

    @Test
    fun cancelRemovesUnfinishedDownloadBindingAndState() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        setRow(100, SystemStatus.RUNNING, bytes = 1000, total = 5000)
        runBlocking { d.cancel("970") }
        assertTrue(100L in system.removed)
        assertNull(d.states.value["970"])
        assertFalse(TextbookDownloader.hasPending(context))
        runBlocking { d.refresh() }
        assertNull(d.states.value["970"])
    }

    @Test
    fun alreadyDownloadedBookIsDoneAtOnceWithoutNewDownload() {
        val existing = runBlocking { library.importFile(pdfFile(), "970.pdf", ImportMeta(sourceId = "970")) }
        val d = downloader()
        runBlocking { d.start(entry970) }
        assertEquals(TextbookDownloadState.Done(existing.id), d.states.value["970"])
        assertTrue(system.enqueued.isEmpty())
        assertTrue(portal.asked.isEmpty())
        assertEquals(1, runBlocking { library.list() }.size)
    }

    @Test
    fun runningDownloadIsNotDuplicated() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        runBlocking { downloader().start(entry970) } // и из другого экземпляра, как после перезапуска
        runBlocking { d.start(entry970) }
        assertEquals(1, system.enqueued.size)
        assertEquals(1, portal.asked.size)
    }

    @Test
    fun downloadDeletedInSystemSettingsIsForgotten() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        system.rows.clear()
        runBlocking { d.refresh() }
        assertNull(d.states.value["970"])
        assertFalse(TextbookDownloader.hasPending(context))
        runBlocking { d.start(entry970) } // можно скачать заново
        assertEquals(2, system.enqueued.size)
    }

    @Test
    fun portalLinkToForeignHostIsRefusedAndNothingIsQueued() {
        portal = FakePortal("viewer.html?file=https://evil.example/books/a.pdf")
        var fallbackCalled = false
        val fb = object : TextbookSource by NoSource {
            override suspend fun download(entry: TextbookEntry, onProgress: (Long, Long?) -> Unit): BookInfo {
                fallbackCalled = true
                throw IOException("x")
            }
        }
        val d = downloader(fallback = fb)
        runBlocking { d.start(entry970) }
        assertTrue(d.states.value["970"] is TextbookDownloadState.Failed)
        assertTrue(system.enqueued.isEmpty())
        assertFalse(fallbackCalled) // чужой хост — не повод идти запасным путём
    }

    @Test
    fun missingLinkUsesOldDownloadAsFallbackWithProgress() {
        portal = FakePortal("<html>нет файла</html>")
        val file = pdfFile()
        val fb = object : TextbookSource by NoSource {
            override suspend fun download(entry: TextbookEntry, onProgress: (Long, Long?) -> Unit): BookInfo {
                onProgress(10, 100)
                return library.importFile(file, "970.pdf", ImportMeta(sourceId = entry.id))
            }
        }
        val d = downloader(fallback = fb)
        runBlocking { d.start(entry970) }
        val done = await(d) { it is TextbookDownloadState.Done }
        assertTrue(done is TextbookDownloadState.Done)
        assertTrue(system.enqueued.isEmpty())
    }

    @Test
    fun noConnectionToPortalRetriesThenGivesClearMessage() {
        portal.failures = ArrayList(List(10) { UnknownHostException("e-padruchnik.adu.by") })
        val d = downloader()
        runBlocking { d.start(entry970) }
        val st = d.states.value["970"] as TextbookDownloadState.Failed
        assertTrue(st.message, st.message.contains("Нет связи с порталом"))
        assertEquals(TextbookPortal.RETRIES + 1, portal.asked.size)
        assertTrue(system.enqueued.isEmpty())
    }

    @Test
    fun portalThatRecoversOnRetryStillQueuesDownload() {
        portal.failures = arrayListOf(IOException("reset"), IOException("reset"))
        val d = downloader()
        runBlocking { d.start(entry970) }
        assertEquals(1, system.enqueued.size)
        assertEquals(3, portal.asked.size)
    }

    @Test
    fun unavailableExternalStorageIsClearFailure() {
        system.failEnqueue = IOException("Память телефона недоступна для загрузки")
        val d = downloader()
        runBlocking { d.start(entry970) }
        assertTrue(d.states.value["970"] is TextbookDownloadState.Failed)
        assertFalse(TextbookDownloader.hasPending(context))
    }

    @Test
    fun titlesAreKeptAcrossRestartAndClearedOnCancel() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        assertEquals(mapOf("970" to "Биология. 7 класс"), d.titles.value)
        val restarted = downloader()
        runBlocking { withTimeout(5000) { restarted.titles.first { it.isNotEmpty() } } }
        assertEquals(mapOf("970" to "Биология. 7 класс"), restarted.titles.value) // после перезапуска
        runBlocking { d.cancel("970") }
        assertTrue(d.titles.value.isEmpty())
        val after = downloader()
        runBlocking { after.refresh() }
        Thread.sleep(100)
        assertTrue(after.titles.value.isEmpty())
    }

    @Test
    fun portal4xxOnLinkUsesFallback() {
        portal.failures = arrayListOf(PortalHttpException(404))
        var called = false
        val fb = object : TextbookSource by NoSource {
            override suspend fun download(entry: TextbookEntry, onProgress: (Long, Long?) -> Unit): BookInfo {
                called = true
                return library.importFile(pdfFile(), "970.pdf", ImportMeta(sourceId = entry.id))
            }
        }
        val d = downloader(fallback = fb)
        runBlocking { d.start(entry970) }
        await(d) { it is TextbookDownloadState.Done }
        assertTrue(called)
        assertEquals(1, portal.asked.size) // 4xx не повторяется
    }

    @Test
    fun cancelWhileLinkIsBeingResolvedQueuesNothing() {
        val gate = java.util.concurrent.CountDownLatch(1)
        portal.gate = gate
        val d = downloader()
        val starter = scope.launch { d.start(entry970) }
        assertTrue(portal.entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        runBlocking { d.cancel("970") }
        gate.countDown()
        runBlocking { withTimeout(5000) { starter.join() } }
        assertTrue(system.enqueued.isEmpty())
        assertNull(d.states.value["970"])
        assertFalse(TextbookDownloader.hasPending(context))
        assertTrue(d.titles.value.isEmpty())
    }

    @Test
    fun cancelDuringImportThenDownloadAgainKeepsNewDownload() {
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        pdfSupport = object : PdfSupport {
            override fun extractText(file: File): PdfText {
                entered.countDown()
                release.await()
                return PdfText("Б", null, listOf("Страница с текстом, достаточно длинным для книги."))
            }
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(1), "image/jpeg")
        }
        newLibrary()
        val d = downloader()
        runBlocking { d.start(entry970) }
        setRow(100, SystemStatus.SUCCESSFUL, path = pdfFile().path)
        runBlocking { d.refresh() }
        assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        runBlocking { d.cancel("970") }
        assertNull(d.states.value["970"])
        release.countDown() // старый разбор доходит до конца и обнаруживает отмену
        val file2 = pdfFile()
        system.target = null
        runBlocking { d.start(entry970) }
        val second = system.enqueued.size
        assertEquals(2, second)
        assertTrue(TextbookDownloader.hasPending(context)) // связка новой загрузки не снята старым заданием
        assertFalse(101L in system.removed)
        assertEquals(TextbookDownloadState.Queued, d.states.value["970"])
        assertNull(runBlocking { library.findBySource("970") }) // отменённый импорт книгу не сохранил
        assertTrue(file2.exists())
    }

    @Test
    fun twoParallelRefreshesOfFinishedDownloadImportOnce() {
        var extracts = 0
        pdfSupport = object : PdfSupport {
            override fun extractText(file: File): PdfText {
                extracts++
                Thread.sleep(100)
                return PdfText("Б", null, listOf("Страница с текстом, достаточно длинным для книги."))
            }
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(1), "image/jpeg")
        }
        newLibrary()
        val d = downloader()
        runBlocking { d.start(entry970) }
        setRow(100, SystemStatus.SUCCESSFUL, path = pdfFile().path)
        runBlocking {
            val a = scope.launch { d.refresh() }
            val b = scope.launch { d.refresh() }
            a.join(); b.join()
        }
        await(d) { it is TextbookDownloadState.Done }
        assertEquals(1, extracts)
        assertEquals(1, runBlocking { library.list() }.size)
    }

    @Test
    fun pollingStopsWhenNothingIsDownloading() {
        val d = downloader()
        runBlocking { d.start(entry970) }
        setRow(100, SystemStatus.SUCCESSFUL, path = pdfFile().path)
        runBlocking { d.refresh() }
        await(d) { it is TextbookDownloadState.Done }
        Thread.sleep(150) // опросчик успевает увидеть, что связок нет, и выйти
        val before = system.queries
        Thread.sleep(300)
        assertEquals(before, system.queries)
    }

    @Test
    fun finishedFileIsFoundByExpectedPathWhenLoaderGivesNoUri() {
        val expected = pdfFile()
        system.target = expected
        val d = downloader()
        runBlocking { d.start(entry970) }
        setRow(100, SystemStatus.SUCCESSFUL, path = null)
        runBlocking { d.refresh() }
        await(d) { it is TextbookDownloadState.Done }
        assertNotNull(runBlocking { library.findBySource("970") })
    }

    @Test
    fun reportedPathWithForeignNameIsIgnored() {
        val foreign = pdfFile("other-book.pdf")
        val d = downloader() // targetFile = null и чужое имя: файла «нашего» нет
        runBlocking { d.start(entry970) }
        setRow(100, SystemStatus.SUCCESSFUL, path = foreign.path)
        runBlocking { d.refresh() }
        val st = await(d) { it is TextbookDownloadState.Failed } as TextbookDownloadState.Failed
        assertTrue(st.message, st.message.contains("не найден"))
        assertTrue(foreign.exists()) // чужой файл не трогаем
    }

    @Test
    fun statusTextsCoverPauseReasonsAndErrorCodes() {
        assertTrue(TextbookDownloader.pausedText(1).contains("повторит сам"))
        assertTrue(TextbookDownloader.pausedText(3).contains("Wi-Fi"))
        assertTrue(TextbookDownloader.pausedText(99).contains("с того же места"))
        assertTrue(TextbookDownloader.failedText(404).contains("404"))
        assertTrue(TextbookDownloader.failedText(1008).contains("ещё раз"))
        assertTrue(TextbookDownloader.failedText(1000).isNotBlank())
    }

    private object NoSource : TextbookSource {
        override suspend fun search(q: by.semya.domashka.core.catalog.TextbookQuery) = throw TextbookSourceException("не нужен")
        override suspend fun download(entry: TextbookEntry, onProgress: (Long, Long?) -> Unit): BookInfo = throw TextbookSourceException("не нужен")
    }
}
