package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.R
import by.semya.domashka.core.lesson.QuestionSource
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.ui.LessonSession
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Критерии 3, 5 (экранная часть) и пункт 4 задачи: страницы учебника, вопросы учебника, ударения. */
class TextbookPagesViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val shelf = FakeShelf(listOf(textbook()))
    private val journal = FakeJournal()
    private val assistant = FakeAssistant()

    private fun book() = BookViewModel("t1", shelf, journal, io = main.dispatcher, clock = { 1L })

    private fun savedFor(target: ReadTarget) = SavedStateHandle(
        mapOf(
            "bookId" to "t1",
            "chapter" to target.chapter,
            "fragment" to target.fragment,
            "lastChapter" to target.lastChapter,
            "lastFragment" to target.lastFragment,
        ),
    )

    private fun reading(target: ReadTarget, saved: SavedStateHandle = savedFor(target)): ReadingViewModel {
        return ReadingViewModel(
            savedState = saved,
            assistant = assistant,
            speechInput = FakeSpeechInput(),
            speechOutput = FakeSpeechOutput(),
            historyStore = FakeHistory(),
            settings = FakeSettings(Settings(childName = "Иван")),
            session = LessonSession(),
            io = main.dispatcher,
            library = shelf,
            journal = journal,
            clock = { 1L },
        )
    }

    private fun BookViewModel.go(from: String, to: String = ""): ReadTarget? {
        onPageFrom(from)
        onPageTo(to)
        return resolvePages()
    }

    // у учебника есть печатные страницы, у обычной книги — нет
    @Test
    fun stranitsy_est_tolko_u_uchebnika() {
        assertTrue(book().state.value.hasPages)
        shelf.books += sampleBook("b2")
        val other = BookViewModel("b2", shelf, journal, io = main.dispatcher, clock = { 1L })
        assertEquals(false, other.state.value.hasPages)
    }

    // открытие учебника — запись в журнале
    @Test
    fun otkrytie_uchebnika_pishetsya_v_zhurnal() {
        book()
        assertTrue(journal.entries.any { it.kind == JournalKind.LESSON_EVENT && it.operation == JournalWriter.OP_TEXTBOOK_OPENED })
    }

    // переход по номеру: одна страница — один отрывок
    @Test
    fun perehod_po_nomeru_odna_stranitsa() {
        assertEquals(ReadTarget(0, 0), book().go("12"))
        assertEquals(ReadTarget(0, 3), book().go("14"))
    }

    // «с 12 по 13»: от первого отрывка 12-й до последнего отрывка 13-й
    @Test
    fun perehod_po_nomeru_neskolko_stranits() {
        assertEquals(ReadTarget(0, 0, 0, 2), book().go("12", "13"))
        // через границу главы
        assertEquals(ReadTarget(0, 3, 1, 0), book().go("14", "15"))
    }

    // поле номера принимает только цифры
    @Test
    fun pole_nomera_tolko_cifry() {
        val vm = book()
        vm.onPageFrom("1a2 ")
        assertEquals("12", vm.state.value.pageFrom)
    }

    // нет такой страницы / пустой ввод / обратный порядок — текст ошибки, перехода нет
    @Test
    fun oshibki_perehoda_po_nomeru() {
        val vm = book()
        assertNull(vm.go("99"))
        assertEquals(UiText.Res(R.string.book_page_missing, listOf(99)), vm.state.value.pageError)
        assertNull(vm.go("12", "21"))
        assertEquals(UiText.Res(R.string.book_page_missing, listOf(21)), vm.state.value.pageError)
        assertNull(vm.go(""))
        assertEquals(UiText.Res(R.string.book_page_enter_number), vm.state.value.pageError)
        assertNull(vm.go("14", "12"))
        assertEquals(UiText.Res(R.string.book_page_order), vm.state.value.pageError)
        // правка поля убирает ошибку
        vm.onPageFrom("12")
        assertNull(vm.state.value.pageError)
    }

    // одна страница на чтение: текст, вопросы учебника вместо модели, ударение цело
    @Test
    fun odna_stranitsa_tekst_i_voprosy_uchebnika() {
        val vm = reading(ReadTarget(0, 0))
        val s = vm.state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals("Жил-был ко́т.", s.text)
        assertEquals(listOf("1. Прочитайте стихотворение.", "2. Кто жил в доме?"), s.pageQuestions)
        assertEquals("12", s.book?.pages)
        assertTrue(assistant.recognizeCalls.isEmpty())
    }

    // несколько страниц: текст склеен по порядку, вопросы всех страниц, шапка «12–13»
    @Test
    fun neskolko_stranits_tekst_sklejen_voprosy_vseh() {
        val vm = reading(ReadTarget(0, 0, 0, 2))
        val s = vm.state.value
        assertEquals("Жил-был ко́т.\n\nОн любил молоко.\n\nИ спал на печи.", s.text)
        assertEquals(
            listOf("1. Прочитайте стихотворение.", "2. Кто жил в доме?", "3. Где спал кот?"),
            s.pageQuestions,
        )
        assertEquals("12–13", s.book?.pages)
        // место в книге — первая из выбранных страниц
        assertEquals(listOf(Triple("t1", 0, 0)), shelf.positions)
        // выбор страниц — запись журнала со страницами
        val log = journal.entries.last { it.operation == JournalWriter.OP_TEXTBOOK_PAGES }
        assertEquals(JournalKind.LESSON_EVENT, log.kind)
        assertTrue(log.response!!.contains("12–13"))
    }

    // вопросы учебника идут на занятии вместо вопросов модели
    @Test
    fun na_zanyatii_voprosy_uchebnika_a_ne_modeli() {
        val vm = reading(ReadTarget(0, 0, 0, 2))
        vm.goToQuestions()
        val flow = vm.state.value.flow!!
        assertEquals(QuestionSource.PAGE, flow.source)
        assertEquals(
            listOf("1. Прочитайте стихотворение.", "2. Кто жил в доме?", "3. Где спал кот?"),
            flow.questions,
        )
        assertTrue(assistant.makeQuestionsCalls.isEmpty())
    }

    // страницы без вопросов учебника — вопросы составляет модель, как раньше
    @Test
    fun bez_voprosov_uchebnika_voprosy_modeli() {
        val vm = reading(ReadTarget(0, 3))
        assertTrue(vm.state.value.pageQuestions.isEmpty())
        vm.goToQuestions()
        assertEquals(QuestionSource.GENERATED, vm.state.value.flow!!.source)
    }

    // правка текста с ударением не ломает знак
    @Test
    fun udarenie_perezhivaet_pravku_teksta() {
        val vm = reading(ReadTarget(0, 0))
        val edited = "Жил-был ко́т и пёс."
        vm.onTextChange(edited)
        assertEquals(edited, vm.state.value.text)
        assertTrue(vm.state.value.text.contains('́'))
    }

    // «Следующий отрывок» после диапазона идёт за его концом
    @Test
    fun sleduyushchiy_otryvok_posle_diapazona() {
        val vm = reading(ReadTarget(0, 0, 0, 2))
        vm.nextFragment()
        val s = vm.state.value
        assertEquals("Пришла зима.", s.text)
        assertEquals("14", s.book?.pages)
        assertTrue(s.pageQuestions.isEmpty())
    }

    // страница-скан без текста по-прежнему уходит на распознавание
    @Test
    fun skan_bez_nomera_cherez_model() {
        reading(ReadTarget(1, 1))
        assertEquals(listOf("t1" to 20), shelf.pdfRequests)
    }

    // критерий 8: пояснения всех выбранных страниц, без повторов, отдельно от текста для чтения
    @Test
    fun poyasneniya_vseh_stranits_bez_povtorov_i_ne_v_tekste() {
        val vm = reading(ReadTarget(0, 0, 0, 2))
        val s = vm.state.value
        assertEquals(listOf("Вся худоба́ — все болезни.", "Печь — русская печь."), s.glossary)
        assertTrue(s.glossary.first().contains('́'))
        assertTrue(!s.text.contains("худоба"))
        assertTrue(!s.text.contains("Печь —"))
        // страница без пояснений — блока нет
        assertTrue(reading(ReadTarget(0, 3)).state.value.glossary.isEmpty())
    }

    // пояснения и вопросы учебника переживают «убийство» процесса
    @Test
    fun poyasneniya_i_voprosy_perezhivayut_ubiystvo_processa() {
        val saved = savedFor(ReadTarget(0, 0, 0, 2))
        val first = reading(ReadTarget(0, 0, 0, 2), saved)
        val expectedQuestions = first.state.value.pageQuestions
        assertTrue(expectedQuestions.isNotEmpty())
        // новая ViewModel над тем же сохранённым состоянием
        val second = reading(ReadTarget(0, 0, 0, 2), saved)
        val s = second.state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals(expectedQuestions, s.pageQuestions)
        assertEquals(first.state.value.glossary, s.glossary)
        second.goToQuestions()
        assertEquals(QuestionSource.PAGE, second.state.value.flow!!.source)
        assertTrue(assistant.makeQuestionsCalls.isEmpty())
    }

    // «Следующий отрывок» и «другое фото» сбрасывают сохранённые вопросы и пояснения
    @Test
    fun sohranennye_poyasneniya_sbrasyvayutsya() {
        val saved = savedFor(ReadTarget(0, 0, 0, 2))
        val vm = reading(ReadTarget(0, 0, 0, 2), saved)
        vm.nextFragment()
        assertTrue(vm.state.value.glossary.isEmpty())
        // у следующей страницы (14) нет ни пояснений, ни вопросов учебника — старые не остались
        assertTrue(saved.get<ArrayList<String>>("glossary").orEmpty().isEmpty())
        assertTrue(saved.get<ArrayList<String>>("pageQuestions").orEmpty().isEmpty())
    }

    // пункт 8 ревью: не больше 10 страниц подряд
    @Test
    fun ne_bolshe_desyati_stranits_podryad() {
        val vm = book()
        assertNull(vm.go("1", "128"))
        assertEquals(UiText.Res(R.string.book_page_too_many, listOf(10)), vm.state.value.pageError)
        assertNull(vm.go("12", "22"))
        assertEquals(UiText.Res(R.string.book_page_too_many, listOf(10)), vm.state.value.pageError)
        // ровно десять — предел не срабатывает (страниц 21 в учебнике нет — другая ошибка)
        assertNull(vm.go("12", "21"))
        assertEquals(UiText.Res(R.string.book_page_missing, listOf(21)), vm.state.value.pageError)
        // обычный диапазон по-прежнему работает
        assertEquals(ReadTarget(0, 0, 0, 2), vm.go("12", "13"))
    }
}
