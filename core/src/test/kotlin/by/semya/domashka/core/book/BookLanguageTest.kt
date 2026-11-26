package by.semya.domashka.core.book

import by.semya.domashka.core.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BookLanguageTest {
    private val ru = "Утром ёжик вышел из норы. Роса блестела на траве, и мышка спросила, куда он идёт."
    private val be = "Сёння ў школе будзе ўрок чытання. Дзеці ўважліва слухаюць настаўніцу і чытаюць верш пра вясну."

    @Test
    fun metadata() {
        assertEquals(Language.BE, BookLanguage.fromMetadata("be"))
        assertEquals(Language.BE, BookLanguage.fromMetadata("be-BY"))
        assertEquals(Language.BE, BookLanguage.fromMetadata("bel"))
        assertEquals(Language.RU, BookLanguage.fromMetadata("ru-RU"))
        assertEquals(Language.RU, BookLanguage.fromMetadata(" RU "))
        assertNull(BookLanguage.fromMetadata("en"))
        assertNull(BookLanguage.fromMetadata(null))
        assertNull(BookLanguage.fromMetadata(""))
    }

    @Test
    fun lettersDecideWhenMetadataIsSilent() {
        assertEquals(Language.RU, BookLanguage.detect(null, ru))
        assertEquals(Language.BE, BookLanguage.detect(null, be))
        assertEquals(Language.BE, BookLanguage.detect("en", be))
        assertEquals(Language.RU, BookLanguage.detect("und", ru))
    }

    @Test
    fun metadataWinsOverLetters() {
        assertEquals(Language.RU, BookLanguage.detect("ru", be))
        assertEquals(Language.BE, BookLanguage.detect("be", ru))
    }

    @Test
    fun latinIAndEmptyTextAreRussian() {
        assertEquals(Language.RU, BookLanguage.fromText("This is an English text with i letters"))
        assertEquals(Language.RU, BookLanguage.fromText(""))
    }

    @Test
    fun singleStrayLetterDoesNotMakeRussianBookBelarusian() {
        assertEquals(Language.RU, BookLanguage.fromText(ru + " Київ"))
    }
}
