package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.ai.PoemText
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.reading.ListeningPolicy
import by.semya.domashka.speech.SpeechEvent
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Сборка 75: «Стихотворение наизусть» — правка голосом, подсказка, перезапуск слушания без потери места. */
class PoemViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val poem = "Уж небо осенью дышало,\nУж реже солнышко блистало,\nКороче становился день."
    private val speech = FakeSpeechInput().apply { stopEmitsStopped = true }
    private val said = mutableListOf<String>()
    private var now = 0L
    private val asked = mutableListOf<Triple<String, String?, Boolean>>()
    private var finder: () -> PoemText = { PoemText("А. Пушкин", poem) }

    private fun vm(page: FoundTaskPage? = FoundTaskPage("lit", 30, "А. Пушкин. Уж небо осенью дышало… Вопросы к тексту.", null)) = PoemViewModel(
        savedState = SavedStateHandle(mapOf(DiaryCheckViewModel.ARG_DIARY_ID to "e1")),
        loadEntry = { diaryEntry("e1", "2026-11-13", subject = Subject.READING, text = "с. 30, наизусть").copy(subjectName = "Литературное чтение") },
        findPage = { page },
        pageImage = { _, _ -> PageImage(ByteArray(5)) },
        findPoem = { task, _, text, image -> asked += Triple(task, text, image != null); finder() },
        speechInput = speech,
        speak = { t, _ -> said += t },
        clock = { now },
        io = UnconfinedTestDispatcher(main.dispatcher.scheduler),
        tickMs = 0,
    )

    @Test
    fun `poem text comes from textbook page of the diary task`() {
        val v = vm()
        val s = v.state.value
        assertEquals(PoemStage.READY, s.stage)
        assertEquals("с. 30, наизусть", asked[0].first)
        assertTrue(asked[0].second!!.contains("Пушкин"))
        assertEquals(3, s.lines.size)
        assertEquals(11, s.lines.sumOf { it.words.size })
    }

    @Test
    fun `no page found asks for photo, photo is used`() {
        val v = vm(page = null)
        assertEquals(PoemStage.NEED_PHOTO, v.state.value.stage)
        v.onPagePhoto { PageImage(ByteArray(10)) }
        assertEquals(PoemStage.READY, v.state.value.stage)
        assertTrue(asked.last().third)
    }

    @Test
    fun `no poem on page shows message and offers photo`() {
        finder = { throw AiException(AiException.Kind.BAD_REQUEST, "На странице не нашлось стихотворения.") }
        val v = vm()
        assertEquals(PoemStage.NEED_PHOTO, v.state.value.stage)
        assertTrue(v.state.value.error!!.contains("не нашлось"))
    }

    @Test
    fun `wrong word pauses listening, says the right one, listening resumes from same place`() {
        val v = vm()
        v.start()
        assertEquals(1, speech.starts.size)
        assertTrue(speech.starts[0].second) // непрерывное слушание
        speech.emit(SpeechEvent.Chunk("уж небо осенью пахло"))
        // остановились, сказали, слушаем снова
        assertEquals(1, speech.stops)
        assertEquals(listOf("Правильно — дышало"), said)
        assertEquals(2, speech.starts.size)
        val s = v.state.value
        assertEquals(4, s.position)
        assertEquals(1, s.mistakes)
        assertTrue(3 in s.flagged)
        assertEquals(PoemStage.LISTENING, s.stage)
        // продолжает с того же места
        speech.emit(SpeechEvent.Chunk("уж реже солнышко"))
        assertEquals(7, v.state.value.position)
    }

    @Test
    fun `pause gives hint after 8 seconds, recognizer pauses on silence are not the end`() {
        val v = vm()
        v.start()
        speech.emit(SpeechEvent.Chunk("уж небо"))
        // распознаватель сам закончил сеанс на паузе — перезапуск, место то же
        speech.emit(SpeechEvent.Stopped)
        assertEquals(2, speech.starts.size)
        now = 7_000
        v.checkPause()
        assertTrue(said.isEmpty())
        now = 8_000
        v.checkPause()
        assertEquals(listOf("Подсказка: осенью"), said)
        assertEquals(2, v.state.value.position)
        // долгая тишина — слушание не обрывается
        speech.emit(SpeechEvent.Failed(ListeningPolicy.MSG_GAVE_UP))
        assertEquals(PoemStage.LISTENING, v.state.value.stage)
    }

    @Test
    fun `starting over resets progress without voice`() {
        val v = vm()
        v.start()
        speech.emit(SpeechEvent.Chunk("уж небо осенью дышало уж реже"))
        assertEquals(6, v.state.value.position)
        speech.emit(SpeechEvent.Chunk("уж небо"))
        assertEquals(2, v.state.value.position)
        assertEquals("Начал сначала — слушаю", v.state.value.prompt)
        assertTrue(said.isEmpty())
    }

    @Test
    fun `whole poem finishes with praise, listening stops`() {
        val v = vm()
        v.start()
        speech.emit(SpeechEvent.Chunk("уж небо осенью дышало уж реже солнышко блистало короче становился день"))
        val s = v.state.value
        assertEquals(PoemStage.DONE, s.stage)
        assertEquals("Молодец! Стихотворение рассказано без ошибок.", s.result)
        assertEquals(listOf("Молодец! Стихотворение рассказано без ошибок."), said)
        assertEquals(1, speech.starts.size)
        // «Ещё раз» — заново
        v.start()
        assertEquals(PoemStage.LISTENING, v.state.value.stage)
        assertEquals(0, v.state.value.position)
    }

    @Test
    fun `stop keeps place and does not restart`() {
        val v = vm()
        v.start()
        speech.emit(SpeechEvent.Chunk("уж небо"))
        v.stop()
        assertEquals(PoemStage.READY, v.state.value.stage)
        assertEquals(1, speech.starts.size)
        assertNull(v.state.value.result)
        assertFalse(v.state.value.speaking)
    }
}
