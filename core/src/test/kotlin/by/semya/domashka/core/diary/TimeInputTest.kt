package by.semya.domashka.core.diary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimeInputTest {
    @Test fun `двоеточие ставится само по мере набора`() {
        assertEquals("1", TimeInput.typing("1"))
        assertEquals("14", TimeInput.typing("14"))
        assertEquals("143", TimeInput.typing("143"))
        assertEquals("14:30", TimeInput.typing("1430"))
        assertEquals("08:30", TimeInput.typing("0830"))
        assertEquals("8:30", TimeInput.typing("830"))
        assertEquals("14:30", TimeInput.typing("14305")) // лишняя цифра не дописывается
    }

    @Test fun `стирание и набор поверх подставленного двоеточия`() {
        assertEquals("14:3", TimeInput.typing("14:3"))
        assertEquals("14:", TimeInput.typing("14:"))
        assertEquals("143", TimeInput.typing("143")) // стёрли «0» из «14:30», двоеточие стёрли — набирают заново
    }

    @Test fun `точка запятая пробел дефис вместо двоеточия`() {
        assertEquals("8:30", TimeInput.typing("8.30"))
        assertEquals("8:30", TimeInput.typing("8,30"))
        assertEquals("8:30", TimeInput.typing("8 30"))
        assertEquals("8:30", TimeInput.typing("8-30"))
        assertEquals("", TimeInput.typing("."))
    }

    @Test fun `разбор в ЧЧ ММ`() {
        assertEquals("08:30", TimeInput.normalize("830"))
        assertEquals("08:30", TimeInput.normalize("0830"))
        assertEquals("08:30", TimeInput.normalize("8:30"))
        assertEquals("14:30", TimeInput.normalize("1430"))
        assertEquals("14:00", TimeInput.normalize("14"))
        assertEquals("09:00", TimeInput.normalize("9"))
        assertEquals("01:30", TimeInput.normalize("130"))
        assertEquals("14:30", TimeInput.normalize(" 14:30 "))
    }

    @Test fun `не время`() {
        assertNull(TimeInput.normalize(""))
        assertNull(TimeInput.normalize(null))
        assertNull(TimeInput.normalize("2530"))
        assertNull(TimeInput.normalize("1490"))
        assertNull(TimeInput.normalize("14:3"))
        assertNull(TimeInput.normalize("abc"))
    }

    @Test fun `время дня урока принимает набор без двоеточия`() {
        assertEquals(java.time.LocalTime.of(8, 30), DayLessons.time("830"))
        assertEquals(java.time.LocalTime.of(14, 30), DayLessons.time("14:30"))
        assertNull(DayLessons.checkTimes("1430", "1515"))
    }
}
