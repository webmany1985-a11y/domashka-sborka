package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.AnswerVerdict
import by.semya.domashka.core.ai.PageContent
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.lesson.QuestionResult
import by.semya.domashka.core.lesson.QuestionSource
import by.semya.domashka.core.lesson.QuestionStep
import by.semya.domashka.core.reading.ReadingResult
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.ui.LessonSession
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReadingViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val assistant = FakeAssistant()
    private val input = FakeSpeechInput()
    private val output = FakeSpeechOutput()
    private val history = FakeHistory()
    private val settings = FakeSettings(Settings(childName = "Иван"))
    private val session = LessonSession()

    private var clockNow = 1_000_000L
    private val alignerCalls = mutableListOf<Triple<String, List<String>, Long>>()
    private var counter = 0

    private fun vm(saved: SavedStateHandle = SavedStateHandle()) = ReadingViewModel(
        savedState = saved,
        assistant = assistant,
        speechInput = input,
        speechOutput = output,
        historyStore = history,
        settings = settings,
        session = session,
        aligner = { text, chunks, ms ->
            alignerCalls += Triple(text, chunks, ms)
            markedResult(ms)
        },
        clock = { clockNow },
        newId = { "занятие-${++counter}" },
        io = main.dispatcher,
    )

    private val image = PageImage(byteArrayOf(1, 2, 3))

    /** Фото → правка → «Читаю» → прочитано и итог. */
    private fun ReadingViewModel.readThrough(chunks: List<String> = listOf("жили были дед да баба")) {
        recognize { image }
        startReading()
        input.emit(SpeechEvent.Listening)
        chunks.forEach { input.emit(SpeechEvent.Chunk(it)) }
        clockNow += 80_000
        finishReading()
        input.emit(SpeechEvent.Stopped)
    }

    // ---- шаги чтения -------------------------------------------------------

    // фото распознано - текст, язык и вопросы со страницы на шаге правки
    @Test
    fun foto_raspoznano_tekst_yazyk_i_voprosy_so_stranicy() {
        assistant.page = { PageContent("Мама мыла раму.", listOf("Что мыла мама?"), Language.BE) }
        val vm = vm()
        assertEquals(ReadingStep.PHOTO, vm.state.value.step)
        assertEquals("Иван", vm.state.value.childName)

        vm.recognize { image }

        val s = vm.state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals("Мама мыла раму.", s.text)
        assertEquals(Language.BE, s.language)
        assertEquals(listOf("Что мыла мама?"), s.pageQuestions)
        assertFalse(s.recognizing)
        assertEquals(listOf(image), assistant.recognizeCalls)
    }

    // текст можно поправить и сменить язык вручную
    @Test
    fun tekst_mozhno_popravit_i_smenit_yazyk_vruchnuyu() {
        val vm = vm()
        vm.recognize { image }
        vm.onTextChange("Жили-были дед и баба.")
        vm.onLanguageChange(Language.BE)
        assertEquals("Жили-были дед и баба.", vm.state.value.text)
        assertEquals(Language.BE, vm.state.value.language)
    }

    // весь путь - чтение, результат с отзывом, вопросы, итог, запись в историю
    @Test
    fun ves_put_chtenie_rezultat_s_otzyvom_voprosy_itog() {
        val vm = vm()
        vm.readThrough()

        // Чтение: микрофон включён в длинном режиме на языке занятия
        assertEquals(listOf(Language.RU to true), input.starts)
        var s = vm.state.value
        assertEquals(ReadingStep.RESULT, s.step)
        assertEquals(80_000L, s.result?.durationMs)
        assertEquals("Хорошо читаешь!", s.feedback)
        assertEquals(listOf("Хорошо читаешь!"), output.spoken)

        vm.goToQuestions()
        s = vm.state.value
        assertEquals(ReadingStep.QUESTIONS, s.step)
        assertEquals(QuestionSource.PAGE, s.flow?.source)
        assertEquals("Кто жил в избушке?", s.shownQuestion)
        assertEquals("Кто жил в избушке?", output.spoken.last())
        assertTrue(assistant.makeQuestionsCalls.isEmpty())

        vm.startAnswer()
        input.emit(SpeechEvent.Chunk("дед и баба"))
        input.emit(SpeechEvent.Stopped)
        assertTrue(vm.state.value.lastStep is QuestionStep.Praise)
        assertEquals("дед и баба", vm.state.value.spokenAnswer)
        assertEquals("Верно!", output.spoken.last())

        vm.nextQuestion()
        assertEquals(ReadingStep.DONE, vm.state.value.step)

        // История: одна запись со всем занятием
        assertEquals(1, history.records.size)
        val r = history.records.single()
        assertEquals("занятие-1", r.id)
        assertEquals("Жили-были дед да баба.", r.text)
        assertEquals(Language.RU, r.language)
        assertNotNull(r.reading)
        assertEquals("Хорошо читаешь!", r.feedback)
        assertEquals(QuestionSource.PAGE, r.questionSource)
        assertEquals(listOf(QuestionResult.CORRECT), r.questions.map { it.result })
        assertEquals(1_000_000L, r.startedAt)
    }

    // длинное чтение с паузами - все фрагменты уходят в сверку, чтение не обрывается
    @Test
    fun dlinnoe_chtenie_s_pauzami_vse_fragmenty_uhodyat_v() {
        val vm = vm()
        vm.recognize { image }
        vm.startReading()
        input.emit(SpeechEvent.Chunk("жили были"))
        input.emit(SpeechEvent.Partial("дед"))
        assertEquals("дед", vm.state.value.partial)
        // Пауза кончилась, распознаватель сам перезапустился — экран всё ещё на чтении
        assertEquals(ReadingStep.READING, vm.state.value.step)
        input.emit(SpeechEvent.Chunk("дед да баба"))
        clockNow += 45_000
        vm.finishReading()
        input.emit(SpeechEvent.Stopped)

        val call = alignerCalls.single()
        assertEquals("Жили-были дед да баба.", call.first)
        assertEquals(listOf("жили были", "дед да баба"), call.second)
        assertEquals(45_000L, call.third)
        assertEquals(1, input.stops)
    }

    // последний фрагмент не пришёл - итог подводится по таймеру
    @Test
    fun posledniy_fragment_ne_prishel_itog_podvoditsya_po_taymeru() {
        val vm = vm()
        vm.recognize { image }
        vm.startReading()
        input.emit(SpeechEvent.Chunk("жили были дед"))
        vm.finishReading()
        assertEquals(ReadingStep.READING, vm.state.value.step)
        main.dispatcher.scheduler.advanceTimeBy(3_001)
        assertEquals(ReadingStep.RESULT, vm.state.value.step)
    }

    // ничего не услышано - возврат к тексту с подсказкой, чтение не сохраняется
    @Test
    fun nichego_ne_uslyshano_vozvrat_k_tekstu_s_podskazkoy() {
        val vm = vm()
        vm.readThrough(chunks = listOf("  "))
        val s = vm.state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals(UiText.Res(R.string.reading_nothing_heard), s.notice)
        assertTrue(alignerCalls.isEmpty())
        vm.leave()
        assertTrue(history.records.isEmpty())
    }

    // сбой микрофона на чтении - сообщение, повтор продолжает с сохранёнными фрагментами
    @Test
    fun sboy_mikrofona_na_chtenii_soobschenie_povtor_prodolzhaet_s() {
        val vm = vm()
        vm.recognize { image }
        vm.startReading()
        input.emit(SpeechEvent.Chunk("жили были"))
        input.emit(SpeechEvent.Failed("Нет службы распознавания речи"))

        assertEquals(UiText.Raw("Нет службы распознавания речи"), vm.state.value.error?.message)
        vm.retry()
        assertNull(vm.state.value.error)
        assertEquals(2, input.starts.size)

        input.emit(SpeechEvent.Chunk("дед да баба"))
        vm.finishReading()
        input.emit(SpeechEvent.Stopped)
        assertEquals(listOf("жили были", "дед да баба"), alignerCalls.single().second)
    }

    // ---- ошибки ------------------------------------------------------------

    // ошибка распознавания страницы - состояние ошибки, повтор без повторного чтения файла
    @Test
    fun oshibka_raspoznavaniya_stranicy_sostoyanie_oshibki_povtor_bez_povtornogo() {
        var failures = 1
        assistant.page = {
            if (failures-- > 0) throw AiException(AiException.Kind.NETWORK, "Нет связи с интернетом")
            PageContent("Текст.", emptyList(), Language.RU)
        }
        var loads = 0
        val vm = vm()
        vm.recognize { loads++; image }

        var s = vm.state.value
        assertEquals(ReadingStep.PHOTO, s.step)
        assertFalse(s.recognizing)
        assertEquals(UiText.Raw("Нет связи с интернетом"), s.error?.message)
        assertTrue(s.error!!.canRetry)

        vm.retry()
        s = vm.state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals("Текст.", s.text)
        assertNull(s.error)
        assertEquals(1, loads)
    }

    // нет ключа - просьба к родителю, а не текст исключения
    @Test
    fun net_klyucha_prosba_k_roditelyu_a_ne_tekst() {
        assistant.page = { throw AiException(AiException.Kind.NO_KEY, "key is missing") }
        val vm = vm()
        vm.recognize { image }
        assertEquals(UiText.Res(R.string.error_no_key), vm.state.value.error?.message)
    }

    // непредвиденный сбой не роняет экран
    @Test
    fun nepredvidennyy_sboy_ne_ronyaet_ekran() {
        assistant.page = { throw IllegalStateException("секрет в тексте") }
        val vm = vm()
        vm.recognize { image }
        assertEquals(UiText.Res(R.string.error_unknown), vm.state.value.error?.message)
    }

    // на фото нет текста - остаёмся на выборе страницы с подсказкой
    @Test
    fun na_foto_net_teksta_ostaemsya_na_vybore_stranicy() {
        assistant.page = { PageContent("  ", emptyList(), Language.RU) }
        val vm = vm()
        vm.recognize { image }
        assertEquals(ReadingStep.PHOTO, vm.state.value.step)
        assertEquals(UiText.Res(R.string.reading_page_empty), vm.state.value.notice)
    }

    // ошибка отзыва показывается, к вопросам перейти можно
    @Test
    fun oshibka_otzyva_pokazyvaetsya_k_voprosam_pereyti_mozhno() {
        var fail = true
        assistant.feedback = {
            if (fail) throw AiException(AiException.Kind.RATE_LIMIT, "Служба занята")
            "Молодец!"
        }
        val vm = vm()
        vm.readThrough()
        assertEquals(ReadingStep.RESULT, vm.state.value.step)
        assertEquals(UiText.Raw("Служба занята"), vm.state.value.error?.message)
        assertFalse(vm.state.value.feedbackLoading)

        fail = false
        vm.retry()
        assertEquals("Молодец!", vm.state.value.feedback)
        assertEquals("Молодец!", output.spoken.last())
    }

    // ---- язык и голос ------------------------------------------------------

    // белорусская речь не поддерживается - явное сообщение, микрофон не включается
    @Test
    fun belorusskaya_rech_ne_podderzhivaetsya_yavnoe_soobschenie_mikrofon_ne() {
        assistant.page = { PageContent("Мама мыла раму.", emptyList(), Language.BE) }
        input.support = LanguageSupport.NOT_SUPPORTED
        val vm = vm()
        vm.recognize { image }
        vm.startReading()

        val s = vm.state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals(UiText.Res(R.string.reading_not_supported_be), s.notice)
        assertTrue(input.starts.isEmpty())
    }

    // после сообщения о языке можно пропустить чтение и перейти к вопросам, вопросы по тексту
    @Test
    fun posle_soobscheniya_o_yazyke_mozhno_propustit_chtenie_i() {
        assistant.page = { PageContent("Мама мыла раму.", emptyList(), Language.BE) }
        input.support = LanguageSupport.NOT_SUPPORTED
        val vm = vm()
        vm.recognize { image }
        vm.startReading()
        vm.goToQuestions()

        val s = vm.state.value
        assertEquals(ReadingStep.QUESTIONS, s.step)
        assertEquals(QuestionSource.GENERATED, s.flow?.source)
        assertEquals(listOf(Triple("Мама мыла раму.", Language.BE, 3)), assistant.makeQuestionsCalls)
        assertEquals(3, s.flow?.questions?.size)
    }

    // статус UNKNOWN - всё равно пробуем слушать
    @Test
    fun status_unknown_vse_ravno_probuem_slushat() {
        input.support = LanguageSupport.UNKNOWN
        val vm = vm()
        vm.recognize { image }
        vm.startReading()
        assertEquals(ReadingStep.READING, vm.state.value.step)
        assertEquals(1, input.starts.size)
    }

    // нет голоса для языка - сообщение и текст на экране, речь не вызывается
    @Test
    fun net_golosa_dlya_yazyka_soobschenie_i_tekst_na() {
        output.support = LanguageSupport.NOT_SUPPORTED
        val vm = vm()
        vm.readThrough()
        assertEquals("Хорошо читаешь!", vm.state.value.feedback)
        assertEquals(UiText.Res(R.string.voice_not_supported_ru), vm.state.value.voiceNotice)
        assertTrue(output.spoken.isEmpty())
    }

    // отказ в микрофоне - понятное сообщение
    @Test
    fun otkaz_v_mikrofone_ponyatnoe_soobschenie() {
        val vm = vm()
        vm.onMicDenied()
        assertEquals(UiText.Res(R.string.mic_denied), vm.state.value.notice)
    }

    // ---- вопросы и подсказки -----------------------------------------------

    private fun ReadingViewModel.answerWith(text: String) {
        startAnswer()
        input.emit(SpeechEvent.Chunk(text))
        input.emit(SpeechEvent.Stopped)
    }

    // вопросы по тексту - три штуки, если на странице их нет
    @Test
    fun voprosy_po_tekstu_tri_shtuki_esli_na_stranice() {
        assistant.page = { PageContent("Текст.", emptyList(), Language.RU) }
        val vm = vm()
        vm.recognize { image }
        vm.goToQuestions()
        assertEquals(listOf(Triple("Текст.", Language.RU, 3)), assistant.makeQuestionsCalls)
        assertEquals(QuestionSource.GENERATED, vm.state.value.flow?.source)
        assertEquals("Вопрос один?", output.spoken.last())
    }

    // неверный ответ - две подсказки, затем переход дальше с отметкой
    @Test
    fun nevernyy_otvet_dve_podskazki_zatem_perehod_dalshe_s() {
        assistant.verdicts += AnswerVerdict(false, "Посмотри в первой строке.")
        assistant.verdicts += AnswerVerdict(false, "Ищи рядом со словом «дед».")
        assistant.verdicts += AnswerVerdict(false, "Пойдём дальше.")
        assistant.page = { PageContent("Текст.", listOf("Первый?", "Второй?"), Language.RU) }
        val vm = vm()
        vm.recognize { image }
        vm.goToQuestions()

        vm.answerWith("не знаю")
        var step = vm.state.value.lastStep
        assertEquals(QuestionStep.Hint("Посмотри в первой строке.", 1), step)
        assertEquals("Посмотри в первой строке.", output.spoken.last())
        assertFalse(vm.state.value.answerSettled)
        assertEquals("Первый?", vm.state.value.shownQuestion)

        vm.answerWith("может быть баба")
        step = vm.state.value.lastStep
        assertEquals(QuestionStep.Hint("Ищи рядом со словом «дед».", 2), step)

        vm.answerWith("не помню")
        assertEquals(QuestionStep.MoveOn("Пойдём дальше."), vm.state.value.lastStep)
        assertTrue(vm.state.value.answerSettled)
        // Пока не нажато «Следующий вопрос», на экране ещё старый вопрос
        assertEquals("Первый?", vm.state.value.shownQuestion)

        // Модель получала число уже данных подсказок: 0, 1, 2
        assertEquals(listOf(0, 1, 2), assistant.hintsGivenSeen)

        vm.nextQuestion()
        assertEquals("Второй?", vm.state.value.shownQuestion)
        assertNull(vm.state.value.lastStep)
        assertEquals("Второй?", output.spoken.last())

        vm.answerWith("баба")
        vm.nextQuestion()
        assertEquals(ReadingStep.DONE, vm.state.value.step)

        val outcomes = history.records.single().questions
        assertEquals(listOf(QuestionResult.NOT_ANSWERED, QuestionResult.CORRECT), outcomes.map { it.result })
        assertEquals(listOf("не знаю", "может быть баба", "не помню"), outcomes[0].answers)
        assertEquals(2, outcomes[0].hintsUsed)
    }

    // верный ответ после подсказки отмечается отдельно
    @Test
    fun vernyy_otvet_posle_podskazki_otmechaetsya_otdelno() {
        assistant.verdicts += AnswerVerdict(false, "Посмотри внимательнее.")
        val vm = vm()
        vm.recognize { image }
        vm.goToQuestions()
        vm.answerWith("кошка")
        vm.answerWith("дед")
        vm.nextQuestion()
        assertEquals(ReadingStep.DONE, vm.state.value.step)
        assertEquals(QuestionResult.CORRECT_AFTER_HINT, history.records.single().questions.single().result)
    }

    // ответ не расслышан - подсказка, вердикт не запрашивается
    @Test
    fun otvet_ne_rasslyshan_podskazka_verdikt_ne_zaprashivaetsya() {
        val vm = vm()
        vm.recognize { image }
        vm.goToQuestions()
        vm.startAnswer()
        input.emit(SpeechEvent.Stopped)
        assertEquals(UiText.Res(R.string.answer_not_heard), vm.state.value.notice)
        assertTrue(assistant.answersSeen.isEmpty())
        assertFalse(vm.state.value.answerListening)
    }

    // ответ голосом - беззвучный запасной путь через частичный текст
    @Test
    fun otvet_golosom_bezzvuchnyy_zapasnoy_put_cherez_chastichnyy_tekst() {
        val vm = vm()
        vm.recognize { image }
        vm.goToQuestions()
        vm.startAnswer()
        input.emit(SpeechEvent.Partial("дед"))
        assertEquals("дед", vm.state.value.answerPartial)
        input.emit(SpeechEvent.Stopped)
        assertEquals(listOf("дед"), assistant.answersSeen)
    }

    // ошибка проверки ответа - повтор отправляет тот же ответ
    @Test
    fun oshibka_proverki_otveta_povtor_otpravlyaet_tot_zhe_otvet() {
        assistant.failCheck = AiException(AiException.Kind.NETWORK, "Нет связи с интернетом")
        val vm = vm()
        vm.recognize { image }
        vm.goToQuestions()
        vm.answerWith("дед")

        assertEquals(UiText.Raw("Нет связи с интернетом"), vm.state.value.error?.message)
        assertFalse(vm.state.value.checking)
        assertNull(vm.state.value.lastStep)

        assistant.failCheck = null
        vm.retry()
        assertTrue(vm.state.value.lastStep is QuestionStep.Praise)
        assertEquals(listOf("дед", "дед"), assistant.answersSeen)
    }

    // ответ на языке без распознавания - сообщение вместо микрофона
    @Test
    fun otvet_na_yazyke_bez_raspoznavaniya_soobschenie_vmesto_mikrofona() {
        val vm = vm()
        vm.recognize { image }
        vm.goToQuestions()
        input.support = LanguageSupport.NOT_SUPPORTED
        vm.startAnswer()
        assertEquals(UiText.Res(R.string.answer_not_supported_ru), vm.state.value.notice)
        assertTrue(input.starts.isEmpty())
    }

    // ---- история и выход ---------------------------------------------------

    // выход на середине вопросов сохраняет чтение и уже отвеченные вопросы
    @Test
    fun vyhod_na_seredine_voprosov_sohranyaet_chtenie_i_uzhe() {
        assistant.page = { PageContent("Текст.", listOf("Первый?", "Второй?"), Language.RU) }
        val vm = vm()
        vm.readThrough()
        vm.goToQuestions()
        vm.answerWith("ответ")
        vm.nextQuestion()
        vm.leave()

        val r = history.records.single()
        assertNotNull(r.reading)
        assertEquals(1, r.questions.size)
        // Повторный выход или завершение не дублируют запись
        vm.leave()
        assertEquals(1, history.records.size)
    }

    // выход без чтения и без ответов ничего не сохраняет
    @Test
    fun vyhod_bez_chteniya_i_bez_otvetov_nichego_ne() {
        val vm = vm()
        vm.recognize { image }
        vm.leave()
        assertTrue(history.records.isEmpty())
    }

    // выход после чтения без вопросов сохраняет чтение
    @Test
    fun vyhod_posle_chteniya_bez_voprosov_sohranyaet_chtenie() {
        val vm = vm()
        vm.readThrough()
        vm.leave()
        val r = history.records.single()
        assertNotNull(r.reading)
        assertTrue(r.questions.isEmpty())
    }

    // история не записалась - ошибка и повтор, дубля нет
    @Test
    fun istoriya_ne_zapisalas_oshibka_i_povtor_dublya_net() {
        history.failOnAdd = IllegalStateException("диск")
        val vm = vm()
        vm.readThrough()
        vm.leave()
        assertEquals(UiText.Res(R.string.error_save), vm.state.value.error?.message)
        assertFalse(vm.state.value.saved)

        history.failOnAdd = null
        vm.retry()
        assertEquals(1, history.records.size)
    }

    // ---- общее ---------------------------------------------------------------

    // занятие передаётся в беседу как TaskContext
    @Test
    fun zanyatie_peredaetsya_v_besedu_kak_taskcontext() {
        val vm = vm()
        vm.recognize { image }
        vm.goToQuestions()
        val task = session.task.value
        assertEquals("Жили-были дед да баба.", task.text)
        assertEquals(listOf("Кто жил в избушке?"), task.questions)
        assertEquals(Language.RU, task.language)
    }

    // текст и язык переживают пересоздание процесса через SavedStateHandle
    @Test
    fun tekst_i_yazyk_perezhivayut_peresozdanie_processa_cherez_savedstatehandle() {
        val saved = SavedStateHandle()
        val first = vm(saved)
        first.recognize { image }
        first.onTextChange("Поправленный текст.")
        first.onLanguageChange(Language.BE)

        val second = vm(saved)
        assertEquals(ReadingStep.EDIT, second.state.value.step)
        assertEquals("Поправленный текст.", second.state.value.text)
        assertEquals(Language.BE, second.state.value.language)
    }

    // ввод текста вручную без фото
    @Test
    fun vvod_teksta_vruchnuyu_bez_foto() {
        val vm = vm()
        vm.enterTextManually()
        assertEquals(ReadingStep.EDIT, vm.state.value.step)
        vm.onTextChange("Лето.")
        vm.startReading()
        assertEquals(ReadingStep.READING, vm.state.value.step)
    }

    // Новое фото после сбоя распознаётся заново, а не подменяется старым снимком
    @Test
    fun new_photo_after_failure_is_not_replaced_by_cached_image() {
        val first = PageImage(byteArrayOf(1))
        val second = PageImage(byteArrayOf(2))
        var fail = true
        assistant.page = {
            if (fail) throw AiException(AiException.Kind.NETWORK, "Нет связи")
            PageContent("Текст.", emptyList(), Language.RU)
        }
        val vm = vm()
        vm.recognize { first }
        fail = false
        vm.recognize { second }
        assertEquals(listOf(first, second), assistant.recognizeCalls)
    }

    // «Попробовать всё равно»: телефон сказал НЕТ, но микрофон запускается; отказ службы — окончательное сообщение
    @Test
    fun try_anyway_starts_reading_and_failure_gives_final_message() {
        assistant.page = { PageContent("Мама мыла раму.", emptyList(), Language.BE) }
        input.support = LanguageSupport.NOT_SUPPORTED
        val vm = vm()
        vm.recognize { image }
        vm.startReading()
        assertTrue(vm.state.value.canTryAnyway)
        assertTrue(input.starts.isEmpty())

        vm.startReadingAnyway()
        assertEquals(listOf(Language.BE to true), input.starts)
        assertEquals(ReadingStep.READING, vm.state.value.step)

        input.emit(SpeechEvent.Failed("Язык не поддерживается"))
        val s = vm.state.value
        assertEquals(ReadingStep.EDIT, s.step)
        assertEquals(UiText.Res(R.string.reading_not_supported_be), s.notice)
        assertFalse(s.canTryAnyway)
        assertFalse(s.error!!.canRetry)
    }

    // Если попытка вопреки ответу телефона сработала, чтение идёт обычно
    @Test
    fun try_anyway_success_reads_normally() {
        input.support = LanguageSupport.NOT_SUPPORTED
        val vm = vm()
        vm.recognize { image }
        vm.startReadingAnyway()
        input.emit(SpeechEvent.Chunk("жили были"))
        vm.finishReading()
        input.emit(SpeechEvent.Stopped)
        assertEquals(ReadingStep.RESULT, vm.state.value.step)
    }

    // «Другая страница» начинает новое занятие: время в истории не наследуется
    @Test
    fun new_page_resets_lesson_start_time() {
        val vm = vm()
        vm.readThrough()
        vm.newPage()
        clockNow += 3_600_000
        val second = clockNow
        vm.readThrough()
        vm.leave()
        assertEquals(second, history.records.single().startedAt)
    }

    // Ошибка чтения файла с понятным текстом показывается как есть
    @Test
    fun photo_io_error_text_is_shown() {
        val vm = vm()
        vm.recognize { throw java.io.IOException("Не удалось открыть фото") }
        assertEquals(UiText.Raw("Не удалось открыть фото"), vm.state.value.error?.message)
        assertFalse(vm.state.value.recognizing)
    }
}
