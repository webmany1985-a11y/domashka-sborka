package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.Language
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFragment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Критерии 3, 4 и 5 (экранная часть): блок «Загружаются» в «Моих книгах» и пометка о книге-картинках. */
class LibraryDownloadsTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val shelf = FakeShelf()
    private val downloads = FakeDownloads()

    private fun library() = LibraryViewModel(shelf, downloads, FakeJournal(), main.dispatcher)

    // блок «Загружаются»: все незавершённые, с названием, ходом и паузой; готовых в блоке нет
    @Test
    fun blok_zagruzhayutsya_vse_nezavershennye() {
        val vm = library()
        assertTrue(vm.state.value.downloading.isEmpty())
        downloads.set("970", TextbookDownloadState.Running(1_000_000, 58_000_000))
        downloads.set("971", TextbookDownloadState.Paused(2_000_000, null, "нет связи"))
        downloads.set("972", TextbookDownloadState.Importing)
        downloads.set("973", TextbookDownloadState.Done("book-973"))
        downloads.set("974", TextbookDownloadState.Failed("Портал не отвечает."))
        assertEquals(listOf("970", "971", "972", "974"), vm.state.value.downloading.map { it.entryId })
        assertEquals(TextbookDownloadState.Paused(2_000_000, null, "нет связи"), vm.state.value.downloading[1].state)
    }

    // название берётся у загрузчика; неизвестно — null, экран напишет «Учебник»
    @Test
    fun nazvanie_iz_zagruzchika() {
        val vm = library()
        val entry = textbookEntry("970", "Биология. 7 класс")
        kotlinx.coroutines.runBlocking { downloads.start(entry) }
        downloads.set("971", TextbookDownloadState.Queued)
        assertEquals("Биология. 7 класс", vm.state.value.downloading.first { it.entryId == "970" }.title)
        assertNull(vm.state.value.downloading.first { it.entryId == "971" }.title)
    }

    // загрузка окончилась — книга появляется в списке сама, из блока уходит
    @Test
    fun po_okonchanii_kniga_poyavlyaetsya_sama() {
        val vm = library()
        downloads.set("970", TextbookDownloadState.Importing)
        assertTrue(vm.state.value.books.isEmpty())
        shelf.books += sampleBook("book-970")
        downloads.set("970", TextbookDownloadState.Done("book-970"))
        assertEquals(listOf("book-970"), vm.state.value.books.map { it.id })
        assertTrue(vm.state.value.downloading.isEmpty())
    }

    // открыли экран позже: идущая загрузка уже в блоке (состояние не в ViewModel)
    @Test
    fun novyy_ekran_vidit_idushchuyu_zagruzku() {
        downloads.set("970", TextbookDownloadState.Running(5, 10))
        assertEquals(listOf("970"), library().state.value.downloading.map { it.entryId })
    }

    // «Отменить»: сначала вопрос; отказ — ничего; согласие — cancel
    @Test
    fun otmena_zagruzki_s_podtverzhdeniem() {
        val vm = library()
        downloads.set("970", TextbookDownloadState.Running(5, 10))
        vm.askCancelDownload("970")
        assertEquals("970", vm.state.value.confirmCancel?.entryId)
        assertTrue(downloads.cancelled.isEmpty())
        vm.dismissCancelDownload()
        assertNull(vm.state.value.confirmCancel)
        assertTrue(downloads.cancelled.isEmpty())
        vm.askCancelDownload("970")
        vm.confirmCancelDownload()
        assertEquals(listOf("970"), downloads.cancelled)
        assertTrue(vm.state.value.downloading.isEmpty())
    }

    // сорвавшуюся убирают без вопроса
    @Test
    fun sorvavshuyusya_ubrat_bez_voprosa() {
        val vm = library()
        downloads.set("970", TextbookDownloadState.Failed("x"))
        vm.askCancelDownload("970")
        assertNull(vm.state.value.confirmCancel)
        assertEquals(listOf("970"), downloads.cancelled)
    }

    // открытие экрана сверяет загрузки с системным загрузчиком
    @Test
    fun otkrytie_ekrana_sveryaet_zagruzki() {
        library().refresh()
        assertEquals(1, downloads.refreshCalls)
    }

    // ---- книга страницами-картинками --------------------------------------------------

    private fun imageBook() = Book(
        sampleInfo("img", "Биология. 7 класс", Language.RU),
        listOf(BookChapter("Страницы", List(6) { BookFragment("", pdfPage = it) })),
    )

    // у книги из картинок есть пометка; у обычной и учебника с одним сканом — нет
    @Test
    fun pometka_tolko_u_knigi_iz_kartinok() {
        shelf.books += listOf(imageBook(), sampleBook("text"), textbook("tb"))
        assertTrue(BookViewModel("img", shelf, io = main.dispatcher).state.value.pagesAsImages)
        assertFalse(BookViewModel("text", shelf, io = main.dispatcher).state.value.pagesAsImages)
        assertFalse(BookViewModel("tb", shelf, io = main.dispatcher).state.value.pagesAsImages)
    }

    // предел «не больше 10 страниц» за раз остаётся
    @Test
    fun predel_desyati_stranits_ostaetsya() {
        assertEquals(10, BookViewModel.MAX_PAGES)
    }
}
