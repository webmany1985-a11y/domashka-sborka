package by.semya.domashka.core.reading

import by.semya.domashka.core.reading.ListeningAction.Fail
import by.semya.domashka.core.reading.ListeningAction.Finish
import by.semya.domashka.core.reading.ListeningAction.Restart
import by.semya.domashka.core.reading.RecognizerStop.Error
import by.semya.domashka.core.reading.RecognizerStop.Results
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ListeningPolicyTest {
    private fun stop(s: RecognizerStop, byUser: Boolean = false, silent: Int = 0) =
        ListeningPolicy.onStop(s, byUser, silent)

    @Test
    fun pauseAfterSpeechRestartsNotEnds() {
        assertEquals(Restart, stop(Results("мама мыла раму")))
    }

    @Test
    fun userStopFinishes() {
        assertEquals(Finish(), stop(Results("мама"), byUser = true))
        assertEquals(Finish(), stop(Error(ListeningPolicy.ERROR_SPEECH_TIMEOUT), byUser = true))
        assertEquals(Finish(), stop(Error(ListeningPolicy.ERROR_NO_MATCH), byUser = true))
        assertEquals(Finish(), stop(Results(""), byUser = true))
    }

    @Test
    fun silenceRestartsThenGivesUp() {
        val timeout = Error(ListeningPolicy.ERROR_SPEECH_TIMEOUT)
        assertEquals(Restart, stop(timeout, silent = 0))
        assertEquals(Restart, stop(Error(ListeningPolicy.ERROR_NO_MATCH), silent = 2))
        assertEquals(Restart, stop(Results("  "), silent = 1))
        val last = stop(timeout, silent = ListeningPolicy.MAX_SILENT_RESTARTS - 1)
        assertTrue(last is Finish && last.message != null)
    }

    @Test
    fun longReadingWithManyPausesIsNotCut() {
        // каждая пауза даёт Results, счётчик тишины у обёртки сбрасывается: ни одна не обрывает чтение
        repeat(50) { assertEquals(Restart, stop(Results("слово"), silent = 0)) }
    }

    @Test
    fun networkErrors() {
        for (code in listOf(
            ListeningPolicy.ERROR_NETWORK, ListeningPolicy.ERROR_NETWORK_TIMEOUT,
            ListeningPolicy.ERROR_SERVER, ListeningPolicy.ERROR_SERVER_DISCONNECTED,
        )) {
            assertEquals(Fail(ListeningPolicy.MSG_NO_NETWORK), stop(Error(code)))
            assertEquals(Fail(ListeningPolicy.MSG_NO_NETWORK), stop(Error(code), byUser = true))
        }
        assertTrue(ListeningPolicy.MSG_NO_NETWORK.contains("интернета"))
    }

    @Test
    fun permissionAndLanguage() {
        assertEquals(Fail(ListeningPolicy.MSG_NO_MIC_ACCESS), stop(Error(ListeningPolicy.ERROR_INSUFFICIENT_PERMISSIONS)))
        assertEquals(Fail(ListeningPolicy.MSG_LANGUAGE), stop(Error(ListeningPolicy.ERROR_LANGUAGE_NOT_SUPPORTED)))
        assertEquals(Fail(ListeningPolicy.MSG_LANGUAGE), stop(Error(ListeningPolicy.ERROR_LANGUAGE_UNAVAILABLE)))
    }

    @Test
    fun busyAndClientRecreateWithoutCountingSilence() {
        for (code in listOf(ListeningPolicy.ERROR_RECOGNIZER_BUSY, ListeningPolicy.ERROR_CLIENT)) {
            // даже при почти исчерпанном счётчике тишины это не «ребёнок ушёл»
            assertEquals(ListeningAction.Recreate, stop(Error(code), silent = ListeningPolicy.MAX_SILENT_RESTARTS - 1))
            assertEquals(ListeningAction.Recreate, ListeningPolicy.onStop(Error(code), false, 0, 3))
            val last = ListeningPolicy.onStop(Error(code), false, 0, ListeningPolicy.MAX_RECOGNIZER_FAULTS - 1)
            assertEquals(Fail(ListeningPolicy.MSG_RECOGNIZER_FAULT), last)
            assertEquals(Finish(), stop(Error(code), byUser = true))
        }
    }

    @Test
    fun audioAndUnknownFail() {
        assertEquals(Fail(ListeningPolicy.MSG_AUDIO), stop(Error(ListeningPolicy.ERROR_AUDIO)))
        assertTrue(stop(Error(99)) is Fail)
    }
}
