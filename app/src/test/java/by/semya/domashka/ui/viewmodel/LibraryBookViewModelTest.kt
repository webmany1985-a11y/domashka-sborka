package by.semya.domashka.ui.viewmodel

import by.semya.domashka.R
import by.semya.domashka.core.book.BookFormatException
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.ui.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

/** Критерии 3, 5, 6 (экранная часть): «Мои книги» и экран книги. */
class LibraryBookViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val shelf = FakeShelf()
    private val journal = FakeJournal()

    private fun library() = LibraryViewModel(shelf, FakeDownloads(), journal, main.dispatcher)

    private fun book(id: String = "b1") = BookViewModel(id, shelf, journal, main.dispatcher)

    // ---- «Мои книги» --------------------------------------------------------------

    // список: новые книги сверху
    @Test
    fun spisok_novye_knigi_sverhu() {
        shelf.books += listOf(sampleBook("a").let { it.copy(info = it.info.copy(addedAt = 1)) }, sampleBook("b").let { it.copy(info = it.info.copy(addedAt = 9)) })
        val s = library().state.value
        assertFalse(s.loading)
        assertEquals(listOf("b", "a"), s.books.map { it.id })
    }

    // загрузка: адрес файла уходит в хранилище, книга появляется в списке, индикатор гаснет
    @Test
    fun zagruzka_knigi_poyavlyaetsya_v_spiske() {
        val vm = library()
        vm.import("content://docs/kniga.epub")
        assertEquals(listOf("content://docs/kniga.epub"), shelf.imported)
        val s = vm.state.value
        assertFalse(s.importing)
        assertEquals(1, s.books.size)
        assertNull(s.error)
    }

    // повреждённый файл: понятный текст из разбора, без падения, в журнале сбой книги
    @Test
    fun povrezhdennyy_fayl_ponyatnyy_tekst_i_zhurnal() {
        shelf.failImport = BookFormatException("Файл повреждён: не удалось прочитать EPUB.")
        val vm = library()
        vm.import("content://x")
        val s = vm.state.value
        assertEquals(UiText.Raw("Файл повреждён: не удалось прочитать EPUB."), s.error)
        assertFalse(s.importing)
        assertTrue(s.books.isEmpty())
        assertEquals(JournalKind.ERROR, journal.entries.single().kind)
    }

    // сбой чтения файла (IOException с текстом) показывается как есть
    @Test
    fun sboy_chteniya_fayla_tekst_kak_est() {
        shelf.failImport = IOException("Не удалось прочитать файл: нет доступа.")
        val vm = library()
        vm.import("content://x")
        assertEquals(UiText.Raw("Не удалось прочитать файл: нет доступа."), vm.state.value.error)
    }

    // неизвестный сбой - общий понятный текст, а не сообщение исключения
    @Test
    fun neizvestnyy_sboy_zagruzki_obshchiy_tekst() {
        shelf.failImport = RuntimeException("ZipException: invalid entry")
        val vm = library()
        vm.import("content://x")
        assertEquals(UiText.Res(R.string.library_import_failed), vm.state.value.error)
    }

    // после ошибки можно загрузить другой файл: ошибка уходит
    @Test
    fun posle_oshibki_mozhno_zagruzit_drugoy_fayl() {
        shelf.failImport = BookFormatException("Не читается.")
        val vm = library()
        vm.import("content://plokhoy")
        shelf.failImport = null
        vm.import("content://horoshiy")
        assertNull(vm.state.value.error)
        assertEquals(1, vm.state.value.books.size)
    }

    // удаление только после подтверждения
    @Test
    fun udalenie_tolko_posle_podtverzhdeniya() {
        shelf.books += sampleBook("b1")
        shelf.books += sampleBook("b2")
        val vm = library()
        vm.askDelete("b1")
        assertEquals("b1", vm.state.value.confirmDelete?.id)
        assertTrue(shelf.deleted.isEmpty())

        vm.cancelDelete()
        assertNull(vm.state.value.confirmDelete)
        assertTrue(shelf.deleted.isEmpty())

        vm.askDelete("b1")
        vm.confirmDelete()
        assertEquals(listOf("b1"), shelf.deleted)
        assertEquals(listOf("b2"), vm.state.value.books.map { it.id })
        assertNull(vm.state.value.confirmDelete)
    }

    // не удалилась - книга остаётся в списке, на экране сказано
    @Test
    fun ne_udalilas_kniga_ostaetsya_v_spiske() {
        shelf.books += sampleBook("b1")
        shelf.failDelete = IOException("диск")
        val vm = library()
        vm.askDelete("b1")
        vm.confirmDelete()
        assertEquals(1, vm.state.value.books.size)
        assertEquals(UiText.Res(R.string.library_delete_failed), vm.state.value.error)
    }

    // список не открылся - текст и повтор
    @Test
    fun spisok_ne_otkrylsya_tekst_i_povtor() {
        shelf.failList = IOException("x")
        val vm = library()
        assertEquals(UiText.Res(R.string.library_load_failed), vm.state.value.error)
        assertFalse(vm.state.value.loading)
        shelf.failList = null
        vm.load()
        assertNull(vm.state.value.error)
    }

    // ---- книга ----------------------------------------------------------------------

    // книга открывается оглавлением, глава - списком отрывков, назад - к оглавлению
    @Test
    fun kniga_oglavlenie_glava_nazad() {
        shelf.books += sampleBook("b1")
        val vm = book()
        val s = vm.state.value
        assertFalse(s.loading)
        assertEquals(2, s.book?.chapters?.size)
        assertNull(s.chapter)

        vm.openChapter(1)
        assertEquals(1, vm.state.value.chapter)
        vm.backToContents()
        assertNull(vm.state.value.chapter)

        vm.openChapter(5)
        assertNull(vm.state.value.chapter)
    }

    // книга не открылась - понятный текст, повтор открывает
    @Test
    fun kniga_ne_otkrylas_povtor_otkryvaet() {
        shelf.books += sampleBook("b1")
        shelf.failOpen = BookFormatException("Книга повреждена.")
        val vm = book()
        assertEquals(UiText.Raw("Книга повреждена."), vm.state.value.error)
        shelf.failOpen = null
        vm.load()
        assertNotNull(vm.state.value.book)
        assertNull(vm.state.value.error)
    }

    // тихое обновление подхватывает сдвинутое место и не сбрасывает открытую главу
    @Test
    fun obnovlenie_podhvatyvaet_mesto_i_derzhit_glavu() {
        shelf.books += sampleBook("b1")
        val vm = book()
        vm.openChapter(1)
        shelf.books[0] = shelf.books[0].let { it.copy(info = it.info.copy(lastChapter = 1, lastFragment = 1)) }
        vm.refresh()
        assertEquals(1, vm.state.value.book?.info?.lastFragment)
        assertEquals(1, vm.state.value.chapter)
        // обновление берёт лёгкую карточку, а не перечитывает книгу
        assertEquals(1, shelf.infoCalls)
    }

    // первые слова отрывка для списка
    @Test
    fun pervye_slova_otryvka() {
        assertEquals("Жили-были дед да баба.", BookViewModel.preview("  Жили-были   дед\nда баба. "))
        assertEquals("а б в…", BookViewModel.preview("а б в г д", words = 3))
        assertEquals("", BookViewModel.preview("   "))
    }
}
