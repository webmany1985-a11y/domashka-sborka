package by.semya.domashka.ui.viewmodel

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.BookFormatException
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/** Подделка страниц: рисует крошечные картинки, помнит вызовы; Bitmap требует Robolectric. */
private class FakePages(override val pageCount: Int) : PdfPages {
    val calls = mutableListOf<Pair<Int, Int>>()
    var failPages = mutableSetOf<Int>()
    var closed = 0
    var trimmed = 0

    override fun trim() {
        trimmed++
    }

    override suspend fun render(page: Int, widthPx: Int): Bitmap {
        calls += page to widthPx
        if (page in failPages) throw BookFormatException("Не удалось показать страницу PDF")
        return Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    }

    override fun close() {
        closed++
    }
}

/** Критерии 1, 2, 3, 5 (проверяемая часть): ViewModel просмотра учебника. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class PagesViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val journal = FakeJournal()
    private val shelf = FakeShelf()
    private val pages = FakePages(10)
    private var openFailure: Exception? = null
    private val opener = PdfPagesOpener { file ->
        openFailure?.let { throw it }
        openedFiles += file
        pages
    }
    private val openedFiles = mutableListOf<File>()

    /** Учебник: файл — 10 страниц, отрывки — страницы 2..6 файла с печатными номерами 1..5; 4-я — скан. */
    private fun textbook(lastChapter: Int = 0, lastFragment: Int = 0, labelled: Boolean = true, viewPage: Int? = null) = Book(
        BookInfo("b1", "Литературное чтение", null, BookFormat.PDF, Language.RU, 1, 2, lastChapter = lastChapter, lastFragment = lastFragment, viewPage = viewPage),
        listOf(
            BookChapter(
                "Страницы 1–3",
                List(3) { BookFragment("Текст ${it + 1}", pdfPage = it + 2, pageLabel = if (labelled) "${it + 1}" else null) },
            ),
            BookChapter(
                "Страницы 4–5",
                listOf(
                    BookFragment("", pdfPage = 5, pageLabel = if (labelled) "4" else null),
                    BookFragment("Текст 5", pdfPage = 6, pageLabel = if (labelled) "5" else null),
                ),
            ),
        ),
    )

    private fun vm(
        book: Book = textbook(),
        handle: SavedStateHandle = SavedStateHandle(mapOf("id" to "b1", "page" to -1)),
    ): PagesViewModel {
        shelf.books.removeAll { it.info.id == book.info.id }
        shelf.books += book
        return PagesViewModel(handle, shelf, opener, journal, main.dispatcher)
    }

    // ---- критерий 1: число страниц, подпись, журнал ----

    @Test
    fun opensOnCoverWithPageCountAndJournal() {
        val s = vm().state.value
        assertFalse(s.loading)
        assertNull(s.error)
        assertEquals(10, s.pageCount)
        assertEquals(0, s.page)
        assertEquals("Литературное чтение", s.title)
        assertNull(s.label) // у обложки печатного номера нет
        assertFalse(s.canRead)
        assertEquals(listOf(File("original.pdf")), openedFiles)
        val event = journal.entries.single()
        assertEquals(JournalKind.LESSON_EVENT, event.kind)
        assertEquals("Учебник открыт для просмотра", event.operation)
    }

    @Test
    fun printedLabelShownWhenKnown() {
        val vm = vm()
        vm.onPage(3)
        val s = vm.state.value
        assertEquals(3, s.page)
        assertEquals("2", s.label)
        assertTrue(s.canRead)
    }

    @Test
    fun noPrintedLabelsForBookWithoutThem() {
        val vm = vm(textbook(labelled = false))
        vm.onPage(2)
        assertNull(vm.state.value.label)
    }

    // ---- критерий 2: где остановились, переход по номеру, запоминание ----

    @Test
    fun opensWhereStoppedInBook() {
        // отрывок 2 главы 1 — страница файла 4
        assertEquals(4, vm(textbook(lastChapter = 0, lastFragment = 2)).state.value.page)
        // скан в главе 2 — страница файла 5
        assertEquals(5, vm(textbook(lastChapter = 1, lastFragment = 0)).state.value.page)
    }

    @Test
    fun startPageFromNavigationArgumentWins() {
        val handle = SavedStateHandle(mapOf("id" to "b1", "page" to 7))
        assertEquals(7, vm(textbook(lastChapter = 0, lastFragment = 2), handle).state.value.page)
    }

    @Test
    fun startPageBeyondFileIsClamped() {
        val handle = SavedStateHandle(mapOf("id" to "b1", "page" to 99))
        assertEquals(9, vm(handle = handle).state.value.page)
    }

    @Test
    fun jumpByPrintedNumber() {
        val vm = vm()
        vm.openJump()
        vm.onJumpText("x4") // в поле остаются только цифры
        assertEquals("4", vm.state.value.jumpText)
        vm.jump()
        val s = vm.state.value
        assertEquals(5, s.page) // печатная 4 — страница файла 6, индекс 5
        assertEquals("4", s.label)
        assertEquals(5, s.scrollTo)
        assertFalse(s.jumpOpen)
        assertNull(s.jumpError)
        vm.scrollHandled()
        assertNull(vm.state.value.scrollTo)
    }

    @Test
    fun jumpToMissingPrintedNumberShowsError() {
        val vm = vm()
        vm.openJump()
        vm.onJumpText("99")
        vm.jump()
        val s = vm.state.value
        assertEquals(UiText.Res(R.string.book_page_missing, listOf(99)), s.jumpError)
        assertTrue(s.jumpOpen)
        assertEquals(0, s.page)
    }

    @Test
    fun jumpWithoutNumberAsksForNumber() {
        val vm = vm()
        vm.openJump()
        vm.jump()
        assertEquals(UiText.Res(R.string.book_page_enter_number), vm.state.value.jumpError)
    }

    @Test
    fun jumpByFileNumberWhenBookHasNoPrintedNumbers() {
        val vm = vm(textbook(labelled = false))
        vm.openJump()
        vm.onJumpText("8")
        vm.jump()
        assertEquals(7, vm.state.value.page)
        vm.openJump()
        vm.onJumpText("11")
        vm.jump()
        assertEquals(UiText.Res(R.string.pages_jump_out_of_file, listOf(10)), vm.state.value.jumpError)
        assertEquals(7, vm.state.value.page)
    }

    @Test
    fun viewPageIsSavedApartFromLessonPlace() {
        val vm = vm()
        vm.onPage(3)
        vm.onPage(3)
        vm.onPage(5)
        vm.onPage(0) // обложка — тоже страница просмотра
        assertEquals(listOf(3, 5, 0), shelf.viewPages.map { it.second })
        assertTrue(shelf.positions.isEmpty()) // «Продолжить» у ребёнка не сдвигается
    }

    @Test
    fun openingDoesNotWriteAnything() {
        vm(textbook(lastChapter = 1, lastFragment = 1, viewPage = 8))
        assertTrue(shelf.viewPages.isEmpty())
        assertTrue(shelf.positions.isEmpty())
    }

    @Test
    fun opensOnViewPlaceBeforeLessonPlace() {
        assertEquals(8, vm(textbook(lastChapter = 0, lastFragment = 2, viewPage = 8)).state.value.page)
    }

    @Test
    fun fastFlippingWritesLastPageEvenIfWritesAreSlow() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        shelf.viewGate = gate
        val vm = vm()
        for (p in 1..9) vm.onPage(p)
        gate.complete(Unit)
        assertEquals(9, shelf.viewPages.last().second)
        assertTrue("лишние записи отбрасываются: ${shelf.viewPages}", shelf.viewPages.size <= 2)
    }

    @Test
    fun lastPageIsWrittenEvenIfScreenIsClosedMeanwhile() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        shelf.viewGate = gate
        val vm = vm()
        vm.onPage(2)
        vm.onPage(3)
        vm.onPage(4)
        vm.close() // ушли с экрана, пока диск занят
        gate.complete(Unit)
        assertEquals(4, shelf.viewPages.last().second)
    }

    // ---- старый учебник: разовая подготовка ----

    @Test
    fun oldBookPreparationMakesPrintedNumbersWork() {
        val old = textbook().let { b -> b.copy(chapters = b.chapters.map { c -> c.copy(fragments = c.fragments.map { it.copy(pdfPage = null) }) }) }
        shelf.books.removeAll { it.info.id == "b1" }
        shelf.books += old
        shelf.needPrepare = true
        shelf.bookAfterPrepare = textbook()
        val vm = PagesViewModel(SavedStateHandle(mapOf("id" to "b1", "page" to -1)), shelf, opener, journal, main.dispatcher)
        assertEquals(1, shelf.prepared)
        assertFalse(vm.state.value.preparing)
        assertTrue(vm.state.value.labelsKnown)
        vm.openJump()
        vm.onJumpText("4")
        vm.jump()
        assertEquals(5, vm.state.value.page)
        assertEquals("4", vm.state.value.label)
    }

    @Test
    fun failedPreparationFallsBackToFileNumbersHonestly() {
        val old = textbook().let { b -> b.copy(chapters = b.chapters.map { c -> c.copy(fragments = c.fragments.map { it.copy(pdfPage = null) }) }) }
        shelf.books.removeAll { it.info.id == "b1" }
        shelf.books += old
        shelf.needPrepare = true
        shelf.bookAfterPrepare = null
        val vm = PagesViewModel(SavedStateHandle(mapOf("id" to "b1", "page" to -1)), shelf, opener, journal, main.dispatcher)
        val s = vm.state.value
        assertFalse(s.labelsKnown)
        assertNull(s.label)
        assertNull(s.error)
        vm.openJump()
        vm.onJumpText("8")
        vm.jump()
        assertEquals(7, vm.state.value.page) // номер в файле
    }

    @Test
    fun noPreparationWhenNotNeeded() {
        vm()
        assertEquals(0, shelf.prepared)
    }

    @Test
    fun labelsKnownOnlyForBookWithPrintedNumbers() {
        assertTrue(vm().state.value.labelsKnown)
        assertFalse(vm(textbook(labelled = false)).state.value.labelsKnown)
    }

    @Test
    fun trimDropsDrawnPagesButKeepsFileOpen() {
        val vm = vm()
        vm.trim()
        assertEquals(1, pages.trimmed)
        assertEquals(0, pages.closed)
    }

    // ---- критерий 5: поворот экрана ----

    @Test
    fun pageSurvivesRecreation() {
        val handle = SavedStateHandle(mapOf("id" to "b1", "page" to -1))
        val first = vm(handle = handle)
        first.onPage(6)
        first.close()
        // экран пересоздан с тем же состоянием (SavedStateHandle живёт и при «убийстве» процесса)
        val second = vm(handle = handle)
        assertEquals(6, second.state.value.page)
        assertEquals(1, pages.closed)
    }

    // ---- критерий 3: «Читать эту страницу» ----

    @Test
    fun readThisPageLeadsToItsFragment() {
        val vm = vm()
        vm.onPage(4) // третий отрывок первой главы
        assertEquals(ReadTarget(0, 2), vm.readTarget())
        vm.onPage(5) // скан: отрывок без текста — его прочитает модель
        assertEquals(ReadTarget(1, 0), vm.readTarget())
        vm.onPage(6)
        assertEquals(ReadTarget(1, 1), vm.readTarget())
    }

    @Test
    fun readThisPageUnavailableWhereNoFragment() {
        val vm = vm()
        assertNull(vm.readTarget())
        assertFalse(vm.state.value.canRead)
    }

    // ---- ошибки ----

    @Test
    fun renderFailureGivesNullAndNoCrash() = runBlocking {
        pages.failPages += 3
        val vm = vm()
        assertNull(vm.render(3, 1000))
        assertNull(vm.render(3, 1000))
        assertNotNull(vm.render(2, 1000))
        // сбой записан в журнал один раз на страницу
        assertEquals(1, journal.entries.count { it.kind == JournalKind.ERROR })
        pages.failPages.clear()
        assertNotNull(vm.render(3, 1000)) // «Повторить» работает
    }

    @Test
    fun missingBookFileShowsMessage() {
        shelf.pdf = null
        val s = vm().state.value
        assertEquals(UiText.Res(R.string.pages_file_missing), s.error)
        assertFalse(s.loading)
        assertTrue(openedFiles.isEmpty())
    }

    @Test
    fun openFailureShowsReadableTextAndRetryWorks() {
        openFailure = BookFormatException("PDF защищён паролем: страницы не показать")
        val vm = vm()
        assertEquals(UiText.Raw("PDF защищён паролем: страницы не показать"), vm.state.value.error)
        assertEquals(JournalKind.ERROR, journal.entries.single().kind)
        openFailure = null
        vm.load()
        assertNull(vm.state.value.error)
        assertEquals(10, vm.state.value.pageCount)
    }

    @Test
    fun unexpectedOpenFailureGivesGeneralText() {
        openFailure = IllegalStateException()
        assertEquals(UiText.Res(R.string.pages_open_failed), vm().state.value.error)
    }

    @Test
    fun pagesAreClosedOnLeave() {
        val vm = vm()
        vm.close()
        assertEquals(1, pages.closed)
        vm.close()
        assertEquals(1, pages.closed)
    }

    @Test
    fun renderBeforeOpenGivesNull() = runBlocking {
        shelf.pdf = null
        assertNull(vm().render(0, 800))
    }

    @Test
    fun viewPageWriteFailureDoesNotBreakViewing() {
        shelf.failViewPage = IOException("диск полон")
        val vm = vm()
        vm.onPage(3)
        vm.onPage(4)
        assertEquals(4, vm.state.value.page)
        assertTrue(journal.entries.any { it.kind == JournalKind.ERROR })
    }

    // ---- «Ответ» для родителя (сборка 54) ----

    @Test
    fun parentAnswerUsesCurrentPageAndShowsText() {
        val ai = FakeAssistant()
        shelf.books.removeAll { it.info.id == "b1" }; shelf.books += textbook(labelled = true)
        val vm = PagesViewModel(SavedStateHandle(mapOf("id" to "b1", "page" to -1)), shelf, opener, journal, main.dispatcher, assistant = ai)
        assertTrue(vm.canAnswer)
        vm.onPage(5)
        vm.requestAnswer("с. 5, упр. 3")
        val s = vm.state.value
        assertEquals("Упр. 3: 5 + 4 = 9.", s.answer)
        assertFalse(s.answerBusy)
        assertNotNull(s.label)
        assertEquals(s.label, s.answerFor)
        assertEquals("b1" to 5, shelf.pdfRequests.last())
        assertEquals("с. 5, упр. 3" to s.label, ai.parentCalls.single())
        vm.closeAnswer()
        assertNull(vm.state.value.answer)
    }

    @Test
    fun parentAnswerFailureShowsErrorAndNoAnswerWithoutAssistant() {
        val ai = FakeAssistant().apply { parentReply = { throw by.semya.domashka.core.ai.AiException(by.semya.domashka.core.ai.AiException.Kind.NETWORK, "Нет связи") } }
        shelf.books.removeAll { it.info.id == "b1" }; shelf.books += textbook()
        val vm = PagesViewModel(SavedStateHandle(mapOf("id" to "b1", "page" to -1)), shelf, opener, journal, main.dispatcher, assistant = ai)
        vm.requestAnswer("упр. 1")
        assertNotNull(vm.state.value.answerError)
        assertNull(vm.state.value.answer)
        assertFalse(vm().canAnswer)
    }

    // ---- Сборка 66: ответ сохраняется по заданию ----

    private class MemoryAnswerCache : by.semya.domashka.core.ai.AnswerCache {
        val map = HashMap<String, by.semya.domashka.core.ai.SavedAnswer>()
        override suspend fun get(bookId: String, page: Int, task: String) = map[by.semya.domashka.core.ai.AnswerCache.key(bookId, page, task)]
        override suspend fun put(bookId: String, page: Int, task: String, answer: String) {
            val k = by.semya.domashka.core.ai.AnswerCache.key(bookId, page, task)
            map[k] = by.semya.domashka.core.ai.SavedAnswer(k, answer, 42L)
        }
    }

    @Test
    fun savedAnswerShownAgainWithoutNewRequestAndSolveAgainAsksAi() {
        val ai = FakeAssistant()
        val cache = MemoryAnswerCache()
        shelf.books.removeAll { it.info.id == "b1" }; shelf.books += textbook(labelled = true)
        val first = PagesViewModel(SavedStateHandle(mapOf("id" to "b1", "page" to -1)), shelf, opener, journal, main.dispatcher, assistant = ai, answerCache = cache)
        first.onPage(5)
        first.requestAnswer("с. 5, упр. 3")
        assertEquals(1, ai.parentCalls.size)
        assertNull(first.state.value.answerSavedAt)
        // вышли с экрана и вернулись — новый экран, тот же ответ сразу, без запроса к ИИ
        val again = PagesViewModel(SavedStateHandle(mapOf("id" to "b1", "page" to -1)), shelf, opener, journal, main.dispatcher, assistant = ai, answerCache = cache)
        again.onPage(5)
        again.requestAnswer("с. 5, упр. 3")
        assertEquals("Упр. 3: 5 + 4 = 9.", again.state.value.answer)
        assertEquals(42L, again.state.value.answerSavedAt)
        assertEquals(1, ai.parentCalls.size)
        // «Решить заново» — запрос к ИИ, ответ перезаписан
        ai.parentReply = { "Новое решение" }
        again.requestAnswer("с. 5, упр. 3", fresh = true)
        assertEquals(2, ai.parentCalls.size)
        assertEquals("Новое решение", again.state.value.answer)
        assertNull(again.state.value.answerSavedAt)
        assertEquals("Новое решение", cache.map.values.single().answer)
        // другое задание — новый запрос
        again.requestAnswer("с. 5, упр. 4")
        assertEquals(3, ai.parentCalls.size)
    }
}
