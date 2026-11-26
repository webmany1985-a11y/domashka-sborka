package by.semya.domashka.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookCodec
import by.semya.domashka.core.book.PdfPageMap
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Страницы учебника как их отдаёт извлечение: номер страницы вверху, текст с отступом, строка правообладателя. */
private class TextbookPdf(val pages: List<String>) : PdfSupport {
    var extractCalls = 0
    override fun extractText(file: File) = extractText(file, true) {}
    override fun extractText(file: File, textbookHint: Boolean, onPage: () -> Unit): PdfText {
        extractCalls++
        return PdfText("Учебник", null, pages, textbookLayout = true)
    }
    override fun renderPage(file: File, page: Int) = PageImage(byteArrayOf(1), "image/jpeg")
}

private val footer = "        Правообладатель Национальный институт образования"

private fun textPage(label: Int?, n: Int): String = buildString {
    if (label != null) append("     $label\n")
    append("  Осенью в лесу стало тихо, номер $n. Птицы улетели на юг,\n")
    append("а ёжик приготовил тёплую норку и запас яблок на\n")
    append("всю зиму. Он работал с утра до вечера, не жалея\n")
    append("лап. Кто заранее запасся, тот не скучает. Вот и\n")
    append("сказал ёжик соседям: «Зима пришла, а мы готовы».\n")
    append(footer).append('\n')
}

/** Старая схема: книга скачана до просмотра, у отрывков нет страниц PDF; сканов нет. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class BookLibraryPagesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val root get() = File(tmp.root, "books")

    // обложка и титул без номеров, страницы 1..8 — файл сдвинут на 2
    private val pages = listOf("", textPage(null, 0)) + (1..8).map { textPage(it, it) }

    private fun pdfFile() = File(tmp.newFolder(), "u.pdf").also { it.writeBytes("%PDF-1.4".toByteArray() + ByteArray(50)) }

    /** Книга со старым book.json: страницы PDF стёрты у всех отрывков. */
    private fun oldBook(pdf: PdfSupport, sourceId: String? = "977"): Triple<FileBookLibrary, String, List<BookChapter>> {
        val lib = FileBookLibrary(context, pdf, root)
        val info = runBlocking { lib.importFile(pdfFile(), "u.pdf", ImportMeta("Учебник", null, sourceId, Language.RU)) }
        val fresh = runBlocking { lib.open(info.id) }.chapters
        val old = fresh.map { ch -> ch.copy(fragments = ch.fragments.map { it.copy(pdfPage = null) }) }
        File(root, "${info.id}/book.json").writeText(BookCodec.encodeChapters(old), Charsets.UTF_8)
        return Triple(lib, info.id, fresh)
    }

    @Test
    fun oldBookWithoutScansGetsSamePageMappingAsNewScheme() = runBlocking {
        val (lib, id, fresh) = oldBook(TextbookPdf(pages))
        val expected = PdfPageMap(fresh)
        assertTrue(expected.pageOfLabel(1) != null) // у новой схемы связь есть
        assertNull(PdfPageMap(lib.open(id).chapters).pageOfLabel(1)) // у старой — нет

        assertTrue(lib.pagesNeedPreparing(id))
        assertTrue(lib.preparePages(id))

        val migrated = lib.open(id)
        val map = PdfPageMap(migrated.chapters)
        for (label in 1..8) assertEquals("номер $label", expected.pageOfLabel(label), map.pageOfLabel(label))
        assertEquals(2, map.pageOfLabel(1)) // обложка и титул — две страницы без номера
        // отрывки не заменены: тексты и число прежние
        assertEquals(fresh.map { c -> c.fragments.map { it.text } }, migrated.chapters.map { c -> c.fragments.map { it.text } })
        assertEquals(fresh.map { it.title }, migrated.chapters.map { it.title })
        assertFalse(lib.pagesNeedPreparing(id)) // второй раз не нужно
    }

    @Test
    fun migrationKeepsLessonPlaceAndRunsOnce() = runBlocking {
        val pdf = TextbookPdf(pages)
        val (lib, id, _) = oldBook(pdf)
        lib.setPosition(id, 0, 2)
        val before = pdf.extractCalls
        assertTrue(lib.preparePages(id))
        assertEquals(before + 1, pdf.extractCalls)
        assertEquals(0, lib.info(id).lastChapter)
        assertEquals(2, lib.info(id).lastFragment)
        assertFalse(lib.preparePages(id))
        assertEquals(before + 1, pdf.extractCalls)
    }

    @Test
    fun bookNotFromPortalIsNotMigrated() = runBlocking {
        val (lib, id, _) = oldBook(TextbookPdf(pages), sourceId = null)
        assertFalse(lib.pagesNeedPreparing(id))
        assertFalse(lib.preparePages(id))
    }

    @Test
    fun failedMigrationIsNotRepeatedOnEveryOpening() = runBlocking {
        val pdf = TextbookPdf(pages)
        val (lib, id, _) = oldBook(pdf)
        val broken = object : PdfSupport by pdf {
            override fun extractText(file: File, textbookHint: Boolean, onPage: () -> Unit): PdfText =
                throw by.semya.domashka.core.book.BookFormatException("не разобрался")
        }
        val lib2 = FileBookLibrary(context, broken, root)
        assertTrue(lib2.pagesNeedPreparing(id))
        assertFalse(lib2.preparePages(id))
        assertFalse(lib2.pagesNeedPreparing(id)) // метка: повторно не разбираем
        assertNotNull(lib.open(id)) // книга цела
    }

    @Test
    fun viewPageIsStoredApartFromLessonPlace() = runBlocking {
        val (lib, id, _) = oldBook(TextbookPdf(pages))
        lib.setPosition(id, 0, 1)
        assertNull(lib.info(id).viewPage)
        lib.setViewPage(id, 42)
        val info = lib.info(id)
        assertEquals(42, info.viewPage)
        assertEquals(1, info.lastFragment) // место занятия не тронуто
        lib.setPosition(id, 0, 3)
        assertEquals(42, lib.info(id).viewPage) // и наоборот
    }
}
