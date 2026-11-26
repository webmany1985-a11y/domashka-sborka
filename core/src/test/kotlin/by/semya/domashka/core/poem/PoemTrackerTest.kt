package by.semya.domashka.core.poem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Сборка 75: «Стихотворение наизусть» — сверка по словам, правка, «начал сначала», подсказка после паузы.
class PoemTrackerTest {
    private val poem = """
        Уж небо осенью дышало,
        Уж реже солнышко блистало,
        Короче становился день,
        Лесов таинственная сень
        С печальным шумом обнажалась.
    """.trimIndent()

    private fun tracker(rules: PoemRules = PoemRules()) = PoemTracker(poem, startedAt = 0, rules = rules)

    @Test
    fun `default thresholds`() {
        val r = PoemRules()
        assertEquals(8_000, r.hintAfterMs)
        assertEquals(2, r.restartWords)
        assertEquals(3, r.restartMinProgress)
    }

    @Test
    fun `whole poem told correctly in several sessions finishes without mistakes`() {
        val t = tracker()
        assertEquals(18, t.words.size)
        t.onFinal("уж небо осенью дышало", 1000)
        t.onFinal("Уж реже солнышко блистало короче становился день", 5000)
        val e = t.onFinal("лесов таинственная сень с печальным шумом обнажалась", 9000)
        assertTrue(t.finished)
        assertEquals(PoemEvent.Finished(0, 0, 0), e.last())
        assertEquals(0, t.mistakes)
    }

    @Test
    fun `endings and recognition slips are tolerated, short dropped words are not mistakes`() {
        val t = tracker()
        // «осенней» вместо «осенью», «дышала», распознаватель потерял «уж»
        val e = t.onFinal("уж небо осенней дышала реже солнышко блестало", 1000)
        assertTrue(e.all { it is PoemEvent.Correct })
        assertEquals(8, t.position)
        assertEquals(0, t.mistakes)
    }

    @Test
    fun `wrong word is corrected and listening continues from the next word`() {
        val t = tracker()
        t.onFinal("уж небо осенью", 1000)
        val e = t.onFinal("пахло", 2000)
        assertEquals(listOf(PoemEvent.Wrong(3, "пахло", "дышало")), e)
        assertEquals(4, t.position)
        // Повторил правильное слово за телефоном — не ошибка, дальше по тексту
        val next = t.onFinal("дышало уж реже", 4000)
        assertTrue(next.all { it is PoemEvent.Correct })
        assertEquals(6, t.position)
        assertEquals(1, t.mistakes)
        assertTrue(3 in t.flagged)
    }

    @Test
    fun `skipped long word is named, the rest goes on`() {
        val t = tracker()
        t.onFinal("уж небо осенью дышало уж реже", 1000)
        val e = t.onFinal("блистало короче", 2000)
        assertEquals(PoemEvent.Skipped(6, "солнышко"), e[0])
        assertEquals(PoemEvent.Correct(8), e[1])
        assertEquals(1, t.mistakes)
    }

    @Test
    fun `starting over resets progress and keeps listening`() {
        val t = tracker()
        t.onFinal("уж небо осенью дышало уж реже солнышко", 1000)
        assertEquals(7, t.position)
        assertTrue(t.onFinal("уж", 2000).isEmpty()) // ждём второе слово: «уж» есть и дальше
        val e = t.onFinal("небо", 2500)
        assertEquals(listOf(PoemEvent.Restarted), e)
        assertEquals(2, t.position)
        assertEquals(1, t.restarts)
        t.onFinal("осенью дышало", 3000)
        assertEquals(4, t.position)
    }

    @Test
    fun `first poem word not followed by the second is a mistake at old place`() {
        val t = tracker()
        t.onFinal("уж небо осенью дышало уж реже солнышко", 1000)
        val e = t.onFinal("уж короче", 2000)
        assertEquals(PoemEvent.Wrong(7, "уж", "блистало"), e[0])
        assertEquals(PoemEvent.Correct(8), e[1])
    }

    @Test
    fun `restart threshold is configurable`() {
        val t = tracker(PoemRules(restartWords = 3))
        t.onFinal("уж небо осенью дышало уж реже солнышко", 1000)
        assertTrue(t.onFinal("уж небо", 2000).isEmpty())
        assertEquals(listOf(PoemEvent.Restarted), t.onFinal("осенью", 2500))
        assertEquals(3, t.position)
    }

    @Test
    fun `pause gives hint of next word after 8 s, then two words, not earlier`() {
        val t = tracker()
        t.onFinal("уж небо осенью", 1000)
        assertNull(t.tick(8_900))
        assertEquals(PoemEvent.Hint(3, "дышало"), t.tick(9_000))
        assertNull(t.tick(12_000))
        // Телефон говорил подсказку 2 с — пауза отсчитывается после речи
        t.touch(11_000)
        assertNull(t.tick(18_900))
        assertEquals(PoemEvent.Hint(3, "дышало, Уж".replace(",", "")), t.tick(19_000))
        assertEquals(2, t.hints)
        assertEquals(3, t.position) // подсказка не двигает место: слово должен сказать он
    }

    @Test
    fun `partial text uses only settled words, final adds the rest once`() {
        val t = tracker()
        assertTrue(t.onPartial("уж", 500).isEmpty())
        assertEquals(1, t.onPartial("уж небо", 800).size) // «уж» устоялось
        assertEquals(1, t.position)
        assertEquals(2, t.onPartial("уж небо осенью", 1200).size.let { t.position })
        t.onFinal("уж небо осенью дышало", 1500)
        assertEquals(4, t.position)
        // Новый сеанс начинается с пустого текста
        t.onPartial("уж реже", 3000)
        assertEquals(5, t.position)
        t.newSession()
        t.onFinal("реже солнышко", 4000)
        assertEquals(7, t.position)
    }

    @Test
    fun `fillers and stutter are ignored`() {
        val t = tracker()
        val e = t.onFinal("уж э небо небо мм осенью", 1000)
        assertTrue(e.all { it is PoemEvent.Correct })
        assertEquals(3, t.position)
        assertEquals(0, t.mistakes)
    }

    @Test
    fun `word matching rules`() {
        assertTrue(PoemWords.same("лесом", "лесов"))
        assertTrue(PoemWords.same("таинственный", "таинственная"))
        assertTrue(PoemWords.same("блестало", "блистало"))
        assertTrue(PoemWords.same("ёлка", "елка"))
        assertTrue(PoemWords.same("лес", "лес"))
        assertFalse(PoemWords.same("лес", "лис"))
        assertFalse(PoemWords.same("пахло", "дышало"))
        assertFalse(PoemWords.same("день", "сень"))
        // Беларуская: ў/у, і/и в распознанном тексте
        assertTrue(PoemWords.same("вусны", "вўсны"))
        assertEquals(listOf("кто-то".replace("-", ""), "пйдзем"), PoemWords.normalizeAll("Кто-то, пйдзем!"))
    }
}
