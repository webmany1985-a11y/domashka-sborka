package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageContent
import by.semya.domashka.core.book.BookFormatException
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.ui.LessonSession
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

/** Критерии 4, 6 (экранная часть): занятие по отрывку книги; и 8 (журнал занятия). */
@OptIn(ExperimentalCoroutinesApi::class)
class ReadingBookViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val assistant = FakeAssistant()
    private val input = FakeSpeechInput()
    private val output = FakeSpeechOutput()
    private val history = FakeHistory()
    private val settings = FakeSettings(Settings(childName = "Иван"))
    private val shelf = FakeShelf(listOf(sampleBook()))
    private val journal = FakeJournal()
    private var clockNow = 5_000_000L
    private var counter = 0

    private fun opened(chapter: Int = 0, fragment: Int = 0, bookId: String = "b1"): ReadingViewModel {
        val saved = SavedStateHandle(mapOf("bookId" to bookId, "chapter" to chapter, "fragment" to fragment))
        return ReadingViewModel(
            savedState = saved,
            assistant = assistant,
            speechInput = input,
            speechOutput = output,
            historyStore = history,
            settings = settings,
            session = LessonSession(),
            aligner = { _, _, ms -> markedResult(ms) },
            clock = { clockNow },
            newId = { "занятие-${++counter}" },
            io = main.dispatcher,
            library = shelf,
            journal = journal,
        )
    }

    private fun ReadingViewModel.readAloud() {
        startReading()
        input.emit(SpeechEvent.Listening)
        input.emit(SpeechEvent.Chunk("мама мыла раму"))
        clockNow += 30_000
        finishReading()
        input.emit(SpeechEvent.Stopped)
    }

    // отрывок открывается сразу на шаге «текст и язык»: текст и язык книги, без фото и без модели
    @Test
    fun otryvok_srazu_na_shage_tekst_i_yazyk_bez_modeli() {
        val s = opened().state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals("Мама мыла раму.", s.text)
        assertEquals(Language.BE, s.language)
        assertTrue(s.pageQuestions.isEmpty())
        assertTrue(assistant.recognizeCalls.isEmpty())
        val ref = s.book
        assertNotNull(ref)
        assertEquals("Сказки", ref!!.title)
        assertEquals(0, ref.chapter)
        assertEquals(0, ref.fragment)
        assertEquals(2, ref.fragmentCount)
        assertTrue(ref.hasNext)
    }

    // место запоминается: открытие отрывка пишет позицию в книгу
    @Test
    fun otkrytie_otryvka_zapisyvaet_mesto_v_knige() {
        opened(chapter = 1, fragment = 0)
        assertEquals(listOf(Triple("b1", 1, 0)), shelf.positions)
    }

    // дальше как обычно: чтение, отметки, отзыв, вопросы; вопросы строятся по тексту отрывка на языке книги
    @Test
    fun dalshe_kak_obychno_chtenie_otzyv_voprosy() {
        val vm = opened()
        vm.readAloud()
        assertEquals(ReadingStep.RESULT, vm.state.value.step)
        assertEquals(listOf("Хорошо читаешь!"), output.spoken)

        vm.goToQuestions()
        assertEquals(ReadingStep.QUESTIONS, vm.state.value.step)
        assertEquals(Triple("Мама мыла раму.", Language.BE, 3), assistant.makeQuestionsCalls.single())
        // распознавание речи шло на языке книги
        assertEquals(Language.BE to true, input.starts.single())
    }

    // отрывок сканированного PDF без текста идёт моделью как фото: картинка страницы из хранилища
    @Test
    fun otryvok_pdf_bez_teksta_idet_modeli_kak_foto() {
        assistant.page = { PageContent("Снег идёт.", emptyList(), Language.RU) }
        val vm = opened(chapter = 1, fragment = 1)
        assertEquals(listOf("b1" to 7), shelf.pdfRequests)
        assertEquals(listOf(shelf.pdfImage), assistant.recognizeCalls)
        val s = vm.state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals("Снег идёт.", s.text)
        assertEquals(Language.RU, s.language)
        // книга при этом не потеряна - «Следующий отрывок» доступен
        assertEquals(1, s.book?.fragment)
    }

    // страница PDF не получилась - понятный текст, в журнале сбой книги, без падения
    @Test
    fun oshibka_stranitsy_pdf_ponyatnyy_tekst_i_zhurnal() {
        shelf.failPdf = IllegalStateException("render failed")
        val vm = opened(chapter = 1, fragment = 1)
        val s = vm.state.value
        assertEquals(UiText.Res(R.string.book_page_failed), s.error?.message)
        assertFalse(s.recognizing)
        assertTrue(assistant.recognizeCalls.isEmpty())
        assertEquals(JournalKind.ERROR, journal.entries.last().kind)
    }

    // у страницы PDF свой понятный текст ошибки показывается как есть
    @Test
    fun oshibka_stranitsy_pdf_svoy_tekst_pokazyvaetsya() {
        shelf.failPdf = BookFormatException("Файл повреждён: страница не читается.")
        val vm = opened(chapter = 1, fragment = 1)
        assertEquals(UiText.Raw("Файл повреждён: страница не читается."), vm.state.value.error?.message)
    }

    // книга не открылась: понятный текст и «Повторить», после исправления отрывок открывается
    @Test
    fun kniga_ne_otkrylas_tekst_i_povtor() {
        shelf.failOpen = IOException("Книга удалена или повреждена.")
        val vm = opened()
        val s = vm.state.value
        assertEquals(UiText.Raw("Книга удалена или повреждена."), s.error?.message)
        assertFalse(s.bookLoading)
        assertEquals(ReadingStep.PHOTO, s.step)

        shelf.failOpen = null
        vm.retry()
        assertEquals(ReadingStep.EDIT, vm.state.value.step)
        assertEquals("Мама мыла раму.", vm.state.value.text)
        assertNull(vm.state.value.error)
    }

    // неизвестный сбой открытия - общий текст, а не сообщение исключения
    @Test
    fun neizvestnyy_sboy_otkrytiya_obshchiy_tekst() {
        shelf.failOpen = RuntimeException("NullPointerException где-то")
        assertEquals(UiText.Res(R.string.book_open_failed), opened().state.value.error?.message)
    }

    // «Следующий отрывок»: следующий в главе, затем первый в следующей главе; место запоминается
    @Test
    fun sleduyushchiy_otryvok_v_glave_i_cherez_glavu() {
        assistant.page = { PageContent("Снег идёт.", emptyList(), Language.RU) }
        val vm = opened()
        vm.nextFragment()
        assertEquals("Папа читал газету.", vm.state.value.text)
        assertEquals(1, vm.state.value.book?.fragment)
        assertEquals(Triple("b1", 0, 1), shelf.positions.last())

        vm.nextFragment()
        assertEquals("Пошёл снег.", vm.state.value.text)
        assertEquals(1, vm.state.value.book?.chapter)
        assertEquals(0, vm.state.value.book?.fragment)
        assertEquals(Triple("b1", 1, 0), shelf.positions.last())
        assertEquals(Language.BE, vm.state.value.language)
    }

    // «Следующий отрывок» после занятия: прежнее занятие сохранено в историю, новое начинается чисто
    @Test
    fun sleduyushchiy_otryvok_sohranyaet_zanyatie_i_nachinaet_chisto() {
        val vm = opened()
        vm.readAloud()
        assertNotNull(vm.state.value.result)

        vm.nextFragment()
        assertEquals(1, history.records.size)
        assertEquals("Мама мыла раму.", history.records.single().text)
        val s = vm.state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals("Папа читал газету.", s.text)
        assertNull(s.result)
        assertNull(s.flow)
        assertFalse(s.saved)
    }

    // последний отрывок книги: кнопки «Следующий» нет, нажатие ничего не меняет и говорит об этом
    @Test
    fun posledniy_otryvok_net_sleduyushchego() {
        assistant.page = { PageContent("Снег идёт.", emptyList(), Language.RU) }
        val vm = opened(chapter = 1, fragment = 1)
        assertFalse(vm.state.value.book!!.hasNext)
        vm.nextFragment()
        assertEquals(UiText.Res(R.string.book_finished), vm.state.value.notice)
        assertEquals("Снег идёт.", vm.state.value.text)
    }

    // «Другое фото» уходит из книги: после этого следующего отрывка нет
    @Test
    fun drugoe_foto_uhodit_iz_knigi() {
        val vm = opened()
        vm.newPage()
        assertNull(vm.state.value.book)
        assertEquals(ReadingStep.PHOTO, vm.state.value.step)
        vm.nextFragment()
        assertEquals(ReadingStep.PHOTO, vm.state.value.step)
    }

    // после «убийства» процесса текст уже восстановлен: отрывок не открывается заново, а «Следующий» работает
    @Test
    fun posle_vosstanovleniya_tekst_ostaetsya_i_sleduyushchiy_rabotaet() {
        val saved = SavedStateHandle(
            mapOf("bookId" to "b1", "chapter" to 0, "fragment" to 0, "text" to "Правленый текст.", "language" to "BE"),
        )
        val vm = ReadingViewModel(
            savedState = saved, assistant = assistant, speechInput = input, speechOutput = output,
            historyStore = history, settings = settings, session = LessonSession(),
            io = main.dispatcher, library = shelf, journal = journal,
        )
        assertEquals("Правленый текст.", vm.state.value.text)
        assertTrue(shelf.positions.isEmpty())
        vm.nextFragment()
        assertEquals("Папа читал газету.", vm.state.value.text)
    }

    // ---- журнал занятия (критерий 8) ---------------------------------------------

    // в журнале: начало занятия, итог чтения (слов, пропусков), итог вопросов
    @Test
    fun zhurnal_nachalo_itog_chteniya_itog_voprosov() {
        val vm = opened()
        vm.readAloud()
        vm.goToQuestions()
        repeat(3) {
            vm.startAnswer()
            input.emit(SpeechEvent.Chunk("ответ"))
            input.emit(SpeechEvent.Stopped)
            vm.nextQuestion()
        }
        val lessons = journal.entries.filter { it.kind == JournalKind.LESSON_EVENT }
        val ops = lessons.map { it.operation }
        assertTrue(ops.toString(), ops.contains(JournalWriter.OP_LESSON_START))
        assertTrue(ops.toString(), ops.contains(JournalWriter.OP_READING_RESULT))
        assertTrue(ops.toString(), ops.contains(JournalWriter.OP_QUESTIONS_RESULT))
        assertEquals(1, ops.count { it == JournalWriter.OP_LESSON_START })
        val reading = lessons.first { it.operation == JournalWriter.OP_READING_RESULT }.response.orEmpty()
        assertTrue(reading, reading.contains("пропущено: 1"))
        assertTrue(reading, reading.contains("Слов в тексте: 2"))
        val questions = lessons.first { it.operation == JournalWriter.OP_QUESTIONS_RESULT }.response.orEmpty()
        assertTrue(questions, questions.contains("Вопросов: 3"))
    }

    // сбой распознавания речи при чтении попадает в журнал как ошибка
    @Test
    fun zhurnal_sboy_raspoznavaniya_rechi() {
        val vm = opened()
        vm.startReading()
        input.emit(SpeechEvent.Failed("Служба распознавания недоступна"))
        val e = journal.entries.last()
        assertEquals(JournalKind.ERROR, e.kind)
        assertEquals("Служба распознавания недоступна", e.error)
    }

    // открытие отрывка пишется в журнал: книга, глава, отрывок
    @Test
    fun zhurnal_otkrytie_otryvka() {
        opened(chapter = 1, fragment = 0)
        val e = journal.entries.first { it.operation == JournalWriter.OP_BOOK_FRAGMENT }
        assertTrue(e.response.orEmpty(), e.response.orEmpty().contains("глава 2, отрывок 1"))
    }
}
