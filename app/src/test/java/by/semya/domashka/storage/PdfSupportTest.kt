package by.semya.domashka.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import by.semya.domashka.core.Language
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.BookFormatException
import by.semya.domashka.core.book.TextbookPages
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Настоящий pdfbox-android на образцах (reportlab, шрифт DejaVu, кириллица):
 * страница 1 — текст, страница 2 — только картинка (скан), страница 3 — текст.
 * Отрисовка PdfRenderer на JVM не проверяется — только на телефоне.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PdfSupportTest {
    @get:Rule val tmp = TemporaryFolder()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun sample(name: String): File {
        val f = File(tmp.newFolder(), name)
        f.writeBytes(PdfSupportTest::class.java.getResourceAsStream("/book/$name")!!.use { it.readBytes() })
        return f
    }

    @Test
    fun extractsCyrillicTextLayerAndMetadataPerPage() {
        val text = AndroidPdfSupport(context).extractText(sample("tekst-i-skan.pdf"))
        assertEquals("Школьные истории", text.title)
        assertEquals("Ольга Сергеева", text.author)
        assertEquals(3, text.pageTexts.size)
        assertTrue(text.pageTexts[0], text.pageTexts[0].contains("Осенью Миша с бабушкой пошёл в лес за грибами"))
        assertTrue(text.pageTexts[0].contains("— Смотри, бабушка, какой красавец!"))
        assertTrue("у скана нет текстового слоя: «${text.pageTexts[1]}»", text.pageTexts[1].isBlank())
        assertTrue(text.pageTexts[2].contains("Бабушка пожарила грибы"))
    }

    @Test
    fun importGivesFragmentsAndScanPageNumbersEndToEnd() = runBlocking {
        val root = File(tmp.newFolder(), "books")
        val lib = FileBookLibrary(context, AndroidPdfSupport(context), root)
        val uri = android.net.Uri.fromFile(sample("tekst-i-skan.pdf"))
        val info = lib.import(uri)
        assertEquals(BookFormat.PDF, info.format)
        assertEquals("Школьные истории", info.title)
        assertEquals(Language.RU, info.language)
        val frags = lib.open(info.id).chapters.single().fragments
        assertEquals(listOf(null, 1, null), frags.map { it.pdfPage })
        assertTrue(frags[0].text.startsWith("Миша и осенний лес"))
        assertTrue(frags[0].text.contains("Осенью Миша с бабушкой пошёл в лес за грибами. Под ёлкой он нашёл большой белый гриб"))
        assertEquals("", frags[1].text)
    }

    private fun assertFails(name: String, expect: String) {
        try {
            AndroidPdfSupport(context).extractText(sample(name))
            fail("$name: ожидалось BookFormatException")
        } catch (e: BookFormatException) {
            assertTrue("«${e.message}» должно содержать «$expect»", e.message!!.contains(expect))
        }
    }

    @Test
    fun passwordProtectedPdfSaysSo() = assertFails("zashchishchennyj.pdf", "паролем")

    @Test
    fun brokenPdfGivesRussianMessageNotCrash() {
        try {
            AndroidPdfSupport(context).extractText(sample("povrezhdennyj.pdf"))
            fail("ожидалось BookFormatException")
        } catch (e: BookFormatException) {
            assertTrue(e.message!!.any { it in 'а'..'я' })
        }
    }

    // Учебник в духе портала (reportlab, DejaVu): обложка-картинка, титул без номера, страницы 1–6 с номером
    // внизу (одна — вверху), строка правообладателя, «Ђ» вместо ударения, стих в две колонки, вопросы с переносами.
    private fun textbookFragments(): List<by.semya.domashka.core.book.BookFragment> = runBlocking {
        val lib = FileBookLibrary(context, AndroidPdfSupport(context), File(tmp.newFolder(), "books"))
        val info = lib.import(android.net.Uri.fromFile(sample("uchebnik-stranicy.pdf")))
        lib.open(info.id).chapters.flatMap { it.fragments }
    }

    @Test
    fun textbookPdfOpensByPrintedPagesWithoutNumbersAndFooters() {
        val frags = textbookFragments()
        assertEquals(listOf(null, "1", "2", "3", "4", "5", "6"), frags.map { it.pageLabel })
        for (f in frags) {
            assertTrue(f.text, !f.text.contains("Правообладатель"))
            assertTrue(f.text, f.text.lines().none { it.trim().matches(Regex("\\d{1,2}")) })
        }
        assertTrue(frags[0].text.startsWith("Образцовое чтение"))
    }

    @Test
    fun textbookPdfKeepsAccentsColumnsAndSplitsQuestions() {
        val frags = textbookFragments()
        val verse = frags[1].text.lines()
        assertEquals("Купая малыша, напевают:", verse[0])
        assertEquals(listOf("Вода-царица,", "Всем помощница!", "Помогала лугам,", "Помогай и нам!"), verse.subList(1, 5))
        assertEquals(listOf("С гу\u0301ся вода,", "С лебедя вода,", "С моего дитя\u0301ти", "Вся худоба\u0301."), verse.subList(5, 9))
        assertEquals(9, verse.size) // пояснение «Вся худоба́ — все болезни» в текст для чтения не вошло
        assertTrue(!frags[1].text.contains('Ђ'))

        val p2 = frags[2]
        assertEquals(
            listOf(
                "Прочитайте, какие слова говорят ребёнку, лаская его.",
                "Какие ещё ласковые слова можно сказать малышу?",
                "Как вы понимаете слова: вода «всем помощница»?",
            ),
            p2.questions,
        )
        assertTrue(p2.text, !p2.text.contains("Прочитайте"))
        // слова, разорванные переносом строки, склеены; абзацы остаются отдельными строками
        assertTrue(p2.text, p2.text.contains("мудрые пословицы и сказки найдёте вы в этой стране."))
        assertEquals(2, p2.text.lines().size)
        // дефис в «Давным-давно» не потерян, номер вверху страницы 4 убран
        assertTrue(frags[3].text.contains("Давным-давно"))
        assertTrue(frags[4].text.startsWith("Зимой ёжик спал"))
    }

    @Test
    fun ordinaryPdfIsExtractedAsBeforeWithoutTextbookLayout() {
        val text = AndroidPdfSupport(context).extractText(sample("tekst-i-skan.pdf"))
        assertTrue(!text.textbookLayout)
        val all = text.pageTexts.joinToString("")
        assertTrue(all.none { it == TextbookPages.SMALL_FONT || it == TextbookPages.OTHER_FONT })
        // обычное извлечение pdfbox: слова через пробел, строки — через перевод строки
        assertTrue(text.pageTexts[0].contains("Осенью Миша с бабушкой пошёл в лес за грибами"))
    }

    @Test
    fun textbookPdfWithFootersIsExtractedLineByLine() {
        val text = AndroidPdfSupport(context).extractText(sample("uchebnik-stranicy.pdf"))
        assertTrue(text.textbookLayout)
        // подсказка «книга с портала» — построчно и без строки правообладателя
        assertTrue(AndroidPdfSupport(context).extractText(sample("tekst-i-skan.pdf"), textbookHint = true) {}.textbookLayout)
    }
}
