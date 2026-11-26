package by.semya.domashka.ui.viewmodel

import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.ChatTurn
import by.semya.domashka.core.ai.TaskContext
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.ui.LessonSession
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ChatViewModelTest {
    @org.junit.Before fun freshConversation() = by.semya.domashka.sphere.Conversation.clear()

    @get:Rule
    val main = MainDispatcherRule()

    private val assistant = FakeAssistant()
    private val input = FakeSpeechInput()
    private val output = FakeSpeechOutput()
    private val settings = FakeSettings(Settings(childName = "Иван", defaultLanguage = Language.BE))
    private val session = LessonSession()

    private fun vm() = ChatViewModel(assistant, input, output, settings, session, main.dispatcher)

    private fun ChatViewModel.askByVoice(text: String) {
        startListening()
        input.emit(SpeechEvent.Chunk(text))
        input.emit(SpeechEvent.Stopped)
    }

    // вопрос голосом - реплики в ленте, ответ показан и озвучен
    @Test
    fun vopros_golosom_repliki_v_lente_otvet_pokazan_i() {
        assistant.chatReply = { "Это бывает, когда тепло." }
        val vm = vm()
        vm.askByVoice("Почему тает снег?")

        val s = vm.state.value
        assertEquals(
            listOf(
                ChatTurn(ChatTurn.Role.CHILD, "Почему тает снег?"),
                ChatTurn(ChatTurn.Role.ASSISTANT, "Это бывает, когда тепло."),
            ),
            s.turns,
        )
        assertFalse(s.thinking)
        assertFalse(s.listening)
        assertEquals(listOf("Это бывает, когда тепло."), output.spoken)
        // Нет занятия — язык «Спросить» из настроек
        assertEquals(listOf(Language.BE to false), input.starts)
    }

    // в модель уходит вся беседа и пустое задание, если занятия не было
    @Test
    fun v_model_uhodit_vsya_beseda_i_pustoe_zadanie() {
        val vm = vm()
        vm.askByVoice("Первый вопрос")
        vm.askByVoice("Второй вопрос")
        val (history, task) = assistant.chatCalls.last()
        assertEquals(3, history.size)
        assertEquals(ChatTurn.Role.CHILD, history.last().role)
        assertEquals(TaskContext(), task)
    }

    // задание текущего занятия попадает в беседу, язык берётся у занятия
    @Test
    fun zadanie_tekuschego_zanyatiya_popadaet_v_besedu_yazyk_beretsya() {
        val task = TaskContext("Текст урока.", listOf("Вопрос 2?"), Language.RU)
        session.set(task)
        val vm = vm()
        vm.askByVoice("Какой ответ на вопрос 2?")
        assertEquals(task, assistant.chatCalls.single().second)
        assertEquals(Language.RU to false, input.starts.single())
    }

    // ошибка службы - сообщение и повтор того же вопроса
    @Test
    fun oshibka_sluzhby_soobschenie_i_povtor_togo_zhe_voprosa() {
        var fail = true
        assistant.chatReply = {
            if (fail) throw AiException(AiException.Kind.NETWORK, "Нет связи с интернетом")
            "Ответ."
        }
        val vm = vm()
        vm.askByVoice("Вопрос")
        assertEquals(UiText.Raw("Нет связи с интернетом"), vm.state.value.error?.message)
        assertEquals(1, vm.state.value.turns.size)
        assertFalse(vm.state.value.thinking)

        fail = false
        vm.retry()
        assertEquals(2, vm.state.value.turns.size)
        assertEquals(1, vm.state.value.turns.count { it.role == ChatTurn.Role.CHILD })
    }

    // язык без распознавания - сообщение, вопрос можно напечатать
    @Test
    fun yazyk_bez_raspoznavaniya_soobschenie_vopros_mozhno_napechatat() {
        input.support = LanguageSupport.NOT_SUPPORTED
        val vm = vm()
        vm.startListening()
        assertEquals(UiText.Res(R.string.chat_not_supported_be), vm.state.value.notice)
        assertTrue(input.starts.isEmpty())

        vm.ask("  Что такое сказка?  ")
        assertEquals("Что такое сказка?", vm.state.value.turns.first().text)
    }

    // не расслышал - подсказка, в модель ничего не уходит
    @Test
    fun ne_rasslyshal_podskazka_v_model_nichego_ne_uhodit() {
        val vm = vm()
        vm.startListening()
        input.emit(SpeechEvent.Stopped)
        assertEquals(UiText.Res(R.string.answer_not_heard), vm.state.value.notice)
        assertTrue(assistant.chatCalls.isEmpty())
    }

    // кнопка Тише обрывает озвучку
    @Test
    fun knopka_tishe_obryvaet_ozvuchku() {
        val vm = vm()
        vm.stopSpeaking()
        assertTrue(output.stops > 0)
        assertFalse(vm.state.value.speaking)
    }

    // нет голоса - ответ только на экране с объяснением
    @Test
    fun net_golosa_otvet_tolko_na_ekrane_s_obyasneniem() {
        output.support = LanguageSupport.NOT_SUPPORTED
        val vm = vm()
        vm.askByVoice("Вопрос")
        assertEquals(2, vm.state.value.turns.size)
        assertEquals(UiText.Res(R.string.voice_not_supported_be), vm.state.value.voiceNotice)
        assertTrue(output.spoken.isEmpty())
    }

    // Телефон говорит «язык не поддерживается», а служба может уметь: можно попробовать всё равно
    @Test
    fun chat_try_anyway_starts_microphone_and_failure_gives_final_message() {
        input.support = LanguageSupport.NOT_SUPPORTED
        val vm = vm()
        vm.startListening()
        assertTrue(vm.state.value.canTryAnyway)
        assertTrue(input.starts.isEmpty())

        vm.startListeningAnyway()
        assertEquals(1, input.starts.size)
        assertFalse(vm.state.value.canTryAnyway)

        input.emit(SpeechEvent.Failed("Язык не поддерживается"))
        assertEquals(UiText.Res(R.string.chat_not_supported_be), vm.state.value.notice)
        assertFalse(vm.state.value.listening)
    }
}
