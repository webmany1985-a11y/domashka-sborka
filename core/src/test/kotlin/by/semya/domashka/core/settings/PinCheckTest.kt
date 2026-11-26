package by.semya.domashka.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinCheckTest {
    @Test
    fun rightPinMatchesWrongDoesNot() {
        val salt = PinCheck.newSalt()
        val hash = PinCheck.hash("1234", salt)
        assertTrue(PinCheck.matches("1234", salt, hash))
        assertFalse(PinCheck.matches("1235", salt, hash))
        assertFalse(PinCheck.matches("", salt, hash))
    }

    @Test
    fun hashIsStableAndDependsOnSalt() {
        assertEquals(PinCheck.hash("0000", "a"), PinCheck.hash("0000", "a"))
        assertNotEquals(PinCheck.hash("0000", "a"), PinCheck.hash("0000", "b"))
        assertFalse(PinCheck.hash("1234", "a").contains("1234"))
        assertEquals(64, PinCheck.hash("1234", "a").length)
    }

    @Test
    fun saltsAreDifferent() {
        assertNotEquals(PinCheck.newSalt(), PinCheck.newSalt())
    }

    @Test
    fun garbageHashDoesNotMatch() {
        assertFalse(PinCheck.matches("1234", "s", "not-a-hash"))
    }
}
