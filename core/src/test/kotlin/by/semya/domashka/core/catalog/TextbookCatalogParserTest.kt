package by.semya.domashka.core.catalog

import by.semya.domashka.core.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Образец — настоящий ответ портала (2 класс, русский, 06.10.2026): resources/portal/spisok-2kl-rus.html. */
class TextbookCatalogParserTest {
    private fun resource(name: String): String =
        TextbookCatalogParserTest::class.java.getResourceAsStream("/portal/$name")!!.use { String(it.readBytes(), Charsets.UTF_8) }

    private val page = TextbookCatalogParser.parseList(resource("spisok-2kl-rus.html"))

    @Test
    fun readsAllTenRowsWithIds() {
        assertEquals(10, page.items.size)
        assertEquals(
            listOf("1148", "1179", "714", "1215", "1253", "1194", "1192", "977", "1028", "1143"),
            page.items.map { it.id },
        )
    }

    @Test
    fun splitsTitleAndAuthors() {
        val e = page.items.single { it.id == "977" }
        assertEquals("Литературное чтение: учебное пособие. Ч.1", e.title)
        assertEquals("Воропаева, В. С., Куцанова, Т. С.", e.authors)
        assertEquals(2022, e.year)
        assertEquals(2, e.grade)
        assertEquals("Русский", e.teachingLanguage)
        assertEquals(Language.RU, e.language)
        val math = page.items.single { it.id == "1143" }
        assertEquals("Математика (ч.1): учебное пособие", math.title) // пробел перед </b> убран
        assertEquals("Муравьёва Г.Л., Урбан М.А.", math.authors)
    }

    @Test
    fun belarusianTitlesAreMarkedByLettersAndWords() {
        val byId = page.items.associateBy { it.id }
        assertEquals(Language.BE, byId.getValue("1215").language) // і
        assertEquals(Language.BE, byId.getValue("1194").language)
        assertEquals(Language.BE, byId.getValue("1148").language) // «Беларуская мова: вучэбны…» — без і и ў
        assertEquals(Language.RU, byId.getValue("1192").language)
        assertEquals(Language.RU, byId.getValue("714").language)
        // язык обучения по порталу у белорусских учебников тоже «Русский» — он про класс, а не про текст
        assertEquals("Русский", byId.getValue("1215").teachingLanguage)
    }

    @Test
    fun knowsLastPageOfList() {
        assertEquals(0, page.page)
        assertEquals(1, page.lastPage)
        assertEquals(1, TextbookCatalogParser.parseList(resource("spisok-2kl-rus.html"), page = 1).page)
    }

    @Test
    fun emptyListIsEmptyNotError() {
        val html = resource("spisok-2kl-rus.html").let { h ->
            val cut = h.indexOf("""<tr book-id="1148">""")
            val end = h.indexOf("</table>")
            h.substring(0, cut) + h.substring(end)
        }
        val empty = TextbookCatalogParser.parseList(html)
        assertTrue(empty.items.isEmpty())
    }

    @Test
    fun foreignHtmlGivesPortalChangedMessage() {
        for (html in listOf("<html><body>Технические работы</body></html>", "", "{\"error\":1}")) {
            try {
                TextbookCatalogParser.parseList(html)
                fail("ожидалась TextbookSourceException для «$html»")
            } catch (e: TextbookSourceException) {
                assertTrue(e.message!!, e.message!!.contains("Портал"))
            }
        }
    }

    @Test
    fun rowWithMissingCellsIsPortalChange() {
        val html = """<table id="booklist"><tr book-id="5"><td>I</td><td>2</td></tr></table>"""
        try {
            TextbookCatalogParser.parseList(html)
            fail()
        } catch (e: TextbookSourceException) {
            assertEquals(TextbookCatalogParser.CHANGED, e.message)
        }
    }

    @Test
    fun decodesEntitiesInTitles() {
        val html = """<table id="booklist"><tr book-id="9"><td>I</td><td>3</td><td>2020</td><td>Русский</td>
            <td colspan="2"><b>Мир &amp; человек &laquo;3&raquo;</b><br>Иванов&nbsp;И.И.</td></tr></table>"""
        val e = TextbookCatalogParser.parseList(html).items.single()
        assertEquals("Мир & человек «3»", e.title)
        assertEquals("Иванов И.И.", e.authors)
    }

    @Test
    fun fileNameFromDownloadHeaders() {
        val headers = resource("e-padruchnik-skachivanie-zagolovki.txt")
        val line = headers.lines().first { it.startsWith("Content-Disposition") }
        assertEquals("lit_chtenie_2k_ch1_Voropaeva_rus_2022.pdf", ContentDisposition.fileName(line.substringAfter(':').trim()))
        assertEquals("Хрестоматия (рус).pdf", ContentDisposition.fileName("attachment; filename*=UTF-8''%D0%A5%D1%80%D0%B5%D1%81%D1%82%D0%BE%D0%BC%D0%B0%D1%82%D0%B8%D1%8F%20(%D1%80%D1%83%D1%81).pdf"))
        assertEquals("a b.pdf", ContentDisposition.fileName("attachment; filename=\"../x/a b.pdf\""))
        assertNull(ContentDisposition.fileName("attachment"))
        assertNull(ContentDisposition.fileName(null))
    }

    // ---- ответы портала 07.10.2026 (живые запросы из облака) ----

    @Test
    fun allLanguagesListOfSecondGradeHasFourPages() {
        val p = TextbookCatalogParser.parseList(resource("spisok-2kl-vse.html"))
        assertEquals(10, p.items.size)
        assertEquals(3, p.lastPage) // «1...10 из 34»
    }

    @Test
    fun realEmptyAnswerHasTableAndNoRows() {
        val p = TextbookCatalogParser.parseList(resource("spisok-pusto.html"))
        assertTrue(p.items.isEmpty())
        assertEquals(0, p.lastPage)
    }

    @Test
    fun searchSecondPageKeepsRequestedPageNumber() {
        val p = TextbookCatalogParser.parseList(resource("spisok-poisk-str2.html"), page = 1)
        assertEquals(3, p.items.size)
        assertEquals(1, p.page)
        assertEquals(1, p.lastPage)
        assertTrue(p.items.all { it.title.contains("пособие") })
    }

    @Test
    fun seventhGradeBelarusianListCleansIconsInTitles() {
        val p = TextbookCatalogParser.parseList(resource("spisok-7kl-be.html"))
        assertEquals(10, p.items.size)
        assertTrue(p.items.all { it.grade == 7 && it.teachingLanguage == "Белорусский" })
        assertTrue(p.items.all { it.language == Language.BE })
        assertTrue(p.items.none { it.title.contains("<") || it.title.contains("img") || it.title.contains("title=") })
        assertTrue(p.items.map { it.title }.contains("Інфарматыка: вучэбны дапаможнік"))
    }
}
