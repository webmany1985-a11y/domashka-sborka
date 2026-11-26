package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.R
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.diary.DiaryStoreException
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.speech.SpeechEvent
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Критерии 1–5 задачи «Дневник»: экранная часть. «Сегодня» в тестах — понедельник 12.10.2026. */
class DiaryViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val store = FakeDiaryStore()
    private val parser = FakeDiaryParser()
    private val input = FakeSpeechInput()

    private fun vm(saved: SavedStateHandle = SavedStateHandle()) = DiaryViewModel(
        saved, store, parser, input, io = main.dispatcher, today = { "2026-10-12" },
    )

    private val draft = DiaryDraft("2026-10-13", Subject.MATH, "Математика", "страница 34, номер 5", "34", "5")

    private fun DiaryViewModel.say(text: String) {
        startListening()
        input.emit(SpeechEvent.Chunk(text))
        input.emit(SpeechEvent.Stopped)
    }

    // 1: дни и предметы, отметка «проверено»
    @Test
    fun spisok_po_dnyam_s_otmetkoy() {
        store.entries += diaryEntry("a", "2026-10-13", checked = true)
        store.entries += diaryEntry("b", "2026-10-12", Subject.RUSSIAN)
        val vm = vm()
        val s = vm.state.value
        assertFalse(s.loading)
        assertEquals(listOf("2026-10-12", "2026-10-13"), s.days.map { it.date })
        assertEquals(DiaryBucket.TODAY, s.days[0].bucket)
        assertTrue(s.entries.first { it.id == "a" }.checked)
    }

    @Test
    fun karto4ka_otmetit_proverennym_i_snyat() {
        store.entries += diaryEntry("a", "2026-10-13")
        val vm = vm()
        vm.openCard("a")
        assertEquals("a", vm.state.value.selected?.id)
        vm.toggleChecked("a")
        assertTrue(vm.state.value.selected!!.checked)
        vm.toggleChecked("a")
        assertFalse(vm.state.value.selected!!.checked)
        assertEquals(listOf("a" to true, "a" to false), store.checkedCalls)
    }

    @Test
    fun udalenie_cherez_podtverzhdenie() {
        store.entries += diaryEntry("a", "2026-10-13")
        val vm = vm()
        vm.openCard("a")
        vm.askDelete()
        assertTrue(vm.state.value.confirmDelete)
        vm.cancelDelete()
        assertEquals(1, store.entries.size)
        vm.askDelete()
        vm.confirmDelete()
        assertTrue(store.entries.isEmpty())
        assertNull(vm.state.value.selectedId)
        assertTrue(vm.state.value.entries.isEmpty())
    }

    // Сборка 57: время урока без двоеточия (клавиатура набора номера на прошивка) — двоеточие ставится само
    @Test
    fun vremya_bez_dvoetochiya() {
        val vm = DiaryViewModel(SavedStateHandle(), store, parser, input, io = main.dispatcher, today = { "2026-10-16" })
        vm.startManual()
        vm.onFormSubject(Subject.MATH)
        vm.onFormText("упр. 5")
        vm.onFormTime("830")
        assertEquals("8:30", vm.state.value.form?.startTime)
        vm.onFormTime("0830")
        assertEquals("08:30", vm.state.value.form?.startTime)
        vm.saveForm()
        assertNull(vm.state.value.form)
        assertEquals("08:30", store.merges.single().first.single().startTime) // поддельное хранилище время не кладёт — смотрим черновик
    }

    // 2: вписать — день по умолчанию следующий учебный (пятница → понедельник), страница и номер из текста
    @Test
    fun vpisat_den_po_umolchaniyu_i_stranitsa_iz_teksta() {
        val vm = DiaryViewModel(SavedStateHandle(), store, parser, input, io = main.dispatcher, today = { "2026-10-16" })
        vm.startManual()
        assertEquals("2026-10-19", vm.state.value.form?.date)
        vm.onFormSubject(Subject.MATH)
        vm.onFormText("Стр. 34, упр. 5")
        assertEquals("34", vm.state.value.form?.page)
        assertEquals("5", vm.state.value.form?.number)
        vm.saveForm()
        assertNull(vm.state.value.form)
        val saved = store.entries.single()
        assertEquals(DiarySource.MANUAL, saved.source)
        assertEquals("2026-10-19", saved.date)
        assertEquals("Математика", saved.subjectName)
        assertEquals("34", saved.page)
        assertEquals(UiText.Res(R.string.diary_saved), vm.state.value.message)
        assertEquals(1, vm.state.value.entries.size)
    }

    @Test
    fun pravka_stranitsy_rukami_ne_perezapisyvaetsya_tekstom() {
        val vm = vm()
        vm.startManual()
        vm.onFormPage("40")
        vm.onFormText("стр. 34")
        assertEquals("40", vm.state.value.form?.page)
    }

    @Test
    fun vpisat_bez_predmeta_i_teksta_ostavlyaet_formu_s_podskazkoy() {
        val vm = vm()
        vm.startManual()
        vm.saveForm()
        assertEquals(UiText.Res(R.string.diary_form_need_subject), vm.state.value.form?.error)
        vm.onFormSubject(Subject.OTHER)
        vm.saveForm()
        assertEquals(UiText.Res(R.string.diary_form_need_text), vm.state.value.form?.error)
        assertTrue(store.entries.isEmpty())
    }

    @Test
    fun svoy_predmet_sohranyaetsya_pod_svoim_nazvaniem() {
        val vm = vm()
        vm.startManual()
        vm.onFormSubject(Subject.OTHER)
        vm.onFormSubjectName("Музыка")
        vm.onFormText("Выучить песню")
        vm.saveForm()
        assertEquals("Музыка", store.entries.single().subjectName)
    }

    // Сборка 76: при ручном добавлении литература — русская или белорусская
    @Test
    fun literatura_vybiraetsya_russkaya_ili_belorusskaya() {
        val vm = vm()
        vm.startManual()
        vm.onFormSubject(Subject.READING)
        vm.onFormSubjectName(LiteratureNames.BELARUSIAN)
        vm.onFormText("с. 64–65, вывучыць верш")
        vm.saveForm()
        val e = store.entries.single()
        assertEquals(Subject.READING, e.subject)
        assertEquals("Беларуская літаратура", e.subjectName)
        assertTrue(by.semya.domashka.core.reading.ReadingNorm.isLiterature(e.subjectName))
        assertEquals(by.semya.domashka.core.Language.BE, DiaryCheckViewModel.languageOf(e))
        // Правка сохраняет выбор
        vm.startEdit(e.id)
        assertEquals(LiteratureNames.BELARUSIAN, LiteratureNames.selected(vm.state.value.form!!.subjectName))
        // Без выбора — «Литературное чтение», как раньше
        vm.closeForm()
        vm.startManual()
        vm.onFormSubject(Subject.READING)
        vm.onFormText("с. 30, читать")
        vm.saveForm()
        assertEquals("Литературное чтение", store.entries.last().subjectName)
        assertEquals(LiteratureNames.RUSSIAN, LiteratureNames.selected("Русская литература (литературное чтение)"))
    }

    @Test
    fun povtor_togo_zhe_zadaniya_ne_dublirovatsya() {
        val vm = vm()
        repeat(2) {
            vm.startManual()
            vm.onFormSubject(Subject.MATH)
            vm.onFormText("упр. 5")
            vm.saveForm()
        }
        assertEquals(1, store.entries.size)
        assertEquals(UiText.Res(R.string.diary_exists), vm.state.value.message)
    }

    @Test
    fun pravka_zapisi_menyaet_tekst_i_snimaet_otmetku() {
        store.entries += diaryEntry("a", "2026-10-13", checked = true)
        val vm = vm()
        vm.startEdit("a")
        assertEquals("a", vm.state.value.form?.editId)
        vm.onFormText("Новое задание, упр. 7")
        vm.saveForm()
        val e = store.entries.single()
        assertEquals("Новое задание, упр. 7", e.text)
        assertFalse(e.checked)
        assertEquals("7", e.number)
    }

    @Test
    fun pravka_zapisi_iz_schoolsby_delaet_ee_ruchnoy() {
        store.entries += diaryEntry("a", "2026-10-13", source = DiarySource.SCHOOLS_BY)
        val vm = vm()
        vm.startEdit("a")
        vm.onFormText("Поправлено родителем")
        vm.saveForm()
        assertEquals(DiarySource.MANUAL, store.entries.single().source)
    }

    // Б2: правленая запись из schools.by помнит, как её выгрузили — повторная выгрузка её узнаёт
    @Test
    fun pravka_zapisi_schools_by_zapominaet_vygruzhennyy_tekst_i_den() {
        store.entries += diaryEntry("a", "2026-10-13", text = "упр. 5", source = DiarySource.SCHOOLS_BY) // записана до появления полей
        val vm = vm()
        vm.startEdit("a")
        vm.onFormText("упр. 5 и 6")
        vm.saveForm()
        val e = store.entries.single()
        assertEquals(DiarySource.MANUAL, e.source)
        assertEquals("упр. 5 и 6", e.text)
        assertEquals("упр. 5", e.schoolsText)
        assertEquals("2026-10-13", e.schoolsDate)
        assertEquals(listOf("a"), store.updates)
    }

    @Test
    fun pravka_bez_izmeneniy_i_golos_istochnik_ne_menyayut() {
        store.entries += diaryEntry("a", "2026-10-13", source = DiarySource.SCHOOLS_BY)
        store.entries += diaryEntry("v", "2026-10-13", subject = Subject.RUSSIAN, text = "Правило", page = null, number = null, source = DiarySource.VOICE)
        val vm = vm()
        vm.startEdit("a")
        vm.saveForm()
        assertEquals(DiarySource.SCHOOLS_BY, store.entries.first { it.id == "a" }.source)
        vm.startEdit("v")
        vm.onFormText("Правило 2")
        vm.saveForm()
        assertEquals(DiarySource.VOICE, store.entries.first { it.id == "v" }.source)
    }

    @Test
    fun pravka_ne_zatiraet_otmetku_postavlennuyu_poka_forma_byla_otkryta() {
        store.entries += diaryEntry("a", "2026-10-13")
        val vm = vm()
        vm.startEdit("a")
        // из «Домашнего задания» запись отмечена проверенной, пока форма открыта
        store.entries[0] = store.entries[0].copy(checked = true, checkedAt = 5L, outcome = by.semya.domashka.core.homework.TaskOutcome.DONE)
        vm.onFormNumber("6") // текст прежний
        vm.saveForm()
        val e = store.entries.single()
        assertEquals("6", e.number)
        assertTrue(e.checked)
        assertEquals(by.semya.domashka.core.homework.TaskOutcome.DONE, e.outcome)
    }

    // 6 (критерий 9): незаконченная форма переживает пересоздание (поворот, убийство процесса)
    @Test
    fun forma_perezhivaet_peresozdanie() {
        val saved = SavedStateHandle()
        val first = vm(saved)
        first.startManual()
        first.onFormSubject(Subject.RUSSIAN)
        first.onFormText("Правило на с. 57")
        first.shiftFormDate(1)
        val before = first.state.value.form

        val second = vm(saved)
        assertEquals(before, second.state.value.form)
        assertEquals("57", second.state.value.form?.page)
    }

    @Test
    fun otkrytaya_kartochka_perezhivaet_peresozdanie() {
        store.entries += diaryEntry("a", "2026-10-13")
        val saved = SavedStateHandle()
        vm(saved).openCard("a")
        assertEquals("a", vm(saved).state.value.selected?.id)
    }

    // 3: голос — распознанное показывается на подтверждение, в дневник попадает после него
    @Test
    fun golos_podtverzhdenie_i_zapis() {
        parser.result = listOf(draft)
        val vm = vm()
        vm.say("по математике страница тридцать четыре номер пять")
        assertEquals(listOf("по математике страница тридцать четыре номер пять" to "2026-10-12"), parser.speech)
        val p = vm.state.value.proposal!!
        assertEquals(DiarySource.VOICE, p.source)
        assertEquals("по математике страница тридцать четыре номер пять", p.heard)
        assertTrue(store.entries.isEmpty())

        vm.confirmProposal()
        assertNull(vm.state.value.proposal)
        assertEquals(DiarySource.VOICE, store.merges.single().second)
        assertEquals(UiText.Res(R.string.diary_merge_result, listOf(1, 0, 0)), vm.state.value.message)
        assertEquals(1, vm.state.value.entries.size)
    }

    @Test
    fun golos_ne_rasslyshal_model_ne_zovetsya() {
        val vm = vm()
        vm.startListening()
        input.emit(SpeechEvent.Stopped)
        assertEquals(UiText.Res(R.string.answer_not_heard), vm.state.value.message)
        assertTrue(parser.speech.isEmpty())
    }

    @Test
    fun golos_nichego_ne_naydeno_soobschenie() {
        parser.result = emptyList()
        val vm = vm()
        vm.say("привет")
        assertNull(vm.state.value.proposal)
        assertEquals(UiText.Res(R.string.diary_none_found), vm.state.value.message)
    }

    @Test
    fun golos_sboy_modeli_povtor() {
        parser.failNext = AiException(AiException.Kind.NETWORK, "Нет связи")
        parser.result = listOf(draft)
        val vm = vm()
        vm.say("математика")
        assertEquals(UiText.Raw("Нет связи"), vm.state.value.error?.message)
        vm.retry()
        assertNotNull(vm.state.value.proposal)
        assertNull(vm.state.value.error)
    }

    // 4: фото — задания на подтверждение, правка и удаление перед сохранением
    @Test
    fun foto_pravka_i_udalenie_pered_sohraneniem() {
        val second = DiaryDraft("2026-10-13", Subject.RUSSIAN, "Русский язык", "упр. 3", null, null)
        parser.result = listOf(draft, second)
        val vm = vm()
        vm.onPhoto { PageImage(byteArrayOf(1)) }
        assertEquals(2, vm.state.value.proposal!!.drafts.size)
        assertEquals(DiarySource.PHOTO, vm.state.value.proposal!!.source)
        // страница и номер, не выделенные моделью, берутся из текста
        assertEquals("3", vm.state.value.proposal!!.drafts[1].number)

        vm.editDraft(0)
        vm.onFormText("страница 35, номер 6")
        vm.saveForm()
        assertEquals("35", vm.state.value.proposal!!.drafts[0].page)
        assertNull(vm.state.value.form)
        assertTrue(store.entries.isEmpty())

        vm.removeDraft(1)
        vm.confirmProposal()
        val e = store.entries.single()
        assertEquals("страница 35, номер 6", e.text)
        assertEquals(DiarySource.PHOTO, e.source)
    }

    // Сборка 55: задание с фото без даты — к ближайшему уроку предмета в дневнике; с датой — как указано
    @Test
    fun foto_bez_daty_na_urok_po_raspisaniyu() {
        // понедельник 12.10; человек и мир — только в среду 14.10
        store.entries += by.semya.domashka.core.diary.DiaryEntry(
            "u", "2026-10-14", Subject.OTHER, "Человек и мир", "", source = DiarySource.SCHOOLS_BY, createdAt = 1L, lessonNumber = 3,
        )
        parser.result = listOf(
            DiaryDraft("2026-10-13", Subject.OTHER, "Человек и мир", "стр. 44", dateGiven = false),
            DiaryDraft("2026-10-13", Subject.OTHER, "Человек и мир", "на завтра стр. 45", dateGiven = true),
            DiaryDraft("2026-10-13", Subject.MATH, "Математика", "№ 3", dateGiven = false),
        )
        val vm = vm()
        vm.onPhoto { PageImage(byteArrayOf(1)) }
        val drafts = vm.state.value.proposal!!.drafts
        assertEquals(listOf("2026-10-14", "2026-10-13", "2026-10-13"), drafts.map { it.date })
        // перед сохранением день правится (К5)
        vm.editDraft(0)
        vm.onFormDate("2026-10-15")
        vm.saveForm()
        assertEquals("2026-10-15", vm.state.value.proposal!!.drafts[0].date)
    }

    @Test
    fun foto_slishkom_bolshoe_ponyatnyy_tekst() {
        val vm = vm()
        vm.onPhoto { throw OutOfMemoryError() }
        assertEquals(UiText.Res(R.string.homework_photo_too_big), vm.state.value.error?.message)
    }

    // 5: schools.by — по разметке без модели; не узнана — текст страницы модели; повтор не дублирует
    @Test
    fun schools_po_razmetke_bez_modeli_i_bez_dubley() = kotlinx.coroutines.test.runTest {
        val vm = DiaryViewModel(
            SavedStateHandle(), store, parser, input, io = main.dispatcher, today = { "2026-10-12" },
            parseSchools = { _, _ -> listOf(draft) },
        )
        vm.openSchools()
        vm.exportSchools({ "<html/>" }, { error("текст не нужен") })
        assertTrue(parser.pageTexts.isEmpty())
        assertEquals(DiarySource.SCHOOLS_BY, vm.state.value.proposal!!.source)
        vm.confirmProposal()
        assertFalse(vm.state.value.schoolsOpen)
        assertEquals(UiText.Res(R.string.diary_merge_result, listOf(1, 0, 0)), vm.state.value.message)

        vm.openSchools()
        vm.exportSchools({ "<html/>" }, { null })
        vm.confirmProposal()
        assertEquals(1, store.entries.size)
        assertEquals(UiText.Res(R.string.diary_merge_result, listOf(0, 0, 1)), vm.state.value.message)
    }

    @Test
    fun schools_razmetka_ne_uznana_tekst_idet_modeli() {
        parser.result = listOf(draft)
        val vm = DiaryViewModel(
            SavedStateHandle(), store, parser, input, io = main.dispatcher, today = { "2026-10-12" },
            parseSchools = { _, _ -> null },
        )
        vm.exportSchools({ "<html/>" }, { "Понедельник, 12 октября. Математика: стр. 34" })
        assertEquals(listOf("Понедельник, 12 октября. Математика: стр. 34" to "2026-10-12"), parser.pageTexts)
        assertNotNull(vm.state.value.proposal)
    }

    @Test
    fun schools_pustaya_stranitsa_ponyatnaya_oshibka() {
        val vm = DiaryViewModel(
            SavedStateHandle(), store, parser, input, io = main.dispatcher, today = { "2026-10-12" },
            parseSchools = { _, _ -> null },
        )
        vm.exportSchools({ null }, { "  " })
        assertEquals(UiText.Res(R.string.diary_schools_empty_page), vm.state.value.error?.message)
        assertTrue(parser.pageTexts.isEmpty())
    }

    // сбой записи — понятное сообщение, а не падение
    @Test
    fun sboy_hranilischa_soobschenie() {
        val vm = vm()
        vm.startManual()
        vm.onFormSubject(Subject.MATH)
        vm.onFormText("упр. 1")
        store.failNext = DiaryStoreException("Не удалось записать дневник")
        vm.saveForm()
        assertEquals(UiText.Raw("Не удалось записать дневник"), vm.state.value.error?.message)
        assertNotNull(vm.state.value.form)
    }

    // ссылка JARVIS без непроверенных: дневник с сообщением (один раз)
    @Test
    fun argument_noChecks_pokazyvaet_soobschenie_odin_raz() {
        val saved = SavedStateHandle(mapOf(DiaryViewModel.ARG_NO_CHECKS to true))
        val first = vm(saved)
        assertEquals(UiText.Res(R.string.diary_nothing_to_check), first.state.value.message)
        assertNull(vm(saved).state.value.message)
    }

    @Test
    fun nazad_idet_po_shagam() {
        store.entries += diaryEntry("a", "2026-10-13")
        val vm = vm()
        vm.openCard("a")
        vm.startEdit("a")
        assertTrue(vm.onBack())
        assertNull(vm.state.value.form)
        assertTrue(vm.onBack())
        assertNull(vm.state.value.selectedId)
        assertFalse(vm.onBack())
    }
}
