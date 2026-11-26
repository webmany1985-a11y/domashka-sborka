package by.semya.domashka.core.book

import by.semya.domashka.core.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BookParserTest {

    private fun checkLesnyeIstorii(book: ParsedBook, format: BookFormat) {
        assertEquals(format, book.format)
        assertEquals("Лесные истории", book.title)
        assertEquals("Анна Ивановна Лесная", book.author)
        assertEquals(Language.RU, book.language)
        // «Часть третья» без своего текста даёт только вложенную главу «Лиса»; сноски (body notes) не глава
        assertEquals(listOf("Ёжик", "Белка", "Лиса"), book.chapters.map { it.title })
        val hedgehog = book.chapters[0].text()
        assertEquals(
            "Утром ёжик вышел из норы. Роса блестела на траве.\n— Куда ты идёшь? — спросила мышка.\n— За грибами, — ответил ёжик.",
            hedgehog,
        )
        assertFalse("ссылка на сноску не должна попасть в текст", hedgehog.contains("[1]"))
        assertFalse(book.chapters.any { it.text().contains("Сноска") })
        val squirrel = book.chapters[1].text()
        assertTrue(squirrel.contains("Кто рано встаёт"))
        assertTrue("стих сохраняет строки", squirrel.contains("Прыг да скок,\nОрех в роток."))
        // Заголовок главы в отрывок не входит
        assertFalse(squirrel.startsWith("Белка"))
        assertEquals(1, book.chapters[0].fragments.size)
        assertEquals("Лиса вышла на опушку и огляделась.", book.chapters[2].text())
    }

    @Test
    fun fb2Utf8() {
        checkLesnyeIstorii(BookParser.parse("lesnye-istorii.fb2", sample("lesnye-istorii.fb2")), BookFormat.FB2)
    }

    @Test
    fun fb2Windows1251ByXmlDeclaration() {
        checkLesnyeIstorii(BookParser.parse("lesnye-istorii-1251.fb2", sample("lesnye-istorii-1251.fb2")), BookFormat.FB2)
    }

    @Test
    fun fb2InZip() {
        checkLesnyeIstorii(BookParser.parse("lesnye-istorii.fb2.zip", sample("lesnye-istorii.fb2.zip")), BookFormat.FB2)
    }

    @Test
    fun fb2WithoutLangTagDetectsBelarusianByLetters() {
        val book = BookParser.parse("vyasely-dzen-be.fb2", sample("vyasely-dzen-be.fb2"))
        assertEquals(Language.BE, book.language)
        assertEquals("Вясёлы дзень", book.title)
        assertEquals("Ніна Вясёлая", book.author)
        assertEquals("Раніца", book.chapters.single().title)
    }

    @Test
    fun txtUtf8SplitsChaptersByHeadingLines() {
        val book = BookParser.parse("zima-utf8.txt", sample("zima-utf8.txt"))
        assertEquals(BookFormat.TXT, book.format)
        assertEquals("zima-utf8", book.title)
        assertEquals(listOf("Глава 1. Утро", "Глава 2. Зима"), book.chapters.map { it.title })
        assertEquals(
            "Мама разбудила Мишу рано. За окном шёл первый снег.\nМиша быстро оделся и выбежал во двор.",
            book.chapters[0].text(),
        )
        assertEquals("Снег лежал на крышах и на деревьях. Миша лепил снеговика до самого обеда.", book.chapters[1].text())
        assertEquals(Language.RU, book.language)
    }

    @Test
    fun txtWindows1251IsDecodedLikeUtf8() {
        val utf = BookParser.parse("zima.txt", sample("zima-utf8.txt"))
        val win = BookParser.parse("zima.txt", sample("zima-1251.txt"))
        assertEquals(utf.chapters, win.chapters)
        assertTrue(win.chapters[0].text().startsWith("Мама разбудила Мишу"))
    }

    @Test
    fun txtWithBomAndSingleNewlinesBecomesParagraphPerLine() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Первая строка.\nВторая строка.".toByteArray()
        val book = BookParser.parse("a.txt", bytes)
        // все строки короткие — похоже на стихи: строки остаются строками
        assertEquals("Первая строка.\nВторая строка.", book.chapters.single().text())
        assertFalse(book.chapters.single().text().contains('﻿'))
    }

    @Test
    fun txtVerseKeepsLinesWithAndWithoutBlankLines() {
        // стих без пустых строк: строки не склеиваются
        val plain = "Белая берёза\nПод моим окном\nПринакрылась снегом,\nТочно серебром."
        assertEquals(plain, BookParser.parse("b.txt", plain.toByteArray()).chapters.single().text())
        // строфы через пустую строку: внутри строфы строки тоже остаются строками
        val stanzas = "Идёт бычок, качается,\nВздыхает на ходу:\n\nОх, доска кончается,\nСейчас я упаду!"
        val text = BookParser.parse("c.txt", stanzas.toByteArray()).chapters.single().text()
        assertTrue(text.contains("Идёт бычок, качается,\nВздыхает на ходу:"))
        assertTrue(text.contains("Ох, доска кончается,\nСейчас я упаду!"))
    }

    private fun checkDomUReki(book: ParsedBook) {
        assertEquals(BookFormat.EPUB, book.format)
        assertEquals("Дом у реки", book.title)
        assertEquals("Пётр Речной", book.author)
        assertEquals(Language.RU, book.language)
        // титульный лист без текста глав отброшен; глава без заголовка названа по оглавлению;
        // h2 внутри файла открывает новую главу
        assertEquals(listOf("Как всё началось", "Лето в доме", "Гости"), book.chapters.map { it.title })
        assertEquals(
            "Дом стоял у самой реки. Каждое утро Таня выходила на крыльцо.\nСтихи:\nТечёт река,\nШумит трава.",
            book.chapters[0].text(),
        )
        assertEquals("Пришло лето, и в доме стало шумно.", book.chapters[1].text())
        assertEquals("Приехали дедушка и бабушка с корзиной ягод.", book.chapters[2].text())
        assertFalse(book.chapters.any { it.text().contains("Служебное название") })
    }

    @Test
    fun epub2WithNcx() = checkDomUReki(BookParser.parse("dom-u-reki-ncx.epub", sample("dom-u-reki-ncx.epub")))

    @Test
    fun epub3WithNav() = checkDomUReki(BookParser.parse("dom-u-reki-nav.epub", sample("dom-u-reki-nav.epub")))

    @Test
    fun docxHeadingsByStyleNameAndOutlineLevel() {
        val book = BookParser.parse("shkolnyj-den.docx", sample("shkolnyj-den.docx"))
        assertEquals(BookFormat.DOCX, book.format)
        assertEquals("Школьный день", book.title)
        assertEquals("Учитель", book.author)
        // Heading1 по имени «heading 1», a3 — «Заголовок 2» из styles.xml, третий — по w:outlineLvl
        assertEquals(listOf("Школьный день", "Перемена", "Дорога домой"), book.chapters.map { it.title })
        assertEquals("Урок начался в восемь часов.\nДети достали учебники и тетради.", book.chapters[0].text())
        assertEquals("На перемене все вышли во двор.", book.chapters[1].text())
        assertEquals("После школы Миша пошёл домой.", book.chapters[2].text())
    }

    @Test
    fun formatDetectionBySniffingZipWithoutExtension() {
        assertEquals(BookFormat.EPUB, BookParser.detectFormat("book", sample("dom-u-reki-ncx.epub")))
        assertEquals(BookFormat.DOCX, BookParser.detectFormat("doc", sample("shkolnyj-den.docx")))
        assertEquals(BookFormat.FB2, BookParser.detectFormat("x.zip", sample("lesnye-istorii.fb2.zip")))
        assertEquals(BookFormat.PDF, BookParser.detectFormat("scan", "%PDF-1.4 ...".toByteArray()))
        assertNull(BookParser.detectFormat("a.exe", byteArrayOf(1, 2, 3)))
    }

    private fun assertRussianFailure(name: String, bytes: ByteArray) {
        try {
            BookParser.parse(name, bytes)
            fail("$name: ожидалось BookFormatException")
        } catch (e: BookFormatException) {
            assertTrue("сообщение по-русски: ${e.message}", e.message!!.any { it in 'а'..'я' || it in 'А'..'Я' })
        }
    }

    @Test
    fun brokenFilesGiveRussianBookFormatException() {
        assertRussianFailure("broken.epub", sample("broken-truncated.epub"))
        assertRussianFailure("not-a-book.fb2", sample("not-a-book.fb2"))
        assertRussianFailure("random.bin", sample("random.bin"))
        assertRussianFailure("empty.txt", ByteArray(0))
        assertRussianFailure("blank.txt", "   \n\n  ".toByteArray())
        assertRussianFailure("fake.docx", "не zip".toByteArray())
        assertRussianFailure("fake.epub", "не zip".toByteArray())
        assertRussianFailure("fake.fb2.zip", "не zip".toByteArray())
    }

    @Test
    fun zipBombIsRejectedNotExpandedIntoMemory() {
        // 70 МБ нулей сжимаются в десятки КБ; предел одного файла — 60 МБ
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("word/document.xml"))
            val chunk = ByteArray(1024 * 1024)
            repeat(70) { z.write(chunk) }
            z.closeEntry()
        }
        assertRussianFailure("bomb.docx", out.toByteArray())
    }

    @Test
    fun allSamplesTogetherKeepWorking() {
        // Правка разбора проверяется на всех образцах сразу
        val names = listOf(
            "lesnye-istorii.fb2", "lesnye-istorii-1251.fb2", "lesnye-istorii.fb2.zip", "vyasely-dzen-be.fb2",
            "zima-utf8.txt", "zima-1251.txt", "dom-u-reki-ncx.epub", "dom-u-reki-nav.epub", "shkolnyj-den.docx",
        )
        for (n in names) {
            val book = BookParser.parse(n, sample(n))
            assertTrue(n, book.chapters.isNotEmpty())
            assertTrue(n, book.chapters.all { c -> c.title.isNotBlank() && c.fragments.all { it.text.isNotBlank() && it.pdfPage == null } })
        }
    }

    @Test
    fun txtWithoutBlankLinesJoinsWrappedLinesAndSplitsByIndent() {
        val text = "Глава 1. Утро\n" +
            "    Мама разбудила Мишу рано утром, когда за окном только начинало светать и\n" +
            "первый снег тихо ложился на крыши домов. Миша долго не хотел вставать с тёплой\n" +
            "кровати, но потом всё же поднялся.\n" +
            "    Он быстро оделся и выбежал во двор, где уже лежал свежий белый снег, а дворник\n" +
            "неторопливо расчищал дорожки лопатой.\n" +
            "Сразу за домом начинался лес.\n" +
            "    - Здравствуй, зима! - крикнул Миша.\n"
        val book = BookParser.parse("zima-wrapped.txt", text.toByteArray())
        assertEquals(listOf("Глава 1. Утро"), book.chapters.map { it.title })
        val paragraphs = book.chapters.single().text().lines()
        assertEquals(4, paragraphs.size)
        assertEquals(
            "Мама разбудила Мишу рано утром, когда за окном только начинало светать и первый снег тихо ложился на крыши домов. " +
                "Миша долго не хотел вставать с тёплой кровати, но потом всё же поднялся.",
            paragraphs[0],
        )
        assertTrue(paragraphs[1].startsWith("Он быстро оделся") && paragraphs[1].endsWith("лопатой."))
        // короткая строка, закончившая предложение, открывает новый абзац
        assertEquals("Сразу за домом начинался лес.", paragraphs[2])
        assertTrue(paragraphs[3].startsWith("- Здравствуй, зима!"))
    }

    @Test
    fun txtShortLineEndingSentenceEndsParagraphWithoutIndent() {
        val long = "Это длинная строка абзаца, которая тянется почти до самого края страницы и продолжается дальше"
        val text = "$long и ещё дальше,\nа здесь заканчивается.\n$long, потом ещё слова,\nи вот конец второго.\n" +
            "$long, потом ещё слова,\nи вот конец третьего."
        val paragraphs = BookParser.parse("a.txt", text.toByteArray()).chapters.single().text().lines()
        assertEquals(3, paragraphs.size)
        assertTrue(paragraphs[0].endsWith("а здесь заканчивается."))
        assertTrue(paragraphs[1].endsWith("и вот конец второго."))
    }

    @Test
    fun fb2BinaryImagesAreStrippedBeforeParsing() {
        val original = sample("lesnye-istorii.fb2")
        val text = String(original, Charsets.UTF_8)
        val bigImage = "A".repeat(3_000_000)
        val withImages = text.replace("</FictionBook>",
            "<binary id=\"cover.jpg\" content-type=\"image/jpeg\">$bigImage</binary>\n<binary id=\"x.png\" content-type=\"image/png\">QUJD</binary></FictionBook>")
            .toByteArray(Charsets.UTF_8)
        assertTrue(withImages.size > 3_000_000)
        val stripped = Fb2Parser.stripBinaries(withImages)
        assertTrue("после вырезания: ${stripped.size}", stripped.size < 3_000)
        assertFalse(String(stripped, Charsets.UTF_8).contains("<binary"))
        // книга та же, что без картинок
        val a = BookParser.parse("a.fb2", withImages)
        val b = BookParser.parse("a.fb2", original)
        assertEquals(b.chapters, a.chapters)
        // нет binary — тот же массив, без копии
        assertTrue(Fb2Parser.stripBinaries(original) === original)
    }

    @Test
    fun fb2BinaryInTheMiddleAndUnclosedBinaryAreHandled() {
        val xml = "<FictionBook><body><section><p>До.</p></section></body><binary id=\"a\">AAAA</binary><body name=\"x\"/></FictionBook>"
        val s = String(Fb2Parser.stripBinaries(xml.toByteArray()), Charsets.UTF_8)
        assertEquals("<FictionBook><body><section><p>До.</p></section></body><body name=\"x\"/></FictionBook>", s)
        val broken = "<FictionBook><body><section><p>Текст.</p></section></body><binary id=\"a\">AAAA".toByteArray()
        assertEquals("<FictionBook><body><section><p>Текст.</p></section></body>", String(Fb2Parser.stripBinaries(broken)))
    }
}
