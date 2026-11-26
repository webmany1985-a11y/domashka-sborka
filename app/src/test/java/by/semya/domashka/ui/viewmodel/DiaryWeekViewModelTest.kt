package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.speech.SpeechEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Дневник-неделя: листание, переход по нажатию, поля урока, ученики. «Сегодня» — понедельник 12.10.2026. */
class DiaryWeekViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val store = FakeDiaryStore()
    private val parser = FakeDiaryParser()
    private val input = FakeSpeechInput()

    private fun vm(saved: SavedStateHandle = SavedStateHandle(), pupils: FakePupilStore? = null, diary: by.semya.domashka.core.diary.DiaryStore = store) =
        DiaryViewModel(saved, diary, parser, input, io = main.dispatcher, today = { "2026-10-12" }, pupils = pupils)

    private fun lesson(id: String, date: String, n: Int?, text: String = "", mark: String? = null, time: String? = null) =
        DiaryEntry(
            id, date, Subject.MATH, Subject.MATH.title, text, null, null, DiarySource.SCHOOLS_BY, 1L,
            lessonNumber = n, startTime = time, mark = mark,
        )

    // 5: неделя пн–сб, строки уроков по номеру
    @Test
    fun nedelya_po_dnyam_i_nomeram_urokov() {
        store.entries += lesson("b", "2026-10-12", 2, "с. 5", mark = "9", time = "09:25")
        store.entries += lesson("a", "2026-10-12", 1, "")
        val s = vm().state.value
        assertEquals("2026-10-12", s.weekMonday)
        assertEquals(6, s.week.days.size)
        assertEquals(listOf("a", "b"), s.week.days[0].lessons.map { it.id })
        assertTrue(s.isCurrentWeek)
    }

    // 5: листание недель и возврат к этой
    @Test
    fun listanie_nedel_i_eta_nedelya() {
        store.entries += lesson("n", "2026-10-19", 1, "с. 7")
        val vm = vm()
        vm.nextWeek()
        assertEquals("2026-10-19", vm.state.value.weekMonday)
        assertFalse(vm.state.value.isCurrentWeek)
        assertEquals(listOf("n"), vm.state.value.week.days[0].lessons.map { it.id })
        vm.nextWeek()
        vm.previousWeek()
        vm.previousWeek()
        assertEquals("2026-10-12", vm.state.value.weekMonday)
        vm.previousWeek()
        assertEquals("2026-10-05", vm.state.value.weekMonday)
        vm.thisWeek()
        assertEquals("2026-10-12", vm.state.value.weekMonday)
    }

    @Test
    fun nedelya_perezhivaet_povorot() {
        val saved = SavedStateHandle()
        val vm = vm(saved)
        vm.nextWeek()
        assertEquals("2026-10-19", vm(SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })).state.value.weekMonday)
    }

    // 7: нажатие на строку с заданием — к проверке; без задания — никуда
    @Test
    fun nazhatie_na_zadanie_vedet_k_proverke_a_na_uroku_bez_zadaniya_net() {
        store.entries += lesson("hw", "2026-10-12", 1, "с. 34, упр. 5")
        store.entries += lesson("none", "2026-10-12", 2, "", mark = "8")
        val vm = vm()
        assertEquals("hw", vm.tapTarget("hw"))
        assertNull(vm.tapTarget("none"))
        assertNull(vm.tapTarget("нет такой"))
    }

    // 6: запись любым способом попадает в сетку недели
    @Test
    fun zapis_vsemi_sposobami_popadaet_v_setku() {
        val vm = vm()
        // вписать, с № урока и временем
        vm.startManual()
        vm.onFormDate("2026-10-13")
        vm.onFormSubject(Subject.MATH)
        vm.onFormText("с. 34 упр. 5")
        vm.onFormLesson("3")
        vm.onFormTime("8:30")
        vm.saveForm()
        // голос
        parser.result = listOf(DiaryDraft("2026-10-14", Subject.RUSSIAN, "Русский язык", "упр. 3", null, "3"))
        vm.startListening()
        input.emit(SpeechEvent.Chunk("русский упражнение три"))
        input.emit(SpeechEvent.Stopped)
        vm.confirmProposal()
        // фото
        parser.result = listOf(DiaryDraft("2026-10-15", Subject.READING, "Чтение", "читать", null, null))
        vm.onPhoto { by.semya.domashka.core.ai.PageImage(byteArrayOf(1)) }
        vm.confirmProposal()
        // schools.by
        parser.result = listOf(DiaryDraft("2026-10-16", Subject.BELARUSIAN, "Беларуская мова", "слова", null, null, lessonNumber = 2, startTime = "10:20"))
        vm.openSchools()
        vm.exportSchools({ null }, { "страница" })
        vm.confirmProposal()

        val byDate = vm.state.value.week.days.associate { it.date to it.lessons }
        assertEquals(listOf("с. 34 упр. 5"), byDate["2026-10-13"]?.map { it.text })
        // № урока и время уходят в черновик (настоящее хранилище кладёт их в запись)
        val manual = store.merges.first().first.single()
        assertEquals(3, manual.lessonNumber)
        assertEquals("08:30", manual.startTime)
        assertEquals(1, byDate["2026-10-14"]?.size)
        assertEquals(1, byDate["2026-10-15"]?.size)
        assertEquals(1, byDate["2026-10-16"]?.size)
    }

    @Test
    fun forma_otvergaet_plohoy_nomer_i_vremya() {
        val vm = vm()
        vm.startManual()
        vm.onFormSubject(Subject.MATH)
        vm.onFormText("упр. 1")
        vm.onFormLesson("99")
        vm.saveForm()
        assertEquals(by.semya.domashka.R.string.diary_form_bad_lesson, (vm.state.value.form?.error as by.semya.domashka.ui.UiText.Res).id)
        vm.onFormLesson("2")
        vm.onFormTime("25:70")
        vm.saveForm()
        assertEquals(by.semya.domashka.R.string.diary_form_bad_time, (vm.state.value.form?.error as by.semya.domashka.ui.UiText.Res).id)
        assertTrue(store.entries.isEmpty())
    }

    @Test
    fun pravka_zapisi_menyaet_nomer_i_vremya() {
        store.entries += lesson("e", "2026-10-12", 1, "упр. 1")
        val vm = vm()
        vm.startEdit("e")
        assertEquals("1", vm.state.value.form?.lessonNumber)
        vm.onFormLesson("4")
        vm.onFormTime("11:15")
        vm.saveForm()
        val e = store.entries.single()
        assertEquals(4, e.lessonNumber)
        assertEquals("11:15", e.startTime)
    }

    // 3–4: смена ученика — дневник перечитывается, чужая карточка закрывается
    @Test
    fun smena_uchenika_perechityvaet_dnevnik() {
        val marks = FakeDiaryStore(listOf(lesson("m1", "2026-10-12", 1, "задание Ивана")))
        val anna = FakeDiaryStore(listOf(lesson("s1", "2026-10-12", 1, "задание Анны")))
        val pupils = FakePupilStore()
        val switching = object : by.semya.domashka.core.diary.DiaryStore by marks {
            override suspend fun load() = (if (pupils.selected.value.id == "1") marks else anna).load()
        }
        val vm = vm(pupils = pupils, diary = switching)
        assertEquals(listOf("m1"), vm.state.value.entries.map { it.id })
        vm.openCard("m1")
        vm.selectPupil("2")
        assertEquals(listOf("s1"), vm.state.value.entries.map { it.id })
        assertNull(vm.state.value.selectedId)
        assertEquals("Анна", vm.state.value.pupilName)
    }
}

class DiarySyncButtonTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val pupils = FakePupilStore()

    private class RecordingSync(var fail: Exception? = null) : by.semya.domashka.core.eschools.SchoolsSync {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun syncWeek(pupilId: String, anyDayIso: String): by.semya.domashka.core.eschools.SchoolsSyncResult {
            fail?.let { throw it }
            calls += pupilId to anyDayIso
            return by.semya.domashka.core.eschools.SchoolsSyncResult(5, by.semya.domashka.core.diary.DiaryMergeResult(5, 0, 0))
        }
    }

    private fun vm(sync: RecordingSync?) = DiaryViewModel(
        SavedStateHandle(), FakeDiaryStore(), FakeDiaryParser(), FakeSpeechInput(),
        io = main.dispatcher, today = { "2026-10-12" }, pupils = pupils, sync = sync,
    )

    // 8 (экранная часть): обновляется неделя на экране и именно выбранный ученик
    @Test
    fun obnovit_iz_schools_by_dlya_vybrannogo_uchenika_i_pokazannoy_nedeli() {
        val sync = RecordingSync()
        val vm = vm(sync)
        assertTrue(vm.state.value.canSync)
        vm.nextWeek()
        vm.refreshFromSchools()
        assertEquals(listOf("1" to "2026-10-19"), sync.calls)
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.busy != DiaryBusy.NONE)
    }

    @Test
    fun oshibka_vhoda_na_ekran_ponyatnym_tekstom() {
        val sync = RecordingSync(by.semya.domashka.core.eschools.EschoolsException(
            by.semya.domashka.core.eschools.EschoolsException.Kind.BAD_CREDENTIALS, "Впишите логин и пароль schools.by в профиле ученика",
        ))
        val vm = vm(sync)
        vm.refreshFromSchools()
        assertEquals(by.semya.domashka.ui.UiText.Raw("Впишите логин и пароль schools.by в профиле ученика"), vm.state.value.error?.message)
    }

    @Test
    fun bez_obmena_knopki_net() {
        assertFalse(vm(null).state.value.canSync)
    }
}
