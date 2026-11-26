package by.semya.domashka.core.homework

import by.semya.domashka.core.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskFlowTest {
    private fun task(mode: AnswerMode = AnswerMode.ORAL_THEN_WRITE, ok: Boolean = true) = IdentifiedTask(
        number = "5", instruction = "Вставь пропущенные буквы", material = "ж_знь, ш_на",
        mode = mode, readCorrectly = ok, reply = "Верно",
    )

    private val start = TaskFlow.start(Subject.RUSSIAN, Language.RU, "Русский язык, 2 класс", "с. 12")
    private val right = OralCheck(true, "Молодец, запиши в тетрадь")
    private fun wrong(n: Int) = OralCheck(false, "Подумай ещё $n")
    private val okNotebook = NotebookCheck(true, "Всё верно", emptyList())
    private val badNotebook = NotebookCheck(false, "Есть ошибка в слове 2", listOf("слово 2"))

    private fun inOral() = TaskFlow.onTaskIdentified(start, task())

    @Test
    fun startWaitsForReading() {
        assertEquals(TaskStep.READ_TASK, start.step)
        assertNull(start.task)
        assertFalse(start.canPostpone)
    }

    @Test
    fun wrongReadingStaysAndCountsAttempts() {
        var s = TaskFlow.onTaskIdentified(start, task(ok = false))
        s = TaskFlow.onTaskIdentified(s, task(ok = false))
        assertEquals(TaskStep.READ_TASK, s.step)
        assertEquals(2, s.readAttempts)
        assertNull(s.task)
        assertNull(TaskFlow.toRecord(s, "x", 1))
        // потом прочитал верно
        s = TaskFlow.onTaskIdentified(s, task())
        assertEquals(TaskStep.ORAL, s.step)
        assertEquals(2, s.readAttempts)
    }

    @Test
    fun oralThenWriteGoesToOral() {
        assertEquals(TaskStep.ORAL, inOral().step)
    }

    @Test
    fun writeOnlySkipsOral() {
        val s = TaskFlow.onTaskIdentified(start, task(AnswerMode.WRITE_ONLY))
        assertEquals(TaskStep.WRITE, s.step)
        assertNull(s.acceptedOral)
        assertTrue(s.oralAnswers.isEmpty())
        // устный ответ в этой ветке не принимается
        assertEquals(s, TaskFlow.onOral(s, "жизнь", right))
        val photo = TaskFlow.onWritten(s)
        assertEquals(TaskStep.PHOTO, photo.step)
        val done = TaskFlow.onNotebook(photo, okNotebook)
        assertEquals(TaskStep.DONE, done.step)
        val rec = TaskFlow.toRecord(done, "w", 5)!!
        assertEquals(TaskOutcome.DONE, rec.outcome)
        assertTrue(rec.oralAnswers.isEmpty())
    }

    @Test
    fun wrongOralStaysWithHintAndAttemptCounter() {
        var s = inOral()
        assertEquals(1, s.nextOralAttempt)
        s = TaskFlow.onOral(s, "а", wrong(1))
        assertEquals(TaskStep.ORAL, s.step)
        assertEquals(listOf("а"), s.oralAnswers)
        assertEquals(listOf("Подумай ещё 1"), s.hints)
        assertEquals(2, s.nextOralAttempt)
        assertFalse(s.stepByStep)
        assertNull(s.acceptedOral)
    }

    @Test
    fun stepByStepAfterThreeWrong() {
        var s = inOral()
        for (i in 1..2) s = TaskFlow.onOral(s, "н$i", wrong(i))
        assertFalse(s.stepByStep)
        s = TaskFlow.onOral(s, "н3", wrong(3))
        assertTrue(s.stepByStep)
        assertEquals(3, s.wrongOralCount)
        assertEquals(TaskStep.ORAL, s.step)
        // попыток без предела: четвёртая верная
        s = TaskFlow.onOral(s, "жизнь", right)
        assertEquals(TaskStep.WRITE, s.step)
        assertEquals("жизнь", s.acceptedOral)
        assertEquals(listOf("н1", "н2", "н3", "жизнь"), s.oralAnswers)
        assertEquals(3, s.hints.size)
    }

    @Test
    fun correctOralGoesToWrite() {
        val s = TaskFlow.onOral(inOral(), "жизнь", right)
        assertEquals(TaskStep.WRITE, s.step)
        assertEquals("жизнь", s.acceptedOral)
        assertTrue(s.hints.isEmpty())
    }

    @Test
    fun eventsOutOfStepAreIgnored() {
        val s = inOral()
        assertEquals(s, TaskFlow.onWritten(s))
        assertEquals(s, TaskFlow.onNotebook(s, okNotebook))
        assertEquals(s, TaskFlow.onFixed(s))
        assertEquals(start, TaskFlow.onOral(start, "а", right))
        assertEquals(start, TaskFlow.onNotebook(start, okNotebook))
        // задание уже найдено — повторная находка не перескакивает шаг
        assertEquals(s, TaskFlow.onTaskIdentified(s, task(AnswerMode.WRITE_ONLY)))
    }

    @Test
    fun notebookMistakesLoopThroughFixToPhotoToDone() {
        var s = TaskFlow.onOral(inOral(), "жизнь", right)
        s = TaskFlow.onWritten(s)
        s = TaskFlow.onNotebook(s, badNotebook)
        assertEquals(TaskStep.FIX, s.step)
        assertEquals(listOf("слово 2"), s.lastMistakes)
        assertTrue(s.lastNotebookFailed)
        s = TaskFlow.onFixed(s)
        assertEquals(TaskStep.PHOTO, s.step)
        s = TaskFlow.onNotebook(s, badNotebook)
        assertEquals(TaskStep.FIX, s.step)
        s = TaskFlow.onFixed(s)
        s = TaskFlow.onNotebook(s, okNotebook)
        assertEquals(TaskStep.DONE, s.step)
        assertTrue(s.lastMistakes.isEmpty())
        assertFalse(s.lastNotebookFailed)
        assertEquals(listOf("Есть ошибка в слове 2", "Есть ошибка в слове 2", "Всё верно"), s.notebookResults)
        assertEquals(TaskOutcome.DONE, TaskFlow.toRecord(s, "a", 1)!!.outcome)
    }

    @Test
    fun leavingAfterMistakesIsDoneWithMistakes() {
        var s = TaskFlow.onWritten(TaskFlow.onOral(inOral(), "жизнь", right))
        s = TaskFlow.onNotebook(s, badNotebook)
        val left = TaskFlow.abandon(s)
        assertEquals(TaskStep.ABANDONED, left.step)
        assertEquals(TaskOutcome.DONE_WITH_MISTAKES, TaskFlow.toRecord(left, "a", 1)!!.outcome)
        // и после повторного фото, но до проверки
        val again = TaskFlow.abandon(TaskFlow.onFixed(s))
        assertEquals(TaskOutcome.DONE_WITH_MISTAKES, TaskFlow.toRecord(again, "a", 1)!!.outcome)
    }

    @Test
    fun postponeFromEveryStepAfterReading() {
        val oral = inOral()
        val write = TaskFlow.onOral(oral, "жизнь", right)
        val photo = TaskFlow.onWritten(write)
        val fix = TaskFlow.onNotebook(photo, badNotebook)
        for (s in listOf(oral, write, photo, fix)) {
            assertTrue(s.canPostpone)
            val p = TaskFlow.postpone(s)
            assertEquals(TaskStep.POSTPONED, p.step)
            assertEquals(TaskOutcome.POSTPONED, TaskFlow.toRecord(p, "p", 1)!!.outcome)
        }
        // до чтения задания откладывать нечего
        assertEquals(start, TaskFlow.postpone(start))
    }

    @Test
    fun abandonWithoutNotebookIsAbandoned() {
        val s = TaskFlow.abandon(TaskFlow.onOral(inOral(), "а", wrong(1)))
        val rec = TaskFlow.toRecord(s, "a", 1)!!
        assertEquals(TaskOutcome.ABANDONED, rec.outcome)
        assertEquals(listOf("а"), rec.oralAnswers)
        assertEquals(listOf("Подумай ещё 1"), rec.hints)
        // до чтения — записывать нечего
        assertNull(TaskFlow.toRecord(TaskFlow.abandon(start), "a", 1))
    }

    @Test
    fun finishedStateDoesNotChange() {
        val done = TaskFlow.onNotebook(TaskFlow.onWritten(TaskFlow.onOral(inOral(), "ж", right)), okNotebook)
        assertEquals(done, TaskFlow.abandon(done))
        assertEquals(done, TaskFlow.postpone(done))
        val postponed = TaskFlow.postpone(inOral())
        assertEquals(postponed, TaskFlow.abandon(postponed))
        assertEquals(postponed, TaskFlow.onOral(postponed, "а", right))
    }

    @Test
    fun recordCarriesContext() {
        var s = TaskFlow.onOral(inOral(), "а", wrong(1))
        s = TaskFlow.onOral(s, "жизнь", right)
        s = TaskFlow.onNotebook(TaskFlow.onWritten(s), okNotebook)
        val rec = TaskFlow.toRecord(s, "id1", 777)!!
        assertEquals("id1", rec.id)
        assertEquals(777L, rec.at)
        assertEquals(Subject.RUSSIAN, rec.subject)
        assertEquals(Language.RU, rec.language)
        assertEquals("Русский язык, 2 класс", rec.bookTitle)
        assertEquals("с. 12", rec.pageLabel)
        assertEquals("5", rec.task.number)
        assertEquals(listOf("а", "жизнь"), rec.oralAnswers)
        assertEquals(listOf("Всё верно"), rec.notebookResults)
    }

    @Test
    fun stateSurvivesSerialization() {
        var s = TaskFlow.onOral(inOral(), "а", wrong(1))
        s = TaskFlow.onOral(s, "жизнь", right)
        s = TaskFlow.onNotebook(TaskFlow.onWritten(s), badNotebook)
        val back = TaskFlow.decode(TaskFlow.encode(s))
        assertNotNull(back)
        assertEquals(s, back)
        assertNull(TaskFlow.decode("{ не json"))
        assertNull(TaskFlow.decode("{\"step\":5}"))
    }
}
