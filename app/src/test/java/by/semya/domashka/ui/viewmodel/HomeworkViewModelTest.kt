package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.homework.AnswerMode
import by.semya.domashka.core.homework.NotebookCheck
import by.semya.domashka.core.homework.OralCheck
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.homework.TaskStep
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Критерии 2–8 задачи «Домашнее задание»: экранная часть. */
class HomeworkViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val checker = FakeChecker()
    private val input = FakeSpeechInput()
    private val output = FakeSpeechOutput()
    private val history = FakeHistory()
    private val settings = FakeSettings()
    private val journal = FakeJournal()
    private val textbook = Book(
        sampleInfo("m2", "Математика", Language.RU),
        listOf(
            BookChapter(
                "Глава",
                listOf(
                    BookFragment("Текст страницы двенадцать.", pdfPage = 11, pageLabel = "12", questions = listOf("1. Реши пример 2+3.")),
                    BookFragment("Тринадцатая.", pageLabel = "13"),
                ),
            ),
        ),
    )
    private val shelf = FakeShelf(listOf(textbook))
    private var counter = 0

    private val stash = FakeStash()
    private var useStash = false

    private fun vm(saved: SavedStateHandle = SavedStateHandle()) = HomeworkViewModel(
        saved, checker, input, output, history, settings, shelf,
        io = main.dispatcher, journal = journal, clock = { 1_000L }, newId = { "id-${++counter}" },
        stash = if (useStash) stash else null,
    )

    private fun HomeworkViewModel.openTextbookPage(page: String = "12", subject: Subject = Subject.MATH) {
        chooseSubject(subject)
        chooseTextbook()
        chooseBook("m2")
        onPageNumber(page)
        openPage()
    }

    private fun HomeworkViewModel.say(text: String) {
        startListening()
        input.emit(SpeechEvent.Chunk(text))
        input.emit(SpeechEvent.Stopped)
    }

    private val step get() = { v: HomeworkViewModel -> v.state.value.flow?.step }

    private fun HomeworkViewModel.toOral(): HomeworkViewModel {
        openTextbookPage()
        say("прочитал задание")
        return this
    }

    // предмет, источник, книга, страница - в источник попадает текст, задания учебника, картинка и язык
    @Test
    fun vybor_predmeta_i_istochnika_daet_task_source() {
        val vm = vm()
        vm.chooseSubject(Subject.MATH)
        assertEquals(HomeworkStage.SOURCE, vm.state.value.stage)
        vm.chooseTextbook()
        assertEquals(listOf("m2"), vm.state.value.books.map { it.id })
        vm.chooseBook("m2")
        assertEquals(HomeworkStage.PAGE, vm.state.value.stage)
        vm.onPageNumber("1a2")
        assertEquals("12", vm.state.value.pageNumber)
        vm.openPage()

        val s = vm.state.value
        assertEquals(HomeworkStage.TASK, s.stage)
        assertEquals(TaskStep.READ_TASK, s.flow?.step)
        assertEquals(listOf("m2" to 11), shelf.pdfRequests)
        vm.say("Реши пример")
        val src = checker.identifyCalls.single().first
        assertTrue(src.pageText.contains("Текст страницы двенадцать."))
        assertTrue(src.pageText.contains("Реши пример 2+3"))
        assertEquals(shelf.pdfImage, src.pageImage)
        assertEquals("12", src.pageLabel)
        assertEquals(Subject.MATH, src.subject)
        assertEquals(Language.RU, src.language)
        assertEquals("Прочитай задание вслух.", output.spoken.first())
        assertTrue(journal.entries.any { it.kind == JournalKind.LESSON_EVENT && it.operation == JournalWriter.OP_TASK_START })
    }

    // страницы с таким номером нет - сообщение, шаг не меняется
    @Test
    fun nomer_stranicy_ne_nayden_soobschenie() {
        val vm = vm()
        vm.openTextbookPage("99")
        assertEquals(HomeworkStage.PAGE, vm.state.value.stage)
        assertEquals(UiText.Res(R.string.book_page_missing, listOf(99)), vm.state.value.pageError)
        vm.onPageNumber("")
        vm.openPage()
        assertEquals(UiText.Res(R.string.book_page_enter_number), vm.state.value.pageError)
    }

    // фото страницы - текста нет, картинка есть, язык выбран ребёнком
    @Test
    fun foto_stranicy_daet_istochnik_s_kartinkoy() {
        val vm = vm()
        vm.chooseSubject(Subject.BELARUSIAN)
        assertEquals(Language.BE, vm.state.value.language)
        val image = PageImage(byteArrayOf(1, 2))
        vm.onPagePhoto { image }
        assertEquals(HomeworkStage.TASK, vm.state.value.stage)
        assertTrue(vm.state.value.canViewPage)
        assertNull(vm.state.value.viewPdfPage)
        vm.say("прачытаў")
        val src = checker.identifyCalls.single().first
        assertEquals("", src.pageText)
        assertEquals(image, src.pageImage)
        assertNull(src.pageLabel)
        assertEquals(Language.BE, src.language)
        assertEquals(Language.BE to true, input.starts.single())
    }

    // прочитал не то - просим перечитать, шаг тот же
    @Test
    fun read_task_neverno_prosit_perechitat() {
        checker.identified += task(correct = false, reply = "Прочитай ещё раз.")
        val vm = vm()
        vm.openTextbookPage()
        vm.say("что-то другое")
        val s = vm.state.value
        assertEquals(TaskStep.READ_TASK, s.flow?.step)
        assertEquals(1, s.flow?.readAttempts)
        assertNull(s.flow?.task)
        assertEquals("Прочитай ещё раз.", s.reply)
        assertEquals("что-то другое", s.heard)
        assertTrue(output.spoken.contains("Прочитай ещё раз."))
        // чтение - непрерывное
        assertEquals(true, input.starts.single().second)
    }

    // найдено задание с устным ответом - ORAL, озвучено, в журнале
    @Test
    fun naydeno_oral_then_write_perehod_v_oral() {
        val vm = vm().toOral()
        val s = vm.state.value
        assertEquals(TaskStep.ORAL, s.flow?.step)
        assertEquals("Упражнение 5", s.flow?.task?.number)
        assertTrue(output.spoken.contains("Верно, это упражнение 5. Ответь вслух."))
        assertTrue(journal.entries.any { it.operation == JournalWriter.OP_TASK_FOUND })
    }

    // неверный ответ - подсказка, вторая попытка с прежними ответами; ответ - одна фраза
    @Test
    fun oral_neverno_podskazka_i_popytka_dva() {
        checker.orals += OralCheck(false, "Подумай ещё. Сколько будет два и один?")
        val vm = vm().toOral()
        vm.say("шесть")
        assertEquals(1, checker.oralCalls.single().attempt)
        assertEquals("шесть", vm.state.value.heard)
        assertEquals(TaskStep.ORAL, vm.state.value.flow?.step)
        assertEquals(1, vm.state.value.flow?.hints?.size)
        assertEquals(false, input.starts.last().second)

        vm.say("четыре")
        val second = checker.oralCalls.last()
        assertEquals(2, second.attempt)
        assertEquals(listOf("шесть"), second.previous)
    }

    // три неверных - пошаговый разбор и «Отложить»; отложено - запись в историю
    @Test
    fun tri_nevernyh_poshagovo_i_otlozhit_pishet_istoriyu() {
        repeat(3) { checker.orals += OralCheck(false, "Подсказка ${it + 1}") }
        val vm = vm().toOral()
        repeat(3) { vm.say("мимо $it") }
        assertTrue(vm.state.value.flow!!.stepByStep)
        assertTrue(vm.state.value.canPostpone)

        vm.postpone()
        assertEquals(TaskStep.POSTPONED, vm.state.value.flow?.step)
        val record = history.tasks.single()
        assertEquals(TaskOutcome.POSTPONED, record.outcome)
        assertEquals(3, record.oralAnswers.size)
        assertEquals(3, record.hints.size)
        assertEquals(Subject.MATH, record.subject)
        assertEquals("Математика", record.bookTitle)
        assertEquals("12", record.pageLabel)
        assertTrue(journal.entries.any { it.operation == JournalWriter.OP_TASK_RESULT })
    }

    // верный ответ - запись в тетрадь; принятый ответ идёт на проверку тетради
    @Test
    fun verno_zapis_v_tetrad_i_prinyatyy_otvet_v_proverku() {
        val vm = vm().toOral()
        vm.say("пять")
        assertEquals(TaskStep.WRITE, vm.state.value.flow?.step)
        vm.onWritten()
        assertEquals(TaskStep.PHOTO, vm.state.value.flow?.step)
        vm.onNotebookPhoto { PageImage(byteArrayOf(5)) }
        assertEquals("пять", checker.notebookCalls.single().acceptedOral)
    }

    // письменное задание сразу идёт на тетрадь, без устного шага
    @Test
    fun write_only_srazu_tetrad() {
        checker.identified += task(mode = AnswerMode.WRITE_ONLY)
        val vm = vm()
        vm.openTextbookPage()
        vm.say("прочитал")
        assertEquals(TaskStep.WRITE, vm.state.value.flow?.step)
        assertTrue(checker.oralCalls.isEmpty())
        vm.onWritten()
        vm.onNotebookPhoto { PageImage(byteArrayOf(5)) }
        assertNull(checker.notebookCalls.single().acceptedOral)
    }

    // фото с ошибками - FIX, исправил - фото - готово; история только по завершении
    @Test
    fun foto_oshibki_fix_foto_done_zapis_v_istoriyu() {
        checker.notebooks += NotebookCheck(false, "Есть ошибка.", listOf("В примере ошибка"))
        val vm = vm().toOral()
        vm.say("пять")
        vm.onWritten()
        vm.onNotebookPhoto { PageImage(byteArrayOf(1)) }
        assertEquals(TaskStep.FIX, vm.state.value.flow?.step)
        assertEquals(listOf("В примере ошибка"), vm.state.value.flow?.lastMistakes)
        assertTrue(history.tasks.isEmpty())

        vm.onFixed()
        assertEquals(TaskStep.PHOTO, vm.state.value.flow?.step)
        vm.onNotebookPhoto { PageImage(byteArrayOf(2)) }
        assertEquals(TaskStep.DONE, vm.state.value.flow?.step)
        val record = history.tasks.single()
        assertEquals(TaskOutcome.DONE, record.outcome)
        assertEquals(listOf("Есть ошибка.", "Всё верно!"), record.notebookResults)
    }

    // уход: после ошибок в тетради - «с ошибками», в устном шаге - «не закончено», до задания - ничего
    @Test
    fun uhod_pishet_v_istoriyu_po_shagu() {
        val early = vm()
        early.openTextbookPage()
        early.leave()
        assertTrue(history.tasks.isEmpty())

        val oral = vm().toOral()
        oral.leave()
        assertEquals(TaskOutcome.ABANDONED, history.tasks.single().outcome)

        checker.notebooks += NotebookCheck(false, "Ошибка.", listOf("где-то"))
        val fix = vm().toOral()
        fix.say("пять")
        fix.onWritten()
        fix.onNotebookPhoto { PageImage(byteArrayOf(1)) }
        fix.leave()
        assertEquals(TaskOutcome.DONE_WITH_MISTAKES, history.tasks.last().outcome)
        fix.leave()
        assertEquals(2, history.tasks.size)
    }

    // поворот: новая ViewModel с тем же SavedStateHandle возвращает тот же шаг и страницу
    @Test
    fun povorot_vosstanavlivaet_shag_i_stranicu() {
        checker.orals += OralCheck(false, "Подсказка")
        val saved = SavedStateHandle()
        val first = vm(saved).toOral()
        first.say("мимо")
        val before = first.state.value

        val second = vm(saved)
        val s = second.state.value
        assertEquals(HomeworkStage.TASK, s.stage)
        assertEquals(before.flow, s.flow)
        assertEquals("Подсказка", s.reply)
        assertEquals(Subject.MATH, s.subject)
        // страница подгружена заново из учебника
        second.say("пять")
        assertTrue(checker.oralCalls.last().source.pageText.contains("Текст страницы двенадцать."))
        assertEquals(TaskStep.WRITE, second.state.value.flow?.step)
    }

    // после убийства процесса фото страницы не вернуть: задание в историю, просьба сфотографировать снова
    @Test
    fun posle_perezapuska_foto_stranicy_poteryano() {
        val saved = SavedStateHandle()
        val first = vm(saved)
        first.chooseSubject(Subject.RUSSIAN)
        first.onPagePhoto { PageImage(byteArrayOf(1)) }
        first.say("прочитал")
        assertEquals(TaskStep.ORAL, first.state.value.flow?.step)

        val second = vm(saved)
        assertEquals(HomeworkStage.SOURCE, second.state.value.stage)
        assertEquals(UiText.Res(R.string.homework_photo_lost), second.state.value.notice)
        assertNull(second.state.value.flow)
        assertEquals(TaskOutcome.ABANDONED, history.tasks.single().outcome)
    }

    // ошибка сети - понятный текст и «Повторить» без потери шага
    @Test
    fun oshibka_seti_povtor_bez_poteri_shaga() {
        val vm = vm().toOral()
        checker.failNext = AiException(AiException.Kind.NETWORK, "Нет связи с интернетом.")
        vm.say("пять")
        var s = vm.state.value
        assertEquals(UiText.Raw("Нет связи с интернетом."), s.error?.message)
        assertTrue(s.error!!.canRetry)
        assertEquals(TaskStep.ORAL, s.flow?.step)
        assertTrue(s.flow!!.oralAnswers.isEmpty())

        vm.retry()
        s = vm.state.value
        assertNull(s.error)
        assertEquals(TaskStep.WRITE, s.flow?.step)
        assertEquals(listOf("пять", "пять"), checker.oralCalls.map { it.answer })
    }

    // сбой модели при фото тетради: снимок не читается заново
    @Test
    fun oshibka_pri_tetradi_povtor_ne_chitaet_foto_zanovo() {
        val vm = vm().toOral()
        vm.say("пять")
        vm.onWritten()
        var reads = 0
        val load: suspend () -> PageImage = { reads++; PageImage(byteArrayOf(7)) }
        checker.failNext = AiException(AiException.Kind.SERVER, "Служба не отвечает.")
        vm.onNotebookPhoto(load)
        assertNotNull(vm.state.value.error)
        assertEquals(TaskStep.PHOTO, vm.state.value.flow?.step)
        vm.retry()
        assertEquals(1, reads)
        assertEquals(TaskStep.DONE, vm.state.value.flow?.step)
    }

    // нет ключа - просьба к родителю, без «Повторить»
    @Test
    fun net_klyucha_prosba_k_roditelyu() {
        val vm = vm()
        vm.openTextbookPage()
        checker.failNext = AiException(AiException.Kind.NO_KEY, "нет ключа")
        vm.say("прочитал")
        val e = vm.state.value.error!!
        assertEquals(UiText.Res(R.string.error_no_key), e.message)
        assertFalse(e.canRetry)
    }

    // напечатанный ответ - запасной путь
    @Test
    fun napechatannyy_otvet_zapasnoy_put() {
        val vm = vm().toOral()
        vm.submitText("  пять ")
        assertEquals("пять", checker.oralCalls.single().answer)
        assertEquals(TaskStep.WRITE, vm.state.value.flow?.step)
    }

    // следующее задание: та же страница, новый поток и новая запись
    @Test
    fun sleduyuschee_zadanie_s_toy_zhe_stranicy() {
        val vm = vm().toOral()
        vm.say("пять")
        vm.onWritten()
        vm.onNotebookPhoto { PageImage(byteArrayOf(1)) }
        vm.nextTask()
        val s = vm.state.value
        assertEquals(TaskStep.READ_TASK, s.flow?.step)
        assertEquals("12", s.flow?.pageLabel)
        assertTrue(s.flow!!.oralAnswers.isEmpty())
        vm.say("второе")
        vm.leave()
        assertEquals(listOf(TaskOutcome.DONE, TaskOutcome.ABANDONED), history.tasks.map { it.outcome })
        assertEquals(2, history.tasks.map { it.id }.distinct().size)
    }

    // не слышно - подсказка, модель не зовётся
    @Test
    fun ne_slyshno_model_ne_zovetsya() {
        val vm = vm()
        vm.openTextbookPage()
        vm.startListening()
        input.emit(SpeechEvent.Stopped)
        assertEquals(UiText.Res(R.string.answer_not_heard), vm.state.value.notice)
        assertTrue(checker.identifyCalls.isEmpty())
    }

    // последний учебник предлагается по истории
    @Test
    fun poslednii_uchebnik_po_istorii() {
        val other = Book(sampleInfo("r1", "Русский", Language.RU), emptyList())
        shelf.books += other
        val first = vm().toOral()
        first.leave()
        val vm = vm()
        vm.chooseSubject(Subject.MATH)
        vm.chooseTextbook()
        assertEquals("m2", vm.state.value.suggestedBookId)
        assertEquals("m2", vm.state.value.books.first().id)
    }

    // «Назад» идёт по шагам выбора и только потом уходит
    @Test
    fun nazad_po_shagam_vybora() {
        val vm = vm()
        vm.chooseSubject(Subject.MATH)
        vm.chooseTextbook()
        vm.chooseBook("m2")
        assertTrue(vm.onBack())
        assertEquals(HomeworkStage.BOOKS, vm.state.value.stage)
        assertTrue(vm.onBack())
        assertEquals(HomeworkStage.SOURCE, vm.state.value.stage)
        assertTrue(vm.onBack())
        assertEquals(HomeworkStage.SUBJECT, vm.state.value.stage)
        assertFalse(vm.onBack())
    }

    // «Отложить» во время проверки не срабатывает; ответ модели приходит на тот же шаг
    @Test
    fun otlozhit_vo_vremya_proverki_ne_srabatyvaet() {
        val vm = vm().toOral()
        checker.oralGate = kotlinx.coroutines.CompletableDeferred()
        vm.say("пять")
        assertEquals(HomeworkBusy.CHECKING_ANSWER, vm.state.value.busy)
        assertFalse(vm.state.value.canPostpone)
        vm.postpone()
        assertEquals(TaskStep.ORAL, vm.state.value.flow?.step)
        assertTrue(history.tasks.isEmpty())

        checker.oralGate!!.complete(Unit)
        assertEquals(TaskStep.WRITE, vm.state.value.flow?.step)
        assertEquals(HomeworkBusy.NONE, vm.state.value.busy)
    }

    // ушёл во время проверки: поздний ответ модели не воскрешает задание и не заменяет запись
    @Test
    fun uhod_vo_vremya_proverki_pozdniy_otvet_otbrasyvaetsya() {
        val vm = vm().toOral()
        checker.oralGate = kotlinx.coroutines.CompletableDeferred()
        vm.say("пять")
        vm.leave()
        checker.oralGate!!.complete(Unit)
        assertEquals(TaskStep.ABANDONED, vm.state.value.flow?.step)
        assertEquals(HomeworkBusy.NONE, vm.state.value.busy)
        assertEquals(listOf(TaskOutcome.ABANDONED), history.tasks.map { it.outcome })
    }

    // фото страницы сохраняется: после перезапуска задание продолжается с того же шага
    @Test
    fun foto_stranicy_perezhivaet_perezapusk() {
        useStash = true
        val saved = SavedStateHandle()
        val image = PageImage(byteArrayOf(4, 2))
        val first = vm(saved)
        first.chooseSubject(Subject.RUSSIAN)
        first.onPagePhoto { image }
        first.say("прочитал")

        val second = vm(saved)
        assertEquals(HomeworkStage.TASK, second.state.value.stage)
        assertEquals(TaskStep.ORAL, second.state.value.flow?.step)
        assertTrue(second.state.value.canViewPage)
        assertTrue(history.tasks.isEmpty())
        second.say("пять")
        assertEquals(image, checker.oralCalls.last().source.pageImage)
        assertEquals(TaskStep.WRITE, second.state.value.flow?.step)
    }

    // снимок тетради во время загрузки страницы держится и уходит сразу после неё
    @Test
    fun snimok_tetradi_vo_vremya_zagruzki_stranicy_ne_teryaetsya() {
        useStash = true
        val saved = SavedStateHandle()
        val first = vm(saved)
        first.chooseSubject(Subject.RUSSIAN)
        first.onPagePhoto { PageImage(byteArrayOf(1)) }
        first.say("прочитал")
        first.say("пять")
        first.onWritten()

        stash.loadGate = kotlinx.coroutines.CompletableDeferred()
        val second = vm(saved)
        assertEquals(HomeworkBusy.LOADING_PAGE, second.state.value.busy)
        second.onNotebookPhoto { PageImage(byteArrayOf(9)) }
        assertTrue(checker.notebookCalls.isEmpty())
        stash.loadGate!!.complete(Unit)
        assertEquals(1, checker.notebookCalls.size)
        assertEquals(TaskStep.DONE, second.state.value.flow?.step)
    }

    // снимок тетради вне выбора источника страницей не считается
    @Test
    fun snimok_vne_vybora_istochnika_ne_stanovitsya_stranitsey() {
        val vm = vm().toOral()
        val before = vm.state.value.flow
        vm.onPagePhoto { PageImage(byteArrayOf(1)) }
        assertEquals(HomeworkStage.TASK, vm.state.value.stage)
        assertEquals(before, vm.state.value.flow)
        assertEquals(HomeworkBusy.NONE, vm.state.value.busy)
    }

    // не хватило памяти на фото - понятный текст, шаг сохранён
    @Test
    fun nehvatka_pamyati_na_foto_ponyatnyy_tekst() {
        val vm = vm().toOral()
        vm.say("пять")
        vm.onWritten()
        vm.onNotebookPhoto { throw OutOfMemoryError() }
        assertEquals(UiText.Res(R.string.homework_photo_too_big), vm.state.value.error?.message)
        assertEquals(TaskStep.PHOTO, vm.state.value.flow?.step)

        val page = vm()
        page.chooseSubject(Subject.MATH)
        page.onPagePhoto { throw OutOfMemoryError() }
        assertEquals(UiText.Res(R.string.homework_photo_too_big), page.state.value.error?.message)
        assertEquals(HomeworkStage.SOURCE, page.state.value.stage)
    }

    // ошибка сети озвучивается коротко
    @Test
    fun oshibka_seti_ozvuchivaetsya_korotko() {
        val vm = vm().toOral()
        checker.failNext = AiException(AiException.Kind.NETWORK, "Служба не ответила: превышено время ожидания")
        vm.say("пять")
        assertTrue(output.spoken.contains("Нет интернета. Попроси взрослого проверить связь."))
    }
}
