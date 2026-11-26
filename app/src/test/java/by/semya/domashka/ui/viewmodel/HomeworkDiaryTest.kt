package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.homework.NotebookCheck
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.homework.TaskRecord
import by.semya.domashka.speech.SpeechEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Критерий 6: «Проверить» из дневника открывает режим с предметом, учебником и страницей; после проверки — «проверено». */
class HomeworkDiaryTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val checker = FakeChecker()
    private val input = FakeSpeechInput()
    private val output = FakeSpeechOutput()
    private val history = FakeHistory()
    private val settings = FakeSettings()
    private val textbook = Book(
        sampleInfo("m2", "Математика", Language.RU),
        listOf(BookChapter("Глава", listOf(BookFragment("Текст страницы 34.", pageLabel = "34", questions = listOf("5. Реши пример."))))),
    )
    private val shelf = FakeShelf(listOf(textbook))
    private val diary = FakeDiaryStore(
        listOf(
            diaryEntry("d1", "2026-10-13", Subject.MATH, "с. 34, упр. 5; выучить правило", page = "34", number = "5"),
            diaryEntry("d2", "2026-10-13", Subject.RUSSIAN, "Правило", page = null, number = null),
        ),
    )
    private var counter = 0

    private fun vm(diaryId: String?, withStore: Boolean = true) = HomeworkViewModel(
        SavedStateHandle(if (diaryId == null) emptyMap() else mapOf(HomeworkArgs.DIARY_ID to diaryId)),
        checker, input, output, history, settings, shelf,
        io = main.dispatcher, clock = { 1_000L }, newId = { "id-${++counter}" },
        diaryStore = if (withStore) diary else null,
    )

    private fun previousTask(subject: Subject, bookTitle: String) {
        history.tasks += TaskRecord(
            "old", 1L, subject, Language.RU, bookTitle, "10", task(), emptyList(), emptyList(), emptyList(), TaskOutcome.DONE,
        )
    }

    private fun HomeworkViewModel.finishTask() {
        startListening()
        input.emit(SpeechEvent.Chunk("прочитал"))
        input.emit(SpeechEvent.Stopped)
        startListening()
        input.emit(SpeechEvent.Chunk("пять"))
        input.emit(SpeechEvent.Stopped)
        onWritten()
        onNotebookPhoto { PageImage(byteArrayOf(1)) }
    }

    @Test
    fun predmet_uchebnik_i_stranitsa_iz_dnevnika_bez_povtornogo_vybora() {
        previousTask(Subject.MATH, "Математика")
        val vm = vm("d1")
        val s = vm.state.value
        assertEquals(HomeworkStage.PAGE, s.stage)
        assertEquals(Subject.MATH, s.subject)
        assertEquals("m2", s.book?.id)
        assertEquals("34", s.pageNumber)
        assertEquals(Language.RU, s.language)
        assertEquals("с. 34, упр. 5; выучить правило", s.diaryNote)
        // ребёнку остаётся нажать «Дальше»
        vm.openPage()
        assertEquals(HomeworkStage.TASK, vm.state.value.stage)
        assertEquals("34", vm.state.value.flow?.pageLabel)
    }

    @Test
    fun net_uchebnika_po_predmetu_obychnyy_vybor_istochnika_i_stranitsa_podstavlyaetsya() {
        val vm = vm("d1")
        assertEquals(HomeworkStage.SOURCE, vm.state.value.stage)
        assertEquals(Subject.MATH, vm.state.value.subject)
        assertEquals("с. 34, упр. 5; выучить правило", vm.state.value.diaryNote)
        vm.chooseTextbook()
        vm.chooseBook("m2")
        assertEquals("34", vm.state.value.pageNumber)
    }

    @Test
    fun yazyk_po_predmetu_kak_pri_vybore() {
        val vm = vm("d2")
        assertEquals(Subject.RUSSIAN, vm.state.value.subject)
        assertEquals(Language.RU, vm.state.value.language)
        assertEquals("", vm.state.value.pageNumber)
    }

    @Test
    fun posle_proverki_zapis_otmechaetsya_proverennoy() {
        previousTask(Subject.MATH, "Математика")
        val vm = vm("d1")
        vm.openPage()
        vm.finishTask()
        assertEquals(TaskOutcome.DONE, history.tasks.last().outcome)
        assertEquals(listOf("d1" to true), diary.checkedCalls)
        assertTrue(diary.entries.first { it.id == "d1" }.checked)
    }

    @Test
    fun s_oshibkami_tozhe_proverennoe() {
        previousTask(Subject.MATH, "Математика")
        checker.notebooks += NotebookCheck(false, "Есть ошибка.", listOf("ошибка"))
        val vm = vm("d1")
        vm.openPage()
        vm.finishTask()
        vm.onFixed()
        vm.onNotebookPhoto { PageImage(byteArrayOf(2)) }
        assertEquals(listOf("d1" to true), diary.checkedCalls)
    }

    @Test
    fun otlozhennoe_i_nezakonchennoe_ne_otmechayutsya() {
        previousTask(Subject.MATH, "Математика")
        val vm = vm("d1")
        vm.openPage()
        vm.leave()
        assertTrue(diary.checkedCalls.isEmpty())
        assertFalse(diary.entries.first { it.id == "d1" }.checked)
    }

    @Test
    fun obychnyy_vhod_bez_dnevnika_ne_menyaetsya() {
        previousTask(Subject.MATH, "Математика")
        val vm = vm(null)
        assertEquals(HomeworkStage.SUBJECT, vm.state.value.stage)
        assertNull(vm.state.value.subject)
        assertNull(vm.state.value.diaryNote)
        vm.chooseSubject(Subject.MATH)
        vm.chooseTextbook()
        vm.chooseBook("m2")
        assertEquals("", vm.state.value.pageNumber)
        vm.onPageNumber("34")
        vm.openPage()
        vm.finishTask()
        assertTrue(diary.checkedCalls.isEmpty())
    }

    @Test
    fun zapisi_net_obychnyy_vybor_predmeta() {
        val vm = vm("net-takoy")
        assertEquals(HomeworkStage.SUBJECT, vm.state.value.stage)
        assertNull(vm.state.value.diaryNote)
    }

    @Test
    fun povorot_ne_perezapuskaet_dnevnik_i_ne_teryaet_shag() {
        previousTask(Subject.MATH, "Математика")
        val saved = SavedStateHandle(mapOf(HomeworkArgs.DIARY_ID to "d1"))
        val first = HomeworkViewModel(
            saved, checker, input, output, history, settings, shelf, io = main.dispatcher, diaryStore = diary,
        )
        first.onPageNumber("35")
        // процесс убит: то же состояние, новый ViewModel — страницу ребёнка не затираем записью дневника
        val second = HomeworkViewModel(
            saved, checker, input, output, history, settings, shelf, io = main.dispatcher, diaryStore = diary,
        )
        assertEquals("35", second.state.value.pageNumber)
        assertEquals("с. 34, упр. 5; выучить правило", second.state.value.diaryNote)
    }

    @Test
    fun itog_proverki_ukhodit_v_zapis() {
        previousTask(Subject.MATH, "Математика")
        val vm = vm("d1")
        vm.openPage()
        vm.finishTask()
        assertEquals(listOf<TaskOutcome?>(TaskOutcome.DONE), diary.outcomes)
        assertEquals(TaskOutcome.DONE, diary.entries.first { it.id == "d1" }.outcome)
    }

    @Test
    fun itog_s_oshibkami_ukhodit_v_zapis() {
        previousTask(Subject.MATH, "Математика")
        checker.notebooks += NotebookCheck(false, "Есть ошибка.", listOf("ошибка"))
        val vm = vm("d1")
        vm.openPage()
        vm.finishTask()
        vm.leave() // ушёл, не исправив
        assertEquals(TaskOutcome.DONE_WITH_MISTAKES, diary.entries.first { it.id == "d1" }.outcome)
    }

    @Test
    fun smena_predmeta_vruchnuyu_otvyazyvaet_zapis() {
        val vm = vm("d1")
        assertEquals(Subject.MATH, vm.state.value.subject)
        assertTrue(vm.onBack()) // источник -> выбор предмета
        vm.chooseSubject(Subject.RUSSIAN)
        assertNull(vm.state.value.diaryNote)
        vm.chooseTextbook()
        vm.chooseBook("m2")
        assertEquals("", vm.state.value.pageNumber)
        vm.onPageNumber("34")
        vm.openPage()
        vm.finishTask()
        assertEquals(TaskOutcome.DONE, history.tasks.last().outcome)
        assertTrue(diary.checkedCalls.isEmpty())
        assertFalse(diary.entries.first { it.id == "d1" }.checked)
    }

    @Test
    fun tot_zhe_predmet_posle_nazad_zapis_ne_teryaet() {
        val vm = vm("d1")
        assertTrue(vm.onBack())
        vm.chooseSubject(Subject.MATH)
        vm.chooseTextbook()
        vm.chooseBook("m2")
        vm.openPage()
        vm.finishTask()
        assertEquals(listOf("d1" to true), diary.checkedCalls)
    }

    @Test
    fun predmet_vybran_ranshe_chem_prochitana_zapis_otvyazyvaet() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val slow = object : by.semya.domashka.core.diary.DiaryStore by diary {
            override suspend fun load(): List<by.semya.domashka.core.diary.DiaryEntry> {
                gate.await()
                return diary.load()
            }
        }
        val vm = HomeworkViewModel(
            SavedStateHandle(mapOf(HomeworkArgs.DIARY_ID to "d1")),
            checker, input, output, history, settings, shelf,
            io = main.dispatcher, clock = { 1_000L }, newId = { "id-${++counter}" }, diaryStore = slow,
        )
        vm.chooseSubject(Subject.RUSSIAN) // запись ещё не прочитана
        gate.complete(Unit)
        assertNull(vm.state.value.diaryNote)
        assertEquals(Subject.RUSSIAN, vm.state.value.subject)
        vm.chooseTextbook()
        vm.chooseBook("m2")
        vm.onPageNumber("34")
        vm.openPage()
        vm.finishTask()
        assertTrue(diary.checkedCalls.isEmpty())
    }

    // Н5: предмет, выбранный до чтения записи, переживает выгрузку процесса
    @Test
    fun vybrannyy_predmet_perezhivaet_vygruzku_processa() {
        val never = kotlinx.coroutines.CompletableDeferred<Unit>()
        val hanging = object : by.semya.domashka.core.diary.DiaryStore by diary {
            override suspend fun load(): List<by.semya.domashka.core.diary.DiaryEntry> {
                never.await()
                return diary.load()
            }
        }
        val saved = SavedStateHandle(mapOf(HomeworkArgs.DIARY_ID to "d1"))
        val first = HomeworkViewModel(
            saved, checker, input, output, history, settings, shelf,
            io = main.dispatcher, clock = { 1_000L }, newId = { "id-${++counter}" }, diaryStore = hanging,
        )
        first.chooseSubject(Subject.RUSSIAN) // запись ещё не прочитана — и процесс выгружен
        val restored = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        val vm = HomeworkViewModel(
            restored, checker, input, output, history, settings, shelf,
            io = main.dispatcher, clock = { 1_000L }, newId = { "id-${++counter}" }, diaryStore = diary,
        )
        assertEquals(Subject.RUSSIAN, vm.state.value.subject)
        assertNull(vm.state.value.diaryNote)
        vm.chooseTextbook()
        vm.chooseBook("m2")
        vm.onPageNumber("34")
        vm.openPage()
        vm.finishTask()
        assertTrue(diary.checkedCalls.isEmpty())
    }

    @Test
    fun priznak_zadaniya_derzhitsya_poka_zadanie_idet() {
        val active = ActiveTask()
        val vm = HomeworkViewModel(
            SavedStateHandle(), checker, input, output, history, settings, shelf,
            io = main.dispatcher, clock = { 1_000L }, newId = { "id-${++counter}" }, diaryStore = diary, activeTask = active,
        )
        assertFalse(active.inProgress)
        vm.chooseSubject(Subject.MATH)
        vm.chooseTextbook()
        vm.chooseBook("m2")
        vm.onPageNumber("34")
        vm.openPage()
        assertTrue(active.inProgress) // не зависит от того, виден ли экран
        vm.leave()
        assertFalse(active.inProgress)
    }
}
