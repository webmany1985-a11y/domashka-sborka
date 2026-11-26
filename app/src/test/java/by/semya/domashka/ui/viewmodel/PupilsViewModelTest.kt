package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.core.Language
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.speech.SpeechEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Критерии 3 и 7 в части экранов: профили, переключатель, имя для модели, отметка «проверено» не тому. */
class PupilsViewModelTest {
    @org.junit.Before fun freshConversation() = by.semya.domashka.sphere.Conversation.clear()

    @get:Rule
    val main = MainDispatcherRule()

    private val pupils = FakePupilStore()
    private val secrets = FakePupilSecrets()

    private fun vm() = PupilsViewModel(pupils, secrets, io = main.dispatcher)

    @Test
    fun spisok_pokazyvaet_uchenikov_i_nalichie_parolya() {
        secrets.passwords["1"] = "секрет"
        val s = vm().state.value
        assertEquals(listOf("Иван", "Анна"), s.rows.map { it.pupil.name })
        assertEquals(listOf(true, false), s.rows.map { it.hasPassword })
        assertEquals("1", s.selectedId)
    }

    @Test
    fun dobavit_uchenika_s_imenem_klassom_loginom_i_parolem() {
        val vm = vm()
        vm.startAdd()
        vm.onName("  Ева ")
        vm.onClassName("2 «А»")
        vm.onLogin("eva.login")
        vm.onPassword("pass-1")
        vm.save()
        val s = vm.state.value
        assertNull(s.form)
        val added = s.rows.last()
        assertEquals("Ева", added.pupil.name)
        assertEquals("2 «А»", added.pupil.className)
        assertEquals("eva.login", added.pupil.schoolsLogin)
        assertTrue(added.hasPassword)
        assertEquals("pass-1", secrets.passwords[added.pupil.id])
    }

    @Test
    fun pustoe_imya_ne_sohranyaetsya() {
        val vm = vm()
        vm.startAdd()
        vm.onName("  ")
        vm.save()
        assertNotNull(vm.state.value.form?.error)
        assertEquals(2, vm.state.value.rows.size)
    }

    // пароль на экран не возвращается; пусто — не менять; новый пароль сбрасывает сессию
    @Test
    fun parol_ne_vozvrashchaetsya_i_pustoy_ne_menyaet() {
        secrets.passwords["1"] = "staryy"
        secrets.tokens["1"] = "tok"
        val vm = vm()
        vm.startEdit("1")
        val form = vm.state.value.form!!
        assertEquals("", form.password)
        assertTrue(form.hasSavedPassword)
        vm.onClassName("4 «Б»")
        vm.save()
        assertEquals("staryy", secrets.passwords["1"])
        assertEquals("tok", secrets.tokens["1"])
        assertEquals("4 «Б»", vm.state.value.rows.first().pupil.className)

        vm.startEdit("1")
        vm.onPassword("novyy")
        vm.save()
        assertEquals("novyy", secrets.passwords["1"])
        assertNull(secrets.tokens["1"])
    }

    @Test
    fun ne_udalos_sohranit_parol_forma_ostaetsya() {
        secrets.failSave = true
        val vm = vm()
        vm.startEdit("2")
        vm.onPassword("x")
        vm.save()
        assertNotNull(vm.state.value.form?.error)
    }

    @Test
    fun udalenie_s_podtverzhdeniem_i_posledniego_nelzya() {
        secrets.passwords["2"] = "p"
        val vm = vm()
        vm.askDelete("2")
        assertEquals("2", vm.state.value.confirmDeleteId)
        vm.confirmDelete()
        assertEquals(listOf("1"), vm.state.value.rows.map { it.pupil.id })
        assertNull(secrets.passwords["2"])
        vm.askDelete("1")
        assertNull(vm.state.value.confirmDeleteId)
        assertNotNull(vm.state.value.message)
        assertFalse(vm.state.value.canDelete)
    }

    @Test
    fun vybor_uchenika_perekluchaet_vybrannogo() {
        val vm = vm()
        vm.select("2")
        assertEquals("2", vm.state.value.selectedId)
    }

    // 3: модель обращается по имени выбранного ученика
    @Test
    fun beseda_zovet_rebenka_po_imeni_vybrannogo_uchenika() {
        val assistant = FakeAssistant()
        val input = FakeSpeechInput()
        val settings = FakeSettings(Settings(childName = "Старое"))
        val chat = ChatViewModel(
            assistant, input, FakeSpeechOutput(), settings, by.semya.domashka.ui.LessonSession(), main.dispatcher,
            pupils = pupils,
        )
        chat.ask("Привет")
        pupils.selected.value.let { }
        kotlinx.coroutines.test.runTest { pupils.select("2") }
        chat.ask("А теперь?")
        assertEquals(listOf("Иван", "Анна"), assistant.chatNames)
    }

    // 7 (риск каркаса): ученика переключили во время проверки — отметка уходит тому, чьё задание
    @Test
    fun otmetka_proverennogo_uhodit_tomu_uchenikui_chyo_zadanie() {
        val marks = FakeDiaryStore(listOf(diaryEntry("d1", "2026-10-13", Subject.MATH, "с. 34, упр. 5", page = "34", number = "5")))
        val anna = FakeDiaryStore()
        val textbook = Book(
            sampleInfo("m2", "Математика", Language.RU),
            listOf(BookChapter("Глава", listOf(BookFragment("Текст страницы 34.", pageLabel = "34", questions = listOf("5. Реши пример."))))),
        )
        val input = FakeSpeechInput()
        val vm = HomeworkViewModel(
            SavedStateHandle(mapOf(HomeworkArgs.DIARY_ID to "d1")),
            FakeChecker(), input, FakeSpeechOutput(), FakeHistory(), FakeSettings(), FakeShelf(listOf(textbook)),
            io = main.dispatcher, clock = { 1_000L }, newId = { "id" },
            pupils = pupils,
            diaryOf = { id -> if (id == "1") marks else anna },
        )
        // ребёнок открыл задание Ивана, потом на главной выбрали Анну
        kotlinx.coroutines.test.runTest { pupils.select("2") }
        vm.chooseTextbook()
        vm.chooseBook("m2")
        vm.onPageNumber("34")
        vm.openPage()
        input.run {
            vm.startListening(); emit(SpeechEvent.Chunk("прочитал")); emit(SpeechEvent.Stopped)
            vm.startListening(); emit(SpeechEvent.Chunk("пять")); emit(SpeechEvent.Stopped)
        }
        vm.onWritten()
        vm.onNotebookPhoto { by.semya.domashka.core.ai.PageImage(byteArrayOf(1)) }
        assertEquals(listOf("d1" to true), marks.checkedCalls)
        assertTrue(anna.checkedCalls.isEmpty())
    }
}
