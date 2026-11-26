package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.core.Language
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.homework.AnswerMode
import by.semya.domashka.core.homework.IdentifiedTask
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.homework.TaskRecord
import by.semya.domashka.ui.LessonSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class CopyAndHistoryTasksTest {
    @get:Rule
    val main = MainDispatcherRule()

    private fun record(id: String, at: Long) = TaskRecord(
        id, at, Subject.MATH, Language.RU,
        task = IdentifiedTask("№ 1", "Реши.", "", AnswerMode.ORAL_THEN_WRITE, true, ""),
        outcome = TaskOutcome.DONE,
    )

    // критерий 1: «Копировать» у пояснений кладёт их в буфер, по строке на пояснение
    @Test
    fun kopirovat_poyasneniya_vyzyvaet_bufer() {
        val book = Book(
            sampleInfo("g", "Чтение", Language.RU),
            listOf(BookChapter("Г", listOf(BookFragment("Текст.", glossary = listOf("худоба — болезни", "изба — дом"))))),
        )
        val copied = mutableListOf<Pair<String, String>>()
        val vm = ReadingViewModel(
            savedState = SavedStateHandle(mapOf("bookId" to "g", "chapter" to 0, "fragment" to 0)),
            assistant = FakeAssistant(), speechInput = FakeSpeechInput(), speechOutput = FakeSpeechOutput(),
            historyStore = FakeHistory(), settings = FakeSettings(), session = LessonSession(),
            io = main.dispatcher, library = FakeShelf(listOf(book)),
            copier = TextCopier { label, text -> copied += label to text; true },
        )
        assertNull(vm.state.value.copiedText)
        vm.copyGlossary("Пояснения")
        assertEquals(listOf("Пояснения" to "худоба — болезни\nизба — дом"), copied)
        assertEquals("худоба — болезни\nизба — дом", vm.state.value.copiedText)
    }

    // критерий 8: история заданий — новые первыми, вкладка и подробности
    @Test
    fun istoriya_zadaniy_spisok_vkladka_podrobnosti() {
        val history = FakeHistory().apply { tasks += listOf(record("a", 1), record("b", 2)) }
        val vm = HistoryViewModel(history)
        assertEquals(listOf("b", "a"), vm.state.value.tasks.map { it.id })
        vm.showTab(HistoryTab.TASKS)
        vm.openTask("a")
        assertEquals("a", vm.state.value.selectedTask?.id)
        vm.close()
        assertNull(vm.state.value.selectedTask)
    }
}
