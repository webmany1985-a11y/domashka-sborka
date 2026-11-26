package by.semya.domashka

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryRecorderTest {
    @Test
    fun alarmOnlyWhenMuchMemory() {
        val small = "1000\n1.5 с; всего 150 МБ; Java 20; натив 10; экран home\n3.0 с; всего 160 МБ; Java 21; натив 11; экран home"
        assertNull(MemoryRecorder.alarm(small))
        val big = "1000\n1.5 с; всего 300 МБ; Java 20; натив 10; экран home\n3.0 с; всего 980 МБ; Java 21; натив 800; экран diary"
        val (at, text) = MemoryRecorder.alarm(big)!!
        assertEquals(1000L, at)
        assertTrue(text, text.startsWith("Перед закрытием занято до 980 МБ"))
        assertTrue(text.contains("экран diary"))
    }

    @Test
    fun brokenFileIsIgnored() {
        assertNull(MemoryRecorder.alarm(""))
        assertNull(MemoryRecorder.alarm("мусор"))
    }
}
