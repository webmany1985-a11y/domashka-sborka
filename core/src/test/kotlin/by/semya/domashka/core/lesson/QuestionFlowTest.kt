package by.semya.domashka.core.lesson

import by.semya.domashka.core.ai.AnswerVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuestionFlowTest {
    private val ok = AnswerVerdict(true, "Верно!")
    private val no = AnswerVerdict(false, "Посмотри во втором абзаце")
    private fun flow(vararg q: String) = QuestionFlow.start(q.toList(), QuestionSource.GENERATED)

    @Test
    fun correctFirstTime() {
        val t = QuestionFlow.onAnswer(flow("Кто?", "Где?"), "Мама", ok)
        assertEquals(QuestionStep.Praise("Верно!"), t.step)
        assertEquals(1, t.state.index)
        assertEquals("Где?", t.state.current)
        assertEquals(0, t.state.hintsUsed)
        assertTrue(t.state.currentAnswers.isEmpty())
        val o = t.state.outcomes.single()
        assertEquals(QuestionResult.CORRECT, o.result)
        assertEquals(listOf("Мама"), o.answers)
        assertEquals(0, o.hintsUsed)
        assertEquals("Кто?", o.question)
    }

    @Test
    fun wrongGivesHintsThenCorrectAfterHint() {
        var s = flow("Кто?", "Где?")
        var t = QuestionFlow.onAnswer(s, "Папа", no)
        assertEquals(QuestionStep.Hint("Посмотри во втором абзаце", 1), t.step)
        assertEquals("Кто?", t.state.current)
        assertEquals(1, t.state.hintsUsed)
        s = t.state
        t = QuestionFlow.onAnswer(s, "Не знаю", no)
        assertEquals(2, (t.step as QuestionStep.Hint).number)
        s = t.state
        t = QuestionFlow.onAnswer(s, "Мама", ok)
        assertTrue(t.step is QuestionStep.Praise)
        val o = t.state.outcomes.single()
        assertEquals(QuestionResult.CORRECT_AFTER_HINT, o.result)
        assertEquals(listOf("Папа", "Не знаю", "Мама"), o.answers)
        assertEquals(2, o.hintsUsed)
        assertEquals(0, t.state.hintsUsed)
        assertEquals(1, t.state.index)
    }

    @Test
    fun notMoreThanTwoHintsThenMoveOn() {
        var s = flow("Кто?", "Где?")
        repeat(QuestionFlow.MAX_HINTS) { s = QuestionFlow.onAnswer(s, "нет", no).state }
        val t = QuestionFlow.onAnswer(s, "опять нет", no)
        assertEquals(QuestionStep.MoveOn("Посмотри во втором абзаце"), t.step)
        assertEquals(1, t.state.index)
        assertEquals(0, t.state.hintsUsed)
        val o = t.state.outcomes.single()
        assertEquals(QuestionResult.NOT_ANSWERED, o.result)
        assertEquals(2, o.hintsUsed)
        assertEquals(3, o.answers.size)
    }

    @Test
    fun finishesAfterLastQuestion() {
        var s = flow("Кто?")
        assertFalse(s.finished)
        s = QuestionFlow.onAnswer(s, "Мама", ok).state
        assertTrue(s.finished)
        assertNull(s.current)
        assertEquals(1, s.outcomes.size)
        // лишний ответ после конца ничего не ломает
        val extra = QuestionFlow.onAnswer(s, "ещё", ok)
        assertEquals(s, extra.state)
    }

    @Test
    fun fullLessonOutcomesInOrder() {
        var s = QuestionFlow.start(listOf("1", "2", "3"), QuestionSource.PAGE)
        s = QuestionFlow.onAnswer(s, "a", ok).state
        repeat(3) { s = QuestionFlow.onAnswer(s, "b", no).state }
        s = QuestionFlow.onAnswer(s, "c", no).state.let { it }
        // третий вопрос: 1 подсказка, затем верно
        s = QuestionFlow.onAnswer(s, "d", ok).state
        assertTrue(s.finished)
        assertEquals(
            listOf(QuestionResult.CORRECT, QuestionResult.NOT_ANSWERED, QuestionResult.CORRECT_AFTER_HINT),
            s.outcomes.map { it.result },
        )
        assertEquals(QuestionSource.PAGE, s.source)
    }
}
