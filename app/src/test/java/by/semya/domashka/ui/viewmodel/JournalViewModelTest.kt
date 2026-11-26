package by.semya.domashka.ui.viewmodel

import by.semya.domashka.R
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

/** Критерии 8, 9 (экранная часть): журнал для родителя. */
class JournalViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val journal = FakeJournal().apply {
        entries += entry("1", 100, JournalKind.MODEL_REQUEST, "Распознать страницу")
        entries += entry("2", 300, JournalKind.CHAT_TURN, "Беседа: вопрос ребёнка")
        entries += entry("3", 200, JournalKind.MODEL_REQUEST, "Беседа", error = "Служба не ответила")
        entries += entry("4", 400, JournalKind.ERROR, "Сбой распознавания речи", error = "Нет микрофона")
        entries += entry("5", 250, JournalKind.LESSON_EVENT, "Занятие начато")
    }
    private val upload = FakeUpload()

    private fun vm() = JournalViewModel(journal, upload, main.dispatcher)

    // записи показаны, новые сверху
    @Test
    fun zapisi_novye_sverhu() {
        val s = vm().state.value
        assertFalse(s.loading)
        assertEquals(listOf("4", "2", "5", "3", "1"), s.visible.map { it.id })
    }

    // фильтр «Запросы к модели»
    @Test
    fun filtr_zaprosy_k_modeli() {
        val vm = vm()
        vm.onFilter(JournalFilter.MODEL)
        assertEquals(listOf("3", "1"), vm.state.value.visible.map { it.id })
    }

    // фильтр «Разговоры»
    @Test
    fun filtr_razgovory() {
        val vm = vm()
        vm.onFilter(JournalFilter.CHAT)
        assertEquals(listOf("2"), vm.state.value.visible.map { it.id })
    }

    // фильтр «Ошибки»: и сбои, и запросы к модели с ошибкой
    @Test
    fun filtr_oshibki_vklyuchaet_zaprosy_s_oshibkoy() {
        val vm = vm()
        vm.onFilter(JournalFilter.ERRORS)
        assertEquals(listOf("4", "3"), vm.state.value.visible.map { it.id })
        vm.onFilter(JournalFilter.ALL)
        assertEquals(5, vm.state.value.visible.size)
    }

    // подробности по нажатию; назад - к списку; смена фильтра закрывает подробности
    @Test
    fun podrobnosti_po_nazhatiyu() {
        val vm = vm()
        vm.open("3")
        assertEquals("Беседа", vm.state.value.selected?.operation)
        vm.close()
        assertNull(vm.state.value.selected)
        vm.open("3")
        vm.onFilter(JournalFilter.CHAT)
        assertNull(vm.state.value.selected)
    }

    // очистка только после подтверждения; после неё журнал пуст
    @Test
    fun ochistka_posle_podtverzhdeniya() {
        val vm = vm()
        vm.askClear()
        assertTrue(vm.state.value.confirmClear)
        assertEquals(0, journal.cleared)

        vm.cancelClear()
        assertFalse(vm.state.value.confirmClear)
        assertEquals(0, journal.cleared)
        assertEquals(5, vm.state.value.entries.size)

        vm.askClear()
        vm.confirmClear()
        assertEquals(1, journal.cleared)
        assertTrue(vm.state.value.entries.isEmpty())
        assertEquals(UiText.Res(R.string.journal_cleared), vm.state.value.message)
        assertFalse(vm.state.value.confirmClear)
    }

    // очистка не удалась - записи остаются, сказано об ошибке
    @Test
    fun ochistka_ne_udalas_zapisi_ostayutsya() {
        journal.failClear = IOException("диск")
        val vm = vm()
        vm.askClear()
        vm.confirmClear()
        assertEquals(5, vm.state.value.entries.size)
        assertTrue(vm.state.value.messageIsError)
    }

    // «Поделиться»: файл готов - экран получает его один раз
    @Test
    fun podelitsya_otdaet_fayl_odin_raz() {
        val vm = vm()
        vm.share()
        assertEquals(journal.file, vm.state.value.shareFile)
        vm.onShared()
        assertNull(vm.state.value.shareFile)
    }

    // файл не подготовился - сообщение, без падения
    @Test
    fun podelitsya_oshibka_podgotovki() {
        journal.failExport = IOException("нет места")
        val vm = vm()
        vm.share()
        assertNull(vm.state.value.shareFile)
        assertEquals(UiText.Res(R.string.journal_share_failed), vm.state.value.message)
        assertTrue(vm.state.value.messageIsError)
    }

    // «Выгрузить в репозиторий»: итог строкой от выгрузки
    @Test
    fun vygruzka_pokazyvaet_itog_strokoy() {
        val vm = vm()
        vm.upload()
        assertEquals(1, upload.calls)
        assertEquals(UiText.Raw("Выгружено записей: 3"), vm.state.value.message)
        assertFalse(vm.state.value.messageIsError)
        assertFalse(vm.state.value.uploading)
    }

    // выгрузка не удалась: текст сбоя как есть, если он написан для человека; иначе общий
    @Test
    fun vygruzka_oshibka_tekst() {
        upload.failWith = IOException("Нет токена GitHub: введите его в настройках.")
        val vm = vm()
        vm.upload()
        assertEquals(UiText.Raw("Нет токена GitHub: введите его в настройках."), vm.state.value.message)
        assertTrue(vm.state.value.messageIsError)

        upload.failWith = RuntimeException("HTTP 500")
        vm.upload()
        assertEquals(UiText.Res(R.string.journal_upload_failed), vm.state.value.message)
    }

    // журнал не открылся - текст и повтор
    @Test
    fun zhurnal_ne_otkrylsya_tekst_i_povtor() {
        journal.failLoad = IOException("x")
        val vm = vm()
        assertEquals(UiText.Res(R.string.journal_load_failed), vm.state.value.loadError)
        assertFalse(vm.state.value.loading)
        journal.failLoad = null
        vm.load()
        assertNull(vm.state.value.loadError)
        assertEquals(5, vm.state.value.entries.size)
    }
}
