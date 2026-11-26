package by.semya.domashka.core.sphere

import by.semya.domashka.core.sphere.SphereTalk.Decision
import by.semya.domashka.core.sphere.SphereTalk.Phase
import by.semya.domashka.core.sphere.SphereTalk.TapAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SphereTalkTest {
    @Test fun phraseEndsAfterFourSecondsOfSilence() {
        // Иван говорит медленно: пауза 3,9 с посреди фразы не обрывает
        assertEquals(Decision.Wait, SphereTalk.tick(now = 10_000, windowStartedAt = 0, heardAt = 6_100, text = "сколько будет", retriesLeft = 1))
        assertEquals(Decision.Send("сколько будет семь на восемь"),
            SphereTalk.tick(now = 14_000, windowStartedAt = 0, heardAt = 10_000, text = " сколько будет семь на восемь ", retriesLeft = 1))
        // очень длинная фраза отправляется по пределу
        assertEquals(Decision.Send("а"), SphereTalk.tick(now = 40_000, windowStartedAt = 0, heardAt = 39_000, text = "а", retriesLeft = 0))
    }

    @Test fun silenceGivesOneQuietRetryThenSleep() {
        assertEquals(Decision.Wait, SphereTalk.tick(7_999, 0, null, "", 1))
        assertEquals(Decision.Retry, SphereTalk.tick(8_000, 0, null, "", 1))
        assertEquals(Decision.Sleep, SphereTalk.tick(8_000, 0, null, "", 0))
    }

    @Test fun tapByPhase() {
        assertEquals(TapAction.START, SphereTalk.tap(Phase.IDLE, ""))
        assertEquals(TapAction.STOP_SPEAKING, SphereTalk.tap(Phase.SPEAK, ""))
        assertEquals(TapAction.SEND_NOW, SphereTalk.tap(Phase.LISTEN, "привет"))
        assertEquals(TapAction.CANCEL, SphereTalk.tap(Phase.LISTEN, " "))
        assertEquals(TapAction.IGNORE, SphereTalk.tap(Phase.THINK, ""))
        assertTrue(SphereTalk.rules("Иван", 2).contains("Иван, он учится в 2 классе"))
    }
}
