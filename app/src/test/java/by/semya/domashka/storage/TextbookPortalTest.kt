package by.semya.domashka.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.catalog.TeachingLanguage
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookQuery
import by.semya.domashka.core.catalog.TextbookSourceException
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class PagesPdf : PdfSupport {
    override fun extractText(file: File) = PdfText("Литературное чтение.2 класс (ч.1)", "Воропаева В.С.", listOf("Первая страница текста для проверки скачивания книги."))
    override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(1), "image/jpeg")
}

/** Поддельный портал: ответы и сбои задаёт тест. */
private class FakeTransport(private val listHtml: String) : PortalTransport {
    val calls = ArrayList<String>()
    val forms = ArrayList<List<Pair<String, String>>>()
    var sessions = 0
    var failList = ArrayList<Throwable>() // сбои по очереди перед ответом на форму
    var failDownload = ArrayList<Throwable>()
    var body: ByteArray = "%PDF-1.4 образец".toByteArray(Charsets.ISO_8859_1)
    var fileName: String? = "lit_chtenie_2k_ch1_Voropaeva_rus_2022.pdf"
    var downloads = 0
    var failSession: Throwable? = null
    var cancels = 0
    /** Скачивание висит, пока не позовут cancel() — как соединение, переставшее отдавать данные. */
    var hangUntilCancel: java.util.concurrent.CountDownLatch? = null
    val hanging = java.util.concurrent.CountDownLatch(1)

    override fun openSession() {
        sessions++
        calls += "session"
        failSession?.let { throw it }
    }

    override fun cancel() {
        cancels++
        hangUntilCancel?.countDown()
    }

    override fun postForm(fields: List<Pair<String, String>>): String {
        calls += "form"
        forms += fields
        if (failList.isNotEmpty()) throw failList.removeAt(0)
        return listHtml
    }

    override fun download(id: String, target: File, maxBytes: Long, onProgress: (Long, Long?) -> Unit): PortalDownload {
        calls += "download $id"
        downloads++
        if (failDownload.isNotEmpty()) throw failDownload.removeAt(0)
        hangUntilCancel?.let { latch ->
            hanging.countDown()
            latch.await()
            throw IOException("Socket closed")
        }
        onProgress(0, body.size.toLong())
        target.writeBytes(body)
        onProgress(body.size.toLong(), body.size.toLong())
        return PortalDownload(fileName, body.size.toLong())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TextbookPortalTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var library: FileBookLibrary
    private lateinit var cache: File
    private val journal = ArrayList<JournalEntry>()
    private val pauses = ArrayList<Long>()

    private fun resource(name: String): String =
        TextbookPortalTest::class.java.getResourceAsStream("/portal/$name")!!.use { String(it.readBytes(), Charsets.UTF_8) }

    private val entry = TextbookEntry(
        id = "977", title = "Литературное чтение: учебное пособие. Ч.1", authors = "Воропаева, В. С., Куцанова, Т. С.",
        year = 2022, grade = 2, teachingLanguage = "Русский", language = Language.RU,
    )

    @Before fun setUp() {
        library = FileBookLibrary(context, PagesPdf(), File(tmp.newFolder(), "books"))
        cache = tmp.newFolder("cache")
    }

    private fun portal(t: FakeTransport) =
        TextbookPortal(library, cache, t, { journal += it }, { pauses += it })

    private fun failure(block: suspend () -> Unit): IOException {
        try {
            runBlocking { block() }
        } catch (e: IOException) {
            return e
        }
        fail("ожидался сбой")
        throw IllegalStateException()
    }

    // ---- поиск (критерии 1, 6) ----

    @Test
    fun searchSendsFormAndParsesSample() = runBlocking {
        val t = FakeTransport(resource("spisok-2kl-rus.html"))
        val page = portal(t).search(TextbookQuery(grade = 2, language = TeachingLanguage.RU))
        assertEquals(10, page.items.size)
        assertEquals(1, page.lastPage)
        assertEquals(listOf("session", "form"), t.calls)
        assertEquals(
            listOf("category" to "1", "class" to "2", "lang" to "1", "mode" to "none"),
            t.forms.single(),
        )
    }

    @Test
    fun formOmitsYearAndAllLanguagesAndUsesCategoryByGrade() = runBlocking {
        val t = FakeTransport(resource("spisok-2kl-vse.html"))
        val p = portal(t)
        p.search(TextbookQuery(grade = 7, language = TeachingLanguage.ALL, text = " математика "))
        p.search(TextbookQuery(grade = 11, language = TeachingLanguage.BE, page = 2))
        p.search(TextbookQuery(grade = 4, text = "пособие", page = 1))
        val (a, b, c) = t.forms
        assertEquals(listOf("category" to "2", "class" to "7", "query" to "математика", "mode" to "search"), a)
        assertEquals(listOf("category" to "3", "class" to "11", "lang" to "2", "page-nav" to "2", "mode" to "page"), b)
        assertEquals(listOf("category" to "1", "class" to "4", "query" to "пособие", "page-nav" to "1", "mode" to "page"), c)
        assertTrue(t.forms.flatten().none { it.first == "year" })
        assertEquals(1, t.sessions) // сессия одна на все запросы
    }

    @Test
    fun searchRetriesDroppedConnectionWithGrowingPauseThenSucceeds() = runBlocking {
        val t = FakeTransport(resource("spisok-2kl-rus.html"))
        t.failList = arrayListOf(IOException("Connection reset by peer"), IOException("reset"), IOException("reset"))
        val page = portal(t).search(TextbookQuery())
        assertEquals(10, page.items.size)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), pauses)
        assertEquals(1, t.sessions) // сессия открывается один раз, обрыв её не сбрасывает
    }

    @Test
    fun failedSessionDoesNotStopSearchAndIsNotReopened() = runBlocking {
        val t = FakeTransport(resource("spisok-2kl-rus.html"))
        t.failSession = IOException("Connection reset by peer")
        val p = portal(t)
        assertEquals(10, p.search(TextbookQuery()).items.size) // портал отвечает и без cookie
        p.search(TextbookQuery(page = 1))
        assertEquals(1, t.sessions)
        assertTrue(pauses.isEmpty())
    }

    @Test
    fun searchGivesFriendlyMessageAfterRetriesAndLogsError() {
        val t = FakeTransport("")
        t.failList = ArrayList(List(6) { UnknownHostException("x") })
        val e = failure { portal(t).search(TextbookQuery()) }
        assertTrue(e is TextbookSourceException)
        assertEquals("Нет связи с порталом учебников. Проверьте интернет и попробуйте ещё раз", e.message)
        assertEquals(5, t.forms.size) // первая попытка и четыре повтора
        assertEquals(JournalKind.ERROR, journal.single().kind)
        assertEquals("Поиск учебника", journal.single().operation)
    }

    @Test
    fun serverErrorIsRetriedButClientErrorIsNot() {
        val t = FakeTransport("")
        t.failList = ArrayList(List(5) { PortalHttpException(503) })
        val e = failure { portal(t).search(TextbookQuery()) }
        assertEquals("Портал учебников сейчас не отвечает. Попробуйте позже", e.message)
        assertEquals(5, t.forms.size)

        val t2 = FakeTransport("")
        t2.failList = arrayListOf(PortalHttpException(404))
        val e2 = failure { portal(t2).search(TextbookQuery()) }
        assertTrue(e2.message!!.contains("404"))
        assertEquals(1, t2.forms.size)
    }

    @Test
    fun portalMarkupChangeGivesClearMessageNotCrash() {
        val t = FakeTransport("<html><body><h1>Сайт переехал</h1></body></html>")
        val e = failure { portal(t).search(TextbookQuery()) }
        assertTrue(e is TextbookSourceException)
        assertTrue(e.message!!.startsWith("Портал учебников изменил устройство"))
        assertEquals(1, t.forms.size) // сбой разбора не повторяется
        assertEquals(JournalKind.ERROR, journal.single().kind)
    }

    @Test
    fun emptyAnswerIsEmptyListAndLoggedAsEvent() = runBlocking {
        val t = FakeTransport(resource("spisok-pusto.html"))
        val page = portal(t).search(TextbookQuery(text = "ъъъъ"))
        assertTrue(page.items.isEmpty())
        assertEquals(JournalKind.LESSON_EVENT, journal.single().kind)
        assertTrue(journal.single().response!!.contains("найдено 0"))
    }

    // ---- скачивание (критерий 2) ----

    @Test
    fun downloadSavesBookWithCatalogTitleAuthorsAndProgress() = runBlocking {
        val t = FakeTransport("")
        val progress = ArrayList<Pair<Long, Long?>>()
        val info = portal(t).download(entry) { b, total -> progress += b to total }
        assertEquals("Литературное чтение: учебное пособие. Ч.1", info.title) // не из метаданных PDF
        assertEquals("Воропаева, В. С., Куцанова, Т. С.", info.author)
        assertEquals("977", info.sourceId)
        assertEquals(BookFormat.PDF, info.format)
        assertEquals(Language.RU, info.language)
        assertEquals(listOf(info), library.list())
        assertEquals(0L to t.body.size.toLong(), progress.first())
        assertEquals(t.body.size.toLong() to t.body.size.toLong(), progress.last())
        assertTrue(File(cache, "uchebniki").listFiles().orEmpty().isEmpty()) // временный файл убран
        assertEquals(JournalKind.LESSON_EVENT, journal.single().kind)
        assertEquals("Скачивание учебника", journal.single().operation)
    }

    @Test
    fun secondDownloadOfSameBookReturnsExistingWithoutNetworkOrCopy() = runBlocking {
        val t = FakeTransport("")
        val p = portal(t)
        val first = p.download(entry) { _, _ -> }
        val second = p.download(entry) { _, _ -> }
        assertEquals(first.id, second.id)
        assertEquals(1, library.list().size)
        assertEquals(1, t.downloads)
    }

    @Test
    fun differentBookIsAnotherEntry() = runBlocking {
        val t = FakeTransport("")
        val p = portal(t)
        p.download(entry) { _, _ -> }
        p.download(entry.copy(id = "1028", title = "Литературное чтение: учебное пособие. Ч.2")) { _, _ -> }
        assertEquals(setOf("977", "1028"), library.list().map { it.sourceId }.toSet())
    }

    @Test
    fun belarusianBookKeepsLanguageFromCatalog() = runBlocking {
        val t = FakeTransport("")
        val info = portal(t).download(entry.copy(id = "1215", title = "Літаратурнае чытанне (ч.1): падручнік", language = Language.BE)) { _, _ -> }
        assertEquals(Language.BE, info.language)
    }

    @Test
    fun downloadRetriesDropThenGivesFriendlyMessageAndKeepsNothing() {
        val t = FakeTransport("")
        t.failDownload = ArrayList(List(5) { IOException("reset") })
        val e = failure { portal(t).download(entry) { _, _ -> } }
        assertEquals("Нет связи с порталом учебников. Проверьте интернет и попробуйте ещё раз", e.message)
        assertEquals(5, t.downloads)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L), pauses)
        assertTrue(runBlocking { library.list() }.isEmpty())
        assertTrue(File(cache, "uchebniki").listFiles().orEmpty().isEmpty())
        assertEquals(JournalKind.ERROR, journal.single().kind)
    }

    @Test
    fun downloadSucceedsAfterOneDrop() = runBlocking {
        val t = FakeTransport("")
        t.failDownload = arrayListOf(IOException("Connection reset by peer"))
        val info = portal(t).download(entry) { _, _ -> }
        assertEquals("977", info.sourceId)
        assertEquals(2, t.downloads)
    }

    @Test
    fun htmlInsteadOfPdfIsNotSavedAsBook() {
        val t = FakeTransport("")
        t.body = "<html>Технические работы</html>".toByteArray()
        val e = failure { portal(t).download(entry) { _, _ -> } }
        assertTrue(e is TextbookSourceException)
        assertTrue(e.message!!.contains("вместо учебника"))
        assertTrue(runBlocking { library.list() }.isEmpty())
    }

    @Test
    fun brokenPdfGivesBookMessageNotCrash() {
        val t = FakeTransport("")
        val bad = FileBookLibrary(context, object : PdfSupport {
            override fun extractText(file: File): PdfText = throw by.semya.domashka.core.book.BookFormatException("Не удалось прочитать PDF: файл повреждён")
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(), "image/jpeg")
        }, File(tmp.newFolder(), "books"))
        val e = failure { TextbookPortal(bad, cache, t, { }, { }).download(entry) { _, _ -> } }
        assertEquals("Не удалось прочитать PDF: файл повреждён", e.message)
        assertEquals(1, t.downloads) // разбор не повторяется как обрыв связи
    }

    @Test
    fun leftoverPartFilesFromKilledProcessAreRemovedBeforeNewDownload() = runBlocking {
        val dir = File(cache, "uchebniki").apply { mkdirs() }
        File(dir, "977-old.part").writeBytes(ByteArray(1000))
        portal(FakeTransport("")).download(entry) { _, _ -> }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun cancelWhileConnectionHangsAbortsItAtOnce() {
        val t = FakeTransport("")
        t.hangUntilCancel = java.util.concurrent.CountDownLatch(1)
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        val job = scope.launch { portal(t).download(entry) { _, _ -> } }
        assertTrue(t.hanging.await(5, java.util.concurrent.TimeUnit.SECONDS))
        val at = System.currentTimeMillis()
        runBlocking { job.cancelAndJoin() }
        assertTrue(System.currentTimeMillis() - at < 3_000)
        assertTrue(t.cancels >= 1) // соединение оборвано, а не ждали тайм-аута чтения
        assertEquals(1, t.downloads) // обрыв из-за отмены не повторяется
        assertTrue(runBlocking { library.list() }.isEmpty())
    }

    @Test
    fun cancelledScreenStopsDownload() {
        val t = FakeTransport("")
        val job = kotlinx.coroutines.Job()
        var cancelledSeen = false
        try {
            runBlocking(job) {
                portal(t).download(entry) { _, _ ->
                    job.cancel()
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            cancelledSeen = true
        }
        assertTrue(cancelledSeen)
        assertTrue(runBlocking(kotlinx.coroutines.NonCancellable) { library.list() }.isEmpty())
        assertFalse(File(cache, "uchebniki").listFiles().orEmpty().any())
    }
}
