package by.semya.domashka.core.book

import by.semya.domashka.core.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BookCodecTest {
    private val info = BookInfo("id-1", "Лесные истории", "Анна Лесная", BookFormat.PDF, Language.BE, 42L, 2, 1, 3)
    private val chapters = listOf(
        BookChapter("Ёжик", listOf(BookFragment("Текст «с кавычками»\nи переносом"), BookFragment("", pdfPage = 4))),
        BookChapter("Белка", listOf(BookFragment("Ещё"))),
    )

    @Test
    fun roundTrip() {
        assertEquals(info, BookCodec.decodeInfo(BookCodec.encodeInfo(info)))
        assertEquals(chapters, BookCodec.decodeChapters(BookCodec.encodeChapters(chapters)))
    }

    @Test
    fun versionAtRootAndUnknownFieldsIgnored() {
        assertTrue(BookCodec.encodeInfo(info).startsWith("""{"version":1,"info":"""))
        val text = """{"version":3,"новое":1,"info":{"id":"a","title":"T","format":"TXT","language":"RU","addedAt":1,"chapterCount":1,"x":2}}"""
        assertEquals("T", BookCodec.decodeInfo(text).title)
    }

    @Test
    fun brokenFilesGiveBookFormatException() {
        for (bad in listOf("", "{не json", """{"version":1}""")) {
            try { BookCodec.decodeInfo(bad); fail("info: «$bad»") } catch (e: BookFormatException) { }
            try { BookCodec.decodeChapters(bad); fail("chapters: «$bad»") } catch (e: BookFormatException) { }
        }
    }
}
