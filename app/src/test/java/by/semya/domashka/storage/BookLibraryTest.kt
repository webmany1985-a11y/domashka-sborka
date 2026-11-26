package by.semya.domashka.storage

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.BookFormatException
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Подмена PDF-части: текст страниц задаёт тест, картинка — заглушка. */
private class FakePdf(private val pages: List<String>) : PdfSupport {
    var rendered = ArrayList<Int>()
    override fun extractText(file: File) = PdfText("Сканы урока", "Автор Сканов", pages)
    override fun renderPage(file: File, page: Int): PageImage {
        rendered.add(page)
        return PageImage(byteArrayOf(1, 2, 3), "image/jpeg")
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BookLibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var root: File
    private var now = 1_000L

    @Before fun setUp() {
        root = File(tmp.root, "books")
    }

    private fun library(pdf: PdfSupport = FakePdf(emptyList())) = FileBookLibrary(context, pdf, root) { now++ }

    private fun sampleUri(resource: String, fileName: String = resource): Uri {
        val bytes = BookLibraryTest::class.java.getResourceAsStream("/book/$resource")!!.use { it.readBytes() }
        val f = File(tmp.newFolder(), fileName)
        f.writeBytes(bytes)
        return Uri.fromFile(f)
    }

    private fun importFails(lib: BookLibrary, uri: Uri, expect: String) {
        try {
            runBlocking { lib.import(uri) }
            fail("ожидался отказ: $expect")
        } catch (e: BookFormatException) {
            assertTrue("«${e.message}» должно содержать «$expect»", e.message!!.contains(expect))
        }
    }

    @Test
    fun importsEveryFormatAndListsThemNewestFirst() = runBlocking {
        val lib = library()
        val fb2 = lib.import(sampleUri("lesnye-istorii.fb2"))
        val epub = lib.import(sampleUri("dom-u-reki-ncx.epub"))
        val docx = lib.import(sampleUri("shkolnyj-den.docx"))
        val txt = lib.import(sampleUri("zima-1251.txt"))
        val be = lib.import(sampleUri("vyasely-dzen-be.fb2"))

        assertEquals("Лесные истории", fb2.title)
        assertEquals(BookFormat.FB2, fb2.format)
        assertEquals(3, fb2.chapterCount)
        assertEquals("Анна Ивановна Лесная", fb2.author)
        assertEquals(BookFormat.EPUB, epub.format)
        assertEquals(BookFormat.DOCX, docx.format)
        assertEquals("zima-1251", txt.title)
        assertEquals(Language.RU, txt.language)
        assertEquals(Language.BE, be.language)

        assertEquals(listOf(be.id, txt.id, docx.id, epub.id, fb2.id), lib.list().map { it.id })
    }

    @Test
    fun infoReadsOnlyTheCardWithPosition() = runBlocking {
        val lib = library()
        val a = lib.import(sampleUri("lesnye-istorii.fb2"))
        lib.setPosition(a.id, 1, 0)
        File(root, "${a.id}/book.json").writeText("не читается") // текст не нужен для info()
        val info = lib.info(a.id)
        assertEquals("Лесные истории", info.title)
        assertEquals(1, info.lastChapter)
        try {
            lib.info("../x")
            fail()
        } catch (e: BookFormatException) {
        }
    }

    @Test
    fun importOfFb2WithHugeImageWorksAndStagingIsGone() = runBlocking {
        val text = BookLibraryTest::class.java.getResourceAsStream("/book/lesnye-istorii.fb2")!!.use { String(it.readBytes(), Charsets.UTF_8) }
        val f = File(tmp.newFolder(), "s-kartinkoj.fb2")
        f.writeText(text.replace("</FictionBook>", "<binary id=\"c\" content-type=\"image/jpeg\">${"QUJD".repeat(2_000_000)}</binary></FictionBook>"))
        val lib = library()
        val info = lib.import(Uri.fromFile(f))
        assertEquals(3, info.chapterCount)
        assertTrue("в хранимых главах нет картинки", File(root, "${info.id}/book.json").length() < 10_000)
        assertEquals(listOf(info.id), root.list()!!.toList())
    }

    @Test
    fun bookAndPositionSurviveRestart() = runBlocking {
        val first = library()
        val info = first.import(sampleUri("lesnye-istorii.fb2"))
        first.setPosition(info.id, chapter = 1, fragment = 0)

        val afterRestart = library() // новый экземпляр читает с диска
        val listed = afterRestart.list().single()
        assertEquals(1, listed.lastChapter)
        assertEquals(0, listed.lastFragment)
        val book = afterRestart.open(info.id)
        assertEquals(listOf("Ёжик", "Белка", "Лиса"), book.chapters.map { it.title })
        assertTrue(book.chapters[0].fragments[0].text.startsWith("Утром ёжик вышел из норы."))
        assertEquals(1, book.info.lastChapter)
        // Оригинал файла сохранён как есть
        assertTrue(File(root, "${info.id}/original.fb2").length() > 0)
    }

    @Test
    fun positionIsClampedAndLaterOverwritesEarlier() = runBlocking {
        val lib = library()
        val info = lib.import(sampleUri("lesnye-istorii.fb2"))
        lib.setPosition(info.id, 2, 0)
        lib.setPosition(info.id, 99, -5)
        val p = lib.list().single()
        assertEquals(2, p.lastChapter) // глав три: последняя — индекс 2
        assertEquals(0, p.lastFragment)
    }

    @Test
    fun deleteRemovesBookFilesAndIsIdempotent() = runBlocking {
        val lib = library()
        val a = lib.import(sampleUri("lesnye-istorii.fb2"))
        val b = lib.import(sampleUri("zima-utf8.txt"))
        lib.delete(a.id)
        lib.delete(a.id)
        assertEquals(listOf(b.id), lib.list().map { it.id })
        assertFalse(File(root, a.id).exists())
        try {
            lib.open(a.id)
            fail("удалённая книга не должна открываться")
        } catch (e: BookFormatException) {
            assertTrue(e.message!!.contains("не найдена"))
        }
        try {
            library().delete("../..") // обход пути отклоняется, ничего не стирается
            fail("обход пути должен отклоняться")
        } catch (e: BookFormatException) {
            assertTrue(tmp.root.exists())
        }
    }

    @Test
    fun setPositionOfDeletedBookDoesNothing() = runBlocking {
        val lib = library()
        val a = lib.import(sampleUri("zima-utf8.txt"))
        lib.delete(a.id)
        lib.setPosition(a.id, 0, 0)
        assertEquals(emptyList<Any>(), lib.list())
        assertFalse(File(root, a.id).exists())
    }

    @Test
    fun brokenAndUnsupportedFilesGiveRussianMessageAndLeaveNothingBehind() {
        val lib = library()
        importFails(lib, sampleUri("broken-truncated.epub"), "")
        importFails(lib, sampleUri("not-a-book.fb2"), "FB2")
        importFails(lib, sampleUri("random.bin"), "не поддерживается")
        val empty = File(tmp.newFolder(), "empty.txt").apply { writeBytes(ByteArray(0)) }
        importFails(lib, Uri.fromFile(empty), "пуст")
        importFails(lib, Uri.fromFile(File(tmp.root, "net-takogo.txt")), "Не удалось открыть")
        assertEquals(emptyList<Any>(), runBlocking { lib.list() })
        assertTrue(root.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun ownPdfOver30MbIsCopiedWithoutLimit() = runBlocking {
        val big = File(tmp.newFolder(), "big.pdf")
        RandomAccessFile(big, "rw").use {
            it.write("%PDF-1.4".toByteArray())
            it.setLength(31L * 1024 * 1024) // разреженный файл: места на диске почти не занимает
        }
        val lib = library(FakePdf(listOf("Страница с текстом, достаточно длинным для книги.")))
        val info = lib.import(Uri.fromFile(big))
        assertEquals(BookFormat.PDF, info.format)
        assertEquals(31L * 1024 * 1024, File(File(root, info.id), "original.pdf").length())
    }

    @Test
    fun textBookOutOfMemoryGivesClearMessageAndLeavesNothing() {
        val lib = FileBookLibrary(context, FakePdf(emptyList()), root, parseBytes = { _, _ -> throw OutOfMemoryError("test") })
        importFails(lib, sampleUri("zima-utf8.txt"), "слишком большой для разбора на телефоне")
        assertTrue(root.listFiles().orEmpty().none { !it.name.startsWith(".") })
    }

    @Test
    fun hugePdfFallsBackToImagePagesWhenTextParsingRunsOutOfMemory() = runBlocking {
        val pdf = object : PdfSupport {
            override fun extractText(file: File): PdfText = throw OutOfMemoryError("pdfbox")
            override fun pageCount(file: File) = 25
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(7), "image/jpeg")
        }
        val lib = library(pdf)
        val src = File(tmp.newFolder(), "Biologiya_7kl.pdf").apply { writeBytes("%PDF-1.4".toByteArray() + ByteArray(50)) }
        val info = lib.importFile(src, src.name, ImportMeta(title = "Биология 7", sourceId = "970"))
        assertTrue(info.textless)
        assertEquals("Биология 7", info.title)
        assertEquals(3, info.chapterCount)
        val book = lib.open(info.id)
        val frags = book.chapters.flatMap { it.fragments }
        assertEquals((0 until 25).toList(), frags.map { it.pdfPage })
        assertTrue(frags.all { it.text.isEmpty() })
        assertEquals(10, book.chapters[0].fragments.size)
        assertEquals(5, book.chapters[2].fragments.size)
        assertEquals("Страницы 1–10", book.chapters[0].title)
        assertTrue(lib.list().single().textless) // переживает перечитывание info.json
        assertEquals("image/jpeg", lib.pdfPageImage(info.id, 24).mimeType)
    }

    @Test
    fun outOfMemoryWrappedByPdfSupportAlsoFallsBack() = runBlocking {
        val pdf = object : PdfSupport {
            override fun extractText(file: File): PdfText =
                throw BookFormatException("PDF слишком большой или сложный для этого телефона", OutOfMemoryError("x"))
            override fun pageCount(file: File) = 3
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(7), "image/jpeg")
        }
        val info = library(pdf).importFile(
            File(tmp.newFolder(), "a.pdf").apply { writeBytes("%PDF-1.4".toByteArray() + ByteArray(9)) }, "a.pdf", ImportMeta(),
        )
        assertTrue(info.textless)
        assertEquals(1, info.chapterCount)
    }

    @Test
    fun hugePdfThatRendererCannotOpenEitherIsRefusedNotCrashed() {
        val pdf = object : PdfSupport {
            override fun extractText(file: File): PdfText = throw OutOfMemoryError("pdfbox")
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(7), "image/jpeg")
        }
        try {
            runBlocking {
                library(pdf).importFile(File(tmp.newFolder(), "a.pdf").apply { writeBytes("%PDF-1.4xx".toByteArray()) }, "a.pdf", ImportMeta())
            }
            fail()
        } catch (e: BookFormatException) {
            assertTrue(e.message!!, e.message!!.contains("слишком большой"))
        }
    }

    @Test
    fun pdfOverTextThresholdSkipsPdfboxAndOpensAsImages() = runBlocking {
        var extractCalls = 0
        val pdf = object : PdfSupport {
            override fun extractText(file: File): PdfText { extractCalls++; return PdfText(null, null, listOf("x")) }
            override fun pageCount(file: File) = 12
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(7), "image/jpeg")
        }
        val lib = FileBookLibrary(context, pdf, root, pdfTextMaxBytes = 1000)
        val big = File(tmp.newFolder(), "big.pdf").apply { writeBytes("%PDF-1.4".toByteArray() + ByteArray(2000)) }
        val info = lib.importFile(big, "big.pdf", ImportMeta())
        assertEquals(0, extractCalls)
        assertTrue(info.textless)
        assertEquals(2, info.chapterCount)
        val small = File(tmp.newFolder(), "small.pdf").apply { writeBytes("%PDF-1.4".toByteArray() + ByteArray(100)) }
        assertFalse(lib.importFile(small, "small.pdf", ImportMeta()).textless)
        assertEquals(1, extractCalls)
    }

    @Test
    fun overThresholdPdfThatRendererCannotOpenStillTriesText() = runBlocking {
        val pdf = FakePdf(listOf("Страница с текстом, достаточно длинным для книги.")) // pageCount по умолчанию бросает
        val lib = FileBookLibrary(context, pdf, root, pdfTextMaxBytes = 10)
        val f = File(tmp.newFolder(), "a.pdf").apply { writeBytes("%PDF-1.4".toByteArray() + ByteArray(100)) }
        assertFalse(lib.importFile(f, "a.pdf", ImportMeta()).textless)
    }

    @Test
    fun defaultTextThresholdKeepsOrdinaryTextbooksAsText() {
        val limit = FileBookLibrary.defaultPdfTextLimit()
        assertTrue(limit >= 12L * 1024 * 1024) // 2 класс: 8–12 МБ
        assertTrue(limit <= 40L * 1024 * 1024)
        assertTrue(58L * 1024 * 1024 > limit)
    }

    @Test
    fun ordinaryPdfIsNotTextless() = runBlocking {
        val info = library(FakePdf(listOf("Страница с текстом, достаточно длинным для книги."))).importFile(
            File(tmp.newFolder(), "a.pdf").apply { writeBytes("%PDF-1.4".toByteArray() + ByteArray(9)) }, "a.pdf", ImportMeta(),
        )
        assertFalse(info.textless)
    }

    @Test
    fun unfinishedImportIsCleanedUpOnList() = runBlocking {
        val lib = library()
        val ok = lib.import(sampleUri("zima-utf8.txt"))
        val orphan = File(root, "11111111-2222-3333-4444-555555555555").apply { mkdirs() }
        File(orphan, "original.txt").writeText("недобитый импорт")
        assertEquals(listOf(ok.id), lib.list().map { it.id })
        assertFalse(orphan.exists())
    }

    @Test
    fun corruptedCardIsSkippedNotFatal() = runBlocking {
        val lib = library()
        val a = lib.import(sampleUri("zima-utf8.txt"))
        val b = lib.import(sampleUri("lesnye-istorii.fb2"))
        File(root, "${a.id}/info.json").writeText("{не json")
        assertEquals(listOf(b.id), lib.list().map { it.id })
        try {
            lib.open(a.id)
            fail()
        } catch (e: BookFormatException) {
            assertTrue(e.message!!.contains("повреждена"))
        }
    }

    @Test
    fun noTempFilesRemainAfterWrites() = runBlocking {
        val lib = library()
        val a = lib.import(sampleUri("lesnye-istorii.fb2"))
        lib.setPosition(a.id, 1, 0)
        val names = File(root, a.id).list()!!.toSet()
        assertEquals(setOf("original.fb2", "book.json", "info.json"), names)
    }

    @Test
    fun pdfWithTextAndScannedPagesViaFakeSupport() = runBlocking {
        val pdf = FakePdf(
            listOf(
                "Первая страница рассказывает о том, как Миша шёл в школу.",
                "", // скан
                "Третья страница снова с текстовым слоем и словами для чтения.",
            ),
        )
        val lib = library(pdf)
        val info = lib.import(sampleUri("tekst-i-skan.pdf", "kniga.pdf"))
        assertEquals(BookFormat.PDF, info.format)
        assertEquals("Сканы урока", info.title)
        assertEquals("Автор Сканов", info.author)
        val frags = lib.open(info.id).chapters.single().fragments
        assertEquals(listOf(null, 1, null), frags.map { it.pdfPage })
        assertEquals("", frags[1].text)

        val image = lib.pdfPageImage(info.id, 1)
        assertEquals("image/jpeg", image.mimeType)
        assertEquals(listOf(1), pdf.rendered)
    }

    @Test
    fun pdfPageImageOfNonPdfBookIsRefused() {
        val lib = library()
        val info = runBlocking { lib.import(sampleUri("zima-utf8.txt")) }
        try {
            runBlocking { lib.pdfPageImage(info.id, 0) }
            fail()
        } catch (e: BookFormatException) {
            assertTrue(e.message!!.contains("не PDF"))
        }
    }

    @Test
    fun pdfFileDetectedByContentEvenWithWrongExtension() = runBlocking {
        val lib = library(FakePdf(listOf("Страница с достаточным количеством букв для текстового слоя.")))
        val info = lib.import(sampleUri("tekst-i-skan.pdf", "kniga.txt"))
        assertEquals(BookFormat.PDF, info.format)
        assertNull(info.author?.takeIf { it.isEmpty() })
    }
}
