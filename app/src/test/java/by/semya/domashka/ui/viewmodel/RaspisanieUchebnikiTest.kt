package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.core.Language
import by.semya.domashka.core.book.Book
import by.semya.domashka.core.book.BookChapter
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.BookFragment
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.pupil.Pupil
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Задача 2026-10-22-domashka-raspisanie-uchebniki: страница задания, классы учебников, расписание. */
class RaspisanieUchebnikiTest {
    @get:Rule
    val main = MainDispatcherRule()

    /** Учебник-PDF: страницы файла 0..n-1 с печатными номерами first..first+n-1. */
    private fun textbook(id: String, title: String, firstLabel: Int = 1, pages: Int = 10, grade: Int? = null) = Book(
        BookInfo(id, title, format = BookFormat.PDF, language = Language.RU, addedAt = 1, chapterCount = 1, grade = grade, sourceId = id),
        listOf(BookChapter("Учебник", (0 until pages).map { BookFragment("стр", pdfPage = it, pageLabel = (firstLabel + it).toString()) })),
    )

    private fun task(id: String = "t", subject: Subject = Subject.MATH, page: String? = "34", text: String = "с. 34, № 5") =
        DiaryEntry(id, "2026-10-12", subject, subject.title, text, page, "5", DiarySource.SCHOOLS_BY, 1L)

    // 6: страница задания — в учебнике класса ученика, нужная часть
    @Test
    fun stranica_zadaniya_v_uchebnike_klassa_uchenika() = runBlocking {
        val shelf = FakeShelf(
            listOf(
                textbook("m5", "Математика. 5 класс", firstLabel = 1, pages = 60),
                textbook("m2a", "Математика. 2 класс. Часть 1", firstLabel = 1, pages = 20),
                textbook("m2b", "Математика. 2 класс. Часть 2", firstLabel = 21, pages = 20),
            ),
        )
        val history = FakeHistory()
        val locator = TaskPageLocator(shelf, { history })
        // 2 класс, страница 34 — во второй части, страница файла 34 - 21 = 13
        assertEquals(TaskPage("m2b", 13), locator.locate(task(), "1", "2Б"))
        // 5 класс — учебник пятого класса
        assertEquals(TaskPage("m5", 33), locator.locate(task(), "2", "5"))
        // нет номера страницы — нечего открывать
        assertNull(locator.locate(task(page = null), "1", "2"))
        // нет учебника предмета
        assertNull(locator.locate(task(subject = Subject.RUSSIAN), "1", "2"))
    }

    // 6: нажатие на задание — переход к странице учебника; без учебника — к проверке
    @Test
    fun nazhatie_vedet_na_stranicu_ili_k_proverke() {
        val shelf = FakeShelf(listOf(textbook("m2", "Математика. 2 класс", firstLabel = 30, pages = 10)))
        val pupils = FakePupilStore(Pupil("1", "Иван", className = "2"))
        val store = FakeDiaryStore(listOf(task("a"), task("b", subject = Subject.RUSSIAN, text = "упр. 7", page = "40")))
        val vm = DiaryViewModel(
            SavedStateHandle(), store, FakeDiaryParser(), FakeSpeechInput(), io = main.dispatcher, today = { "2026-10-12" },
            pupils = pupils, locator = TaskPageLocator(shelf, { FakeHistory() }),
        )
        vm.openTask("a")
        val nav = vm.state.value.nav as DiaryNav.Page
        assertEquals("m2", nav.bookId)
        assertEquals(4, nav.pdfPage)
        assertTrue(nav.note.contains("№ 5"))
        vm.navHandled()
        vm.openTask("b")
        // учебника русского нет — не молчаливый переход, а причина и «Проверить без учебника»
        assertNull(vm.state.value.nav)
        assertEquals("b", vm.state.value.taskMiss!!.diaryId)
        vm.checkWithoutBook()
        assertEquals(DiaryNav.Check("b"), vm.state.value.nav)
        assertNull(vm.state.value.taskMiss)
    }

    // Задание без страницы: «§11, упр. 82», «№1.339» — по тексту учебника (журнал 22.10.2026)
    @Test
    fun zadanie_po_paragrafu_i_uprazhneniyu_bez_stranicy() {
        val pages = listOf(
            "Введение. См. § 11 далее.", "§ 10. Причастие\nТекст", "82. Это не упражнение", "§ 11. Деепричастие\nПравило",
            "Упражнение 81. Спишите", "Упражнение 82. Найдите деепричастия", "§ 12. Наречие",
        )
        val book = Book(
            BookInfo("r8", "Русский язык. 8 класс", format = BookFormat.PDF, language = Language.RU, addedAt = 1, chapterCount = 1, sourceId = "r8"),
            listOf(BookChapter("Учебник", pages.mapIndexed { i, t -> BookFragment(t, pdfPage = i, pageLabel = (100 + i).toString()) })),
        )
        val shelf = FakeShelf(listOf(book))
        val pupils = FakePupilStore(Pupil("1", "Анна", className = "8В"))
        fun entry(id: String, text: String) = DiaryEntry(id, "2026-10-12", Subject.RUSSIAN, Subject.RUSSIAN.title, text, null, null, DiarySource.SCHOOLS_BY, 1L)
        val store = FakeDiaryStore(listOf(entry("a", "§11, упр. 82"), entry("b", "§12"), entry("c", "упр. 999"), entry("d", "пересказ")))
        val vm = DiaryViewModel(
            SavedStateHandle(), store, FakeDiaryParser(), FakeSpeechInput(), io = main.dispatcher, today = { "2026-10-12" },
            pupils = pupils, locator = TaskPageLocator(shelf, { FakeHistory() }),
        )
        vm.openTask("a")
        assertEquals(5, (vm.state.value.nav as DiaryNav.Page).pdfPage)
        vm.navHandled()
        vm.openTask("b")
        assertEquals(6, (vm.state.value.nav as DiaryNav.Page).pdfPage)
        vm.navHandled()
        vm.openTask("c")
        assertNull(vm.state.value.nav)
        assertEquals(by.semya.domashka.ui.UiText.Res(by.semya.domashka.R.string.diary_task_not_found, listOf("Русский язык. 8 класс", "упр. 999")), vm.state.value.taskMiss!!.text)
        vm.openTask("d")
        assertEquals(by.semya.domashka.ui.UiText.Res(by.semya.domashka.R.string.diary_task_no_ref), vm.state.value.taskMiss!!.text)
    }

    // 3–4: класс учебника, отбор по классу ученика, ручная правка
    @Test
    fun knigi_po_klassu_uchenika_i_pravka_klassa() {
        val shelf = FakeShelf(
            listOf(
                textbook("m2", "Математика. 2 класс"),
                textbook("m5", "Математика. 5 класс"),
                textbook("x", "Сказки"),
            ),
        )
        val pupils = FakePupilStore(Pupil("1", "Иван", className = "2А"), Pupil("2", "Анна", className = "5"))
        val vm = LibraryViewModel(shelf, FakeDownloads(), io = main.dispatcher, pupils = pupils)
        assertEquals(2, vm.state.value.pupilGrade)
        assertEquals(setOf("m2", "x"), vm.state.value.shownBooks.map { it.id }.toSet())
        vm.setOnlyPupil(false)
        assertEquals(3, vm.state.value.shownBooks.size)
        vm.setOnlyPupil(true)
        runBlocking { pupils.select("2") }
        assertEquals(setOf("m5", "x"), vm.state.value.shownBooks.map { it.id }.toSet())
        // «Сказки» вручную отнесли ко 2 классу — у Анны (5 класс) их больше не видно
        vm.askGrade("x")
        vm.setGrade(2)
        assertEquals(listOf("m5"), vm.state.value.shownBooks.map { it.id })
    }

    // 1–2: расписание как в e-schools — звонки, четверти и каникулы, уроки, предметы
    @Test
    fun raspisanie_kak_v_eschools() {
        fun lesson(id: String, date: String, n: Int, time: String, subj: Subject, text: String = "") =
            DiaryEntry(id, date, subj, subj.title, text, null, null, DiarySource.SCHOOLS_BY, 1L, lessonNumber = n, startTime = time)
        val diaries = mapOf(
            "1" to FakeDiaryStore(listOf(lesson("a", "2026-10-12", 1, "08:00", Subject.MATH), lesson("b", "2026-10-12", 2, "08:55", Subject.READING, "с. 12"))),
            "2" to FakeDiaryStore(),
        )
        val pupils = FakePupilStore()
        val vm = ScheduleViewModel(pupils, { diaries.getValue(it) }, io = main.dispatcher, today = { "2026-10-12" })
        val s = vm.state.value
        assertEquals(ScheduleSection.MENU, s.section)
        assertEquals(listOf("08:00", "08:55"), s.bells.map { it.startTime })
        assertEquals("2026-10-12", s.classWeekMonday)
        assertEquals(listOf("Математика", "Литературное чтение"), s.classWeek.first().lessons.map { it.subject })
        assertEquals(listOf("Литературное чтение", "Математика"), s.subjects)
        assertEquals(4, s.calendar!!.quarters.size)
        vm.open(ScheduleSection.BELLS)
        assertEquals(ScheduleSection.BELLS, vm.state.value.section)
        assertTrue(vm.onBack())
        assertEquals(ScheduleSection.MENU, vm.state.value.section)
        assertTrue(!vm.onBack())
        runBlocking { pupils.select("2") }
        assertTrue(vm.state.value.nothingLoaded)
    }

    // «Математика» в 8 классе — алгебра и геометрия: берётся учебник, в котором есть само упражнение
    @Test
    fun matematika_algebra_ili_geometriya_po_uprazhneniyu() = runBlocking {
        fun pdf(id: String, title: String, pages: List<String>) = Book(
            BookInfo(id, title, format = BookFormat.PDF, language = Language.RU, addedAt = 1, chapterCount = 1, sourceId = id),
            listOf(BookChapter("Учебник", pages.mapIndexed { i, t -> BookFragment(t, pdfPage = i, pageLabel = (1 + i).toString()) })),
        )
        val shelf = FakeShelf(
            listOf(
                pdf("al", "Алгебра. 8 класс", listOf("§ 3. Корни", "Упражнение 12. Вычислите")),
                pdf("ge", "Геометрия. 8 класс", listOf("§ 3. Трапеция", "текст", "Упражнение 50. Докажите")),
            ),
        )
        val locator = TaskPageLocator(shelf, { FakeHistory() })
        fun e(text: String) = DiaryEntry("x", "2026-10-12", Subject.MATH, "Математика", text, null, null, DiarySource.SCHOOLS_BY, 1L)
        assertEquals(TaskPage("ge", 2), locator.locate(e("§3, упр. 50"), "1", "8В"))
        assertEquals(TaskPage("al", 1), locator.locate(e("§3, упр. 12"), "1", "8В"))
    }

    // Сборка 66 (проверка по всем заданиям Анны): «С.74,№1-5» открывал алгебру на странице с первым «1.» в книге,
    // а не стр. 74. Страница указана — учебник, где на этой странице есть номер упражнения
    @Test
    fun stranica_i_nomer_v_neskolkih_uchebnikah() = runBlocking {
        fun pdf(id: String, title: String, pages: List<String>) = Book(
            BookInfo(id, title, format = BookFormat.PDF, language = Language.RU, addedAt = 1, chapterCount = 1, sourceId = id),
            listOf(BookChapter("Учебник", pages.mapIndexed { i, t -> BookFragment(t, pdfPage = i, pageLabel = (1 + i).toString()) })),
        )
        val shelf = FakeShelf(
            listOf(
                pdf("al", "Алгебра. 8 класс", listOf("1. Вычислите", "текст", "текст про функции")),
                pdf("ge", "Геометрия. 8 класс", listOf("текст", "текст", "1. Докажите\n2. Найдите")),
            ),
        )
        val locator = TaskPageLocator(shelf, { FakeHistory() })
        fun e(text: String, page: String) = DiaryEntry("x", "2026-10-12", Subject.MATH, "Математика", text, page, "1", DiarySource.SCHOOLS_BY, 1L)
        assertEquals(TaskPage("ge", 2), locator.locate(e("С.3,№1-5 (все б)", "3"), "1", "8В"))
        // упражнения на странице нет ни в одном учебнике — страница в первом
        assertEquals(TaskPage("al", 1), locator.locate(e("С.2,№7", "2"), "1", "8В"))
    }

    // Сборка 66: химия — «§ 12 Задания 3, 7» и «§1-11 (повторить)» открывали «Сборник задач по химии»
    @Test
    fun paragraf_v_uchebnike_a_ne_v_sbornike() = runBlocking {
        fun pdf(id: String, title: String, pages: List<String>) = Book(
            BookInfo(id, title, format = BookFormat.PDF, language = Language.RU, addedAt = 1, chapterCount = 1, sourceId = id),
            listOf(BookChapter("Учебник", pages.mapIndexed { i, t -> BookFragment(t, pdfPage = i, pageLabel = (1 + i).toString()) })),
        )
        val shelf = FakeShelf(
            listOf(
                pdf("sb", "Сборник задач по химии", listOf("§ 1. Повторение\nЗадание 3. Назовите", "Задание 3. Составьте")),
                pdf("uc", "Химия: учебное пособие", listOf("§ 1. Вещества", "текст", "§ 12. Оксиды", "Задания\n3. Напишите")),
            ),
        )
        val locator = TaskPageLocator(shelf, { FakeHistory() })
        fun e(text: String) = DiaryEntry("x", "2026-10-12", Subject.OTHER, "Химия", text, null, null, DiarySource.SCHOOLS_BY, 1L)
        assertEquals(TaskPage("uc", 3), locator.locate(e("§ 12 Задания 3, 7"), "1", "8В"))
        assertEquals(TaskPage("uc", 0), locator.locate(e("§1-11 (повторить)"), "1", "8В"))
    }

    // Тяжёлый учебник открыт страницами-картинками (в отрывках текста нет): § и страница ищутся в тексте
    // самого PDF, а промах с образцом строк «§» уходит в журнал (снимок 22.10.2026, «География. 8 класс»)
    @Test
    fun uchebnik_kartinkami_poisk_po_tekstu_pdf() = runBlocking {
        val pictures = Book(
            BookInfo("geo", "География. Страны и народы. 8 класс", format = BookFormat.PDF, language = Language.RU, addedAt = 1, chapterCount = 1, sourceId = "geo", textless = true),
            listOf(BookChapter("Страницы 1–5", (0 until 5).map { BookFragment("", pdfPage = it) })),
        )
        val base = FakeShelf(listOf(pictures))
        var extracted = 0
        val shelf = object : BookShelf by base {
            override suspend fun pageTexts(id: String): Map<Int, String> {
                extracted++
                return mapOf(1 to "  Тема 2\n  § 11. Население\n  40", 3 to "  § 12. Хозяйство\n  текст\n  42", 4 to "43\nтекст")
            }
        }
        val misses = ArrayList<String>()
        val locator = TaskPageLocator(shelf, { FakeHistory() }) { misses += it }
        fun e(text: String, page: String? = null) =
            DiaryEntry("x", "2026-10-22", Subject.OTHER, "География", text, page, null, DiarySource.SCHOOLS_BY, 1L)
        assertEquals(TaskPage("geo", 3), locator.locate(e("§12"), "1", "8В"))
        assertEquals(TaskPage("geo", 4), locator.locate(e("стр. 43", page = "43"), "1", "8В"))
        assertNull(locator.locate(e("§30"), "1", "8В"))
        assertTrue(misses.single().contains("§ 11. Население"))
    }
}
