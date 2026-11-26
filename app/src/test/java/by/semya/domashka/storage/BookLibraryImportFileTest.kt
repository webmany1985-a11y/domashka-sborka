package by.semya.domashka.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.BookFormatException
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Импорт готового файла (скачанный учебник): название из каталога, дубликат по источнику, предел размера. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BookLibraryImportFileTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val pdf = object : PdfSupport {
        override fun extractText(file: File) = PdfText("Название из метаданных", "Автор из метаданных", listOf("Страница с текстом, достаточно длинным для книги."))
        override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(1), "image/jpeg")
    }

    private fun library() = FileBookLibrary(context, pdf, File(tmp.newFolder(), "books"))

    private fun file(size: Int = 100): File = File(tmp.newFolder(), "x.pdf").also { it.writeBytes("%PDF-1.4".toByteArray() + ByteArray(size)) }

    @Test
    fun metaOverridesTitleAuthorLanguageAndRemembersSource() = runBlocking {
        val lib = library()
        val src = file()
        val info = lib.importFile(src, "x.pdf", ImportMeta("Учебник из каталога", "Иванов И.И.", "977", Language.BE))
        assertEquals("Учебник из каталога", info.title)
        assertEquals("Иванов И.И.", info.author)
        assertEquals(Language.BE, info.language)
        assertEquals("977", info.sourceId)
        assertEquals(info, lib.findBySource("977"))
        assertEquals("Учебник из каталога", lib.open(info.id).info.title)
        assertEquals("977", lib.list().single().sourceId) // переживает перечитывание info.json
    }

    @Test
    fun sameSourceTwiceGivesOneBook() = runBlocking {
        val lib = library()
        val a = lib.importFile(file(), "x.pdf", ImportMeta(sourceId = "977"))
        val b = lib.importFile(file(), "x.pdf", ImportMeta(sourceId = "977"))
        assertEquals(a.id, b.id)
        assertEquals(1, lib.list().size)
        assertNull(lib.findBySource("1028"))
    }

    @Test
    fun withoutMetaBehavesAsBefore() = runBlocking {
        val info = library().importFile(file(), "x.pdf", ImportMeta())
        assertEquals("Название из метаданных", info.title)
        assertNull(info.sourceId)
    }

    @Test
    fun fileOverLimitIsRefusedWithMessage() {
        val lib = library()
        try {
            runBlocking { lib.importFile(file(5000), "x.pdf", ImportMeta(maxBytes = 1000)) }
            fail()
        } catch (e: BookFormatException) {
            assertTrue(e.message!!, e.message!!.contains("слишком большой"))
        }
        assertTrue(runBlocking { lib.list() }.isEmpty())
    }

    @Test
    fun portalFileOf58MbIsAcceptedNoSizeLimit() = runBlocking {
        val big = File(tmp.newFolder(), "big.pdf")
        java.io.RandomAccessFile(big, "rw").use {
            it.write("%PDF-1.4".toByteArray())
            it.setLength(58L * 1024 * 1024) // как учебник 970; разреженный файл
        }
        val info = library().importFile(big, "big.pdf", ImportMeta(sourceId = "970"))
        assertEquals("970", info.sourceId)
        assertEquals(FileBookLibrary.NO_LIMIT, ImportMeta().maxBytes)
    }

    @Test
    fun portalBookAsksForTextbookExtractionAndOrdinaryFileDoesNot() = runBlocking {
        val hints = ArrayList<Boolean>()
        val spy = object : PdfSupport {
            override fun extractText(file: File) = extractText(file, false) {}
            override fun extractText(file: File, textbookHint: Boolean, onPage: () -> Unit): PdfText {
                hints += textbookHint
                return PdfText(null, null, listOf("Страница с текстом, достаточно длинным для книги."))
            }
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(1), "image/jpeg")
        }
        val lib = FileBookLibrary(context, spy, File(tmp.newFolder(), "books"))
        lib.importFile(file(), "x.pdf", ImportMeta(sourceId = "977"))
        lib.importFile(file(), "y.pdf", ImportMeta())
        assertEquals(listOf(true, false), hints)
    }

    @Test
    fun cancelDuringParsingStopsBetweenPagesAndSavesNothing() {
        val job = kotlinx.coroutines.Job()
        var pagesParsed = 0
        val slow = object : PdfSupport {
            override fun extractText(file: File) = extractText(file, false) {}
            override fun extractText(file: File, textbookHint: Boolean, onPage: () -> Unit): PdfText {
                repeat(100) {
                    onPage()
                    pagesParsed++
                    if (pagesParsed == 3) job.cancel() // экран закрыли посреди разбора
                }
                return PdfText(null, null, List(100) { "Страница с текстом, достаточно длинным для книги." })
            }
            override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(1), "image/jpeg")
        }
        val root = File(tmp.newFolder(), "books")
        val lib = FileBookLibrary(context, slow, root)
        var cancelled = false
        try {
            runBlocking(job) { lib.importFile(file(), "x.pdf", ImportMeta(sourceId = "977")) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled) // отмена, а не «файл повреждён»
        assertEquals(3, pagesParsed) // разбор остановлен на следующей странице
        assertTrue(runBlocking { lib.list() }.isEmpty())
    }
}
