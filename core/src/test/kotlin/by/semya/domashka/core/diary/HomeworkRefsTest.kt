package by.semya.domashka.core.diary

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeworkRefsTest {
    private fun x(s: String) = HomeworkRefs.extract(s)

    @Test fun pageAndExercise() = assertEquals("34" to "5", x("с. 34 упр. 5"))
    @Test fun pageAndNumbers() = assertEquals("34" to "3, 4", x("стр.34, №3,4"))
    @Test fun pageRange() = assertEquals("12-13" to null, x("прочитать с.12-13"))
    @Test fun belarusian() = assertEquals("20" to "4", x("бач. 20 практ. 4"))
    @Test fun wordNumbers() = assertEquals("34" to null, x("страница тридцать четыре"))
    @Test fun wordsBothRefs() = assertEquals("34" to "5", x("страницу тридцать четыре номер пять"))
    @Test fun complexWordsIgnored() = assertEquals(null to null, x("страница несколько"))
    @Test fun nothing() = assertEquals(null to null, x("выучить правило и стихотворение"))
    @Test fun russianSubjectAbbrevNotPage() = assertEquals(null to "7", x("Рус. яз. упражнение 7"))
    @Test fun fullWords() = assertEquals("120" to "21", x("Страница сто двадцать, упражнение двадцать один"))
}
