package by.semya.domashka.ui.viewmodel

import by.semya.domashka.R
import by.semya.domashka.core.catalog.TeachingLanguage
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookPage
import by.semya.domashka.core.catalog.TextbookQuery
import by.semya.domashka.core.catalog.TextbookSourceException
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

/** Критерии 3, 4 (экранная часть): поиск учебников и фоновые загрузки. */
class TextbookSearchViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val source = FakeTextbookSource()
    private val downloads = FakeDownloads()
    private val journal = FakeJournal()

    private fun vm() = TextbookSearchViewModel(source, downloads, journal, io = main.dispatcher, clock = { 1L })

    // экран сразу ищет: 2 класс, все языки, без слова
    @Test
    fun pri_otkrytii_ishchet_vtoroy_klass_vse_yazyki() {
        val vm = vm()
        assertEquals(listOf(TextbookQuery(grade = 2, language = TeachingLanguage.ALL, text = "", page = 0)), source.queries)
        assertFalse(vm.state.value.loading)
        assertEquals(listOf("977"), vm.state.value.items.map { it.id })
        assertEquals(2, vm.state.value.grade)
    }

    // смена класса и языка — новый запрос с первой страницы
    @Test
    fun smena_klassa_i_yazyka_novyy_zapros() {
        val vm = vm()
        vm.nextPage()
        vm.onGrade(3)
        vm.onLanguage(TeachingLanguage.BE)
        val last = source.queries.last()
        assertEquals(3, last.grade)
        assertEquals(TeachingLanguage.BE, last.language)
        assertEquals(0, last.page)
        // тот же класс — без лишнего запроса
        val before = source.queries.size
        vm.onGrade(3)
        vm.onLanguage(TeachingLanguage.BE)
        assertEquals(before, source.queries.size)
        // класса 12 нет
        vm.onGrade(12)
        assertEquals(3, vm.state.value.grade)
    }

    // слово из названия уходит в запрос только по «Найти», пробелы обрезаются
    @Test
    fun slovo_uhodit_v_zapros_po_najti() {
        val vm = vm()
        val before = source.queries.size
        vm.onText("  чтение ")
        assertEquals(before, source.queries.size)
        vm.submit()
        assertEquals("чтение", source.queries.last().text)
        assertEquals("  чтение ", vm.state.value.text)
    }

    // страницы списка: вперёд до последней и назад до первой, за край не выходим
    @Test
    fun stranitsy_spiska_vpered_i_nazad() {
        val vm = vm()
        assertFalse(vm.state.value.canGoBack)
        assertTrue(vm.state.value.canGoForward)
        vm.nextPage()
        vm.nextPage()
        assertEquals(2, vm.state.value.page)
        assertFalse(vm.state.value.canGoForward)
        vm.nextPage()
        assertEquals(listOf(0, 1, 2), source.queries.map { it.page })
        vm.previousPage()
        assertEquals(1, vm.state.value.page)
        vm.previousPage()
        vm.previousPage()
        assertEquals(0, vm.state.value.page)
        assertEquals(listOf(0, 1, 2, 1, 0), source.queries.map { it.page })
    }

    // пустой ответ — пустой список без ошибки, экран скажет, что делать
    @Test
    fun pustoy_otvet_bez_oshibki() {
        source.pages = { q -> TextbookPage(emptyList(), q.page, 0) }
        val vm = vm()
        assertTrue(vm.state.value.items.isEmpty())
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.loading)
    }

    // сбой портала — его текст как есть, потом «Повторить» работает
    @Test
    fun sboy_portala_tekst_i_povtor() {
        source.failSearch = TextbookSourceException("Портал не отвечает.")
        val vm = vm()
        assertEquals(UiText.Raw("Портал не отвечает."), vm.state.value.error)
        assertFalse(vm.state.value.loading)
        assertTrue(journal.entries.any { it.kind == JournalKind.ERROR })
        source.failSearch = null
        vm.search()
        assertNull(vm.state.value.error)
        assertEquals(1, vm.state.value.items.size)
    }

    // нет сети — понятный текст, а не английское сообщение системы
    @Test
    fun net_seti_ponyatnyy_tekst() {
        source.failSearch = UnknownHostException("Unable to resolve host")
        val vm = vm()
        assertEquals(UiText.Res(R.string.textbook_no_network), vm.state.value.error)
    }

    // чужое исключение (разметка портала сменилась) не роняет экран
    @Test
    fun nepredvidennyy_sboy_ne_padaet() {
        source.failSearch = IllegalStateException("x")
        val vm = vm()
        assertEquals(UiText.Res(R.string.textbook_failed), vm.state.value.error)
    }

    // «Скачать»: загрузка ставится в системный загрузчик, в строке списка видно очередь
    @Test
    fun skachat_stavit_zagruzku() {
        val vm = vm()
        val entry = vm.state.value.items.first()
        vm.download(entry)
        assertEquals(listOf(entry), downloads.started)
        assertEquals(TextbookDownloadState.Queued, vm.state.value.downloads["977"])
    }

    // ход: числа из состояния попадают в экран как есть, размер неизвестен — total null
    @Test
    fun hod_zagruzki_chasti_i_neizvestnyy_razmer() {
        val vm = vm()
        downloads.set("977", TextbookDownloadState.Running(200_000, null))
        assertEquals(TextbookDownloadState.Running(200_000, null), vm.state.value.downloads["977"])
        downloads.set("977", TextbookDownloadState.Running(12_400_000, 58_000_000))
        assertEquals(TextbookDownloadState.Running(12_400_000, 58_000_000), vm.state.value.downloads["977"])
    }

    // пауза: причина из состояния доходит до экрана
    @Test
    fun pauza_s_prichinoy() {
        val vm = vm()
        downloads.set("977", TextbookDownloadState.Paused(5_000_000, 58_000_000, "нет связи"))
        val paused = vm.state.value.downloads["977"] as TextbookDownloadState.Paused
        assertEquals("нет связи", paused.reason)
        assertEquals(5_000_000, paused.bytes)
    }

    // импорт, затем готово: у строки появляется id книги для «Открыть»
    @Test
    fun import_i_gotovo_otkryt() {
        val vm = vm()
        downloads.set("977", TextbookDownloadState.Importing)
        assertEquals(TextbookDownloadState.Importing, vm.state.value.downloads["977"])
        downloads.set("977", TextbookDownloadState.Done("book-977"))
        assertEquals(TextbookDownloadState.Done("book-977"), vm.state.value.downloads["977"])
    }

    // сбой: текст в строке; «Повторить» ставит загрузку заново
    @Test
    fun sboy_tekst_i_povtor() {
        val vm = vm()
        val entry = vm.state.value.items.first()
        downloads.set("977", TextbookDownloadState.Failed("Портал оборвал передачу. Повторите позже."))
        assertEquals(
            TextbookDownloadState.Failed("Портал оборвал передачу. Повторите позже."),
            vm.state.value.downloads["977"],
        )
        vm.download(entry)
        assertEquals(listOf(entry), downloads.started)
        assertEquals(TextbookDownloadState.Queued, vm.state.value.downloads["977"])
    }

    // не удалось даже поставить загрузку: понятный текст, без падения
    @Test
    fun ne_udalos_postavit_zagruzku() {
        downloads.failStart = IOException("Connection reset")
        val vm = vm()
        vm.download(vm.state.value.items.first())
        assertEquals(UiText.Res(R.string.textbook_no_network), vm.state.value.downloadError)
        assertTrue(journal.entries.any { it.kind == JournalKind.ERROR })
        downloads.failStart = null
        vm.download(vm.state.value.items.first())
        assertNull(vm.state.value.downloadError)
    }

    // отмена: сначала вопрос, загрузка идёт; отказ — ничего не удалено; согласие — cancel()
    @Test
    fun otmena_s_podtverzhdeniem() {
        val vm = vm()
        val entry = vm.state.value.items.first()
        downloads.set("977", TextbookDownloadState.Running(1_000_000, 58_000_000))
        vm.askCancel(entry)
        assertEquals(entry, vm.state.value.confirmCancel)
        assertTrue(downloads.cancelled.isEmpty())
        vm.dismissCancel()
        assertNull(vm.state.value.confirmCancel)
        assertTrue(downloads.cancelled.isEmpty())
        vm.askCancel(entry)
        vm.confirmCancel()
        assertEquals(listOf("977"), downloads.cancelled)
        assertNull(vm.state.value.confirmCancel)
        assertNull(vm.state.value.downloads["977"])
    }

    // сорвавшуюся загрузку убирают сразу, без вопроса
    @Test
    fun sorvavshuyusya_ubrat_srazu() {
        val vm = vm()
        val entry = vm.state.value.items.first()
        downloads.set("977", TextbookDownloadState.Failed("x"))
        vm.dismissFailed(entry)
        assertEquals(listOf("977"), downloads.cancelled)
    }

    // ушли с экрана и вернулись: новый ViewModel сразу видит идущую загрузку
    @Test
    fun uhod_i_vozvrat_zagruzka_vidna() {
        val first = vm()
        first.download(first.state.value.items.first())
        downloads.set("977", TextbookDownloadState.Running(3_000_000, 58_000_000))
        val second = vm()
        assertEquals(TextbookDownloadState.Running(3_000_000, 58_000_000), second.state.value.downloads["977"])
    }

    // открытие экрана сверяет загрузки с системным загрузчиком
    @Test
    fun otkrytie_ekrana_sveryaet_zagruzki() {
        val vm = vm()
        vm.refresh()
        assertEquals(1, downloads.refreshCalls)
    }

    // «МБ» с запятой по-русски: 3,1 из 7,9
    @Test
    fun megabaity_s_zapyatoy() {
        assertEquals("3,1", megabytes(3_250_000))
        assertEquals("7,9", megabytes(8_300_000))
        assertEquals("0,0", megabytes(0))
    }
}
