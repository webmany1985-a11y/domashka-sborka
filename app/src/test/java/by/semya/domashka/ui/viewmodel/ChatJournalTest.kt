package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.Language
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.ui.LessonSession
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Критерий 8: беседа «Спросить» пишет каждую реплику в журнал. */
class ChatJournalTest {
    @org.junit.Before fun freshConversation() = by.semya.domashka.sphere.Conversation.clear()

    @get:Rule
    val main = MainDispatcherRule()

    private val assistant = FakeAssistant()
    private val input = FakeSpeechInput()
    private val journal = FakeJournal()
    private val settings = FakeSettings(Settings(childName = "Иван", defaultLanguage = Language.RU))

    private fun vm() = ChatViewModel(
        assistant, input, FakeSpeechOutput(), settings, LessonSession(), main.dispatcher,
        journal = journal, clock = { 42L }, newId = { "id-${journal.entries.size}" },
    )

    // реплика ребёнка и ответ помощника - две записи CHAT_TURN по порядку
    @Test
    fun replika_rebenka_i_otvet_pomoshchnika_v_zhurnale() {
        assistant.chatReply = { "Потому что тепло." }
        val vm = vm()
        vm.startListening()
        input.emit(SpeechEvent.Chunk("Почему тает снег?"))
        input.emit(SpeechEvent.Stopped)

        val chat = journal.entries.filter { it.kind == JournalKind.CHAT_TURN }
        assertEquals(2, chat.size)
        assertEquals("Почему тает снег?", chat[0].request)
        assertEquals(JournalWriter.OP_CHAT_CHILD, chat[0].operation)
        assertEquals("Потому что тепло.", chat[1].response)
        assertEquals(JournalWriter.OP_CHAT_ASSISTANT, chat[1].operation)
        assertEquals(42L, chat[0].at)
    }

    // напечатанный вопрос тоже пишется
    @Test
    fun napechatannyy_vopros_tozhe_v_zhurnale() {
        vm().ask("  Что такое дождь?  ")
        assertEquals("Что такое дождь?", journal.entries.first().request)
    }

    // сбой микрофона - запись ERROR
    @Test
    fun sboy_mikrofona_v_zhurnale_kak_oshibka() {
        val vm = vm()
        vm.startListening()
        input.emit(SpeechEvent.Failed("Нет сети для распознавания"))
        val e = journal.entries.single()
        assertEquals(JournalKind.ERROR, e.kind)
        assertEquals("Нет сети для распознавания", e.error)
    }

    // журнал, который бросает, не ломает беседу
    @Test
    fun zhurnal_kotoryy_brosaet_ne_lomaet_besedu() {
        val bad = ChatViewModel(
            assistant, input, FakeSpeechOutput(), settings, LessonSession(), main.dispatcher,
            journal = { throw IllegalStateException("диск полон") },
        )
        bad.ask("Привет")
        assertEquals(2, bad.state.value.turns.size)
    }
}
