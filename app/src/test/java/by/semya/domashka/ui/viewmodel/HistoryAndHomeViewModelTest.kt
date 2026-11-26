package by.semya.domashka.ui.viewmodel

import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.lesson.LessonRecord
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class HistoryAndHomeViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private fun record(id: String) = LessonRecord(id = id, startedAt = 1L, text = "Текст $id", language = Language.RU)

    // история - список, подробности по нажатию и возврат к списку
    @Test
    fun istoriya_spisok_podrobnosti_po_nazhatiyu_i_vozvrat_k() {
        val history = FakeHistory().apply { records += listOf(record("a"), record("b")) }
        val vm = HistoryViewModel(history)

        assertFalse(vm.state.value.loading)
        assertEquals(listOf("b", "a"), vm.state.value.lessons.map { it.id })

        vm.open("a")
        assertEquals("a", vm.state.value.selected?.id)
        vm.close()
        assertNull(vm.state.value.selected)
    }

    // пустая история - пустой список без ошибки
    @Test
    fun pustaya_istoriya_pustoy_spisok_bez_oshibki() {
        val vm = HistoryViewModel(FakeHistory())
        assertEquals(emptyList<LessonRecord>(), vm.state.value.lessons)
        assertNull(vm.state.value.error)
    }

    // история не открылась - сообщение и повтор
    @Test
    fun istoriya_ne_otkrylas_soobschenie_i_povtor() {
        val history = FakeHistory().apply { failOnLoad = IllegalStateException("файл повреждён") }
        val vm = HistoryViewModel(history)
        assertEquals(UiText.Res(R.string.history_error), vm.state.value.error)
        assertFalse(vm.state.value.loading)

        history.failOnLoad = null
        history.records += record("a")
        vm.load()
        assertNull(vm.state.value.error)
        assertEquals(1, vm.state.value.lessons.size)
    }

    // главная приветствует по имени выбранного ученика и следит за переключением
    @Test
    fun glavnaya_privetstvuet_po_imeni_vybrannogo_uchenika() = runTest {
        val pupils = FakePupilStore()
        val vm = HomeViewModel(pupils)
        assertEquals("Иван", vm.state.value.childName)
        assertEquals(listOf("Иван", "Анна"), vm.state.value.pupils.map { it.name })
        vm.selectPupil("2")
        assertEquals("Анна", vm.state.first { it.childName == "Анна" }.childName)
        assertEquals("2", vm.state.value.selectedId)
    }

    // история перечитывается при смене ученика
    @Test
    fun istoriya_perechityvaetsya_pri_smene_uchenika() = runTest {
        val pupils = FakePupilStore()
        val history = FakeHistory().apply { records += record("a") }
        val vm = HistoryViewModel(history, pupils)
        assertEquals(1, vm.state.value.lessons.size)
        history.records.clear()
        history.records += listOf(record("b"), record("c"))
        pupils.select("2")
        assertEquals(2, vm.state.value.lessons.size)
    }
}
