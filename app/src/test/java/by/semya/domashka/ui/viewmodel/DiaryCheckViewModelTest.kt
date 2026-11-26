package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.DiaryTask
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.homework.DiaryCheckMode
import by.semya.domashka.core.homework.NotebookReview
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Сборка 74: «Проверить» из дневника — без выбора учебника, режим по предмету, фото не теряется без сети. */
class DiaryCheckViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private class MemPhotos : NotebookPhotoStore {
        val files = mutableMapOf<String, PageImage>()
        override suspend fun save(diaryId: String, image: PageImage) { files[diaryId] = image }
        override suspend fun load(diaryId: String) = files[diaryId]
        override suspend fun delete(diaryId: String) { files.remove(diaryId) }
    }

    private val photos = MemPhotos()
    private val marked = mutableListOf<Pair<String, TaskOutcome>>()
    private val asked = mutableListOf<DiaryTask>()
    private val spoken = mutableListOf<String>()
    private var reviewer: (DiaryTask) -> NotebookReview = {
        NotebookReview(true, 4, 5, 3, "Почти верно.", listOf("во втором примере — проверь вычитание"))
    }
    private val photo = PageImage(ByteArray(100) { 1 })

    private fun entry(subject: Subject, name: String, text: String) =
        diaryEntry("e1", "2026-11-13", subject = subject, text = text).copy(subjectName = name)

    private fun vm(
        e: DiaryEntry?,
        grade: Int? = 2,
        page: FoundTaskPage? = null,
    ) = DiaryCheckViewModel(
        savedState = SavedStateHandle(mapOf(DiaryCheckViewModel.ARG_DIARY_ID to "e1")),
        loadEntry = { id -> e?.takeIf { it.id == id } },
        grade = grade,
        findPage = { page },
        review = { task, _ -> asked += task; reviewer(task) },
        photos = photos,
        markChecked = { id, o -> marked += id to o },
        speak = { t, _ -> spoken += t },
        io = UnconfinedTestDispatcher(main.dispatcher.scheduler),
    )

    @Test
    fun `math opens notebook check right away with subject and task from diary`() {
        val v = vm(entry(Subject.MATH, "Математика", "с. 45, № 3, 5"))
        val s = v.state.value
        assertEquals(DiaryCheckMode.NOTEBOOK, s.mode)
        assertEquals(DiaryCheckBusy.NONE, s.busy)
        assertEquals("Математика", s.subjectName)
        assertEquals("с. 45, № 3, 5", s.task)
        assertNull(s.nav)
        assertFalse(s.hasPhoto)
    }

    @Test
    fun `photo is reviewed with diary task and textbook page, diary marked with outcome`() {
        val v = vm(entry(Subject.MATH, "Математика", "с. 45, № 3"), page = FoundTaskPage("b1", 46, "№ 3. Реши примеры…", null))
        v.onPhoto { photo }
        val s = v.state.value
        assertEquals(DiaryCheckBusy.NONE, s.busy)
        val r = s.review!!
        assertEquals(4, r.correctness)
        assertEquals(1, asked.size)
        assertEquals("с. 45, № 3", asked[0].text)
        assertEquals("№ 3. Реши примеры…", asked[0].pageText)
        assertEquals(2, asked[0].grade)
        assertEquals(listOf("e1" to TaskOutcome.DONE_WITH_MISTAKES), marked)
        assertTrue("проверенное фото удаляется", photos.files.isEmpty())
        assertEquals(listOf("Почти верно."), spoken)
    }

    @Test
    fun `no network keeps photo and retry checks it without new shot`() {
        reviewer = { throw AiException(AiException.Kind.NETWORK, "Нет связи") }
        val v = vm(entry(Subject.RUSSIAN, "Русский язык", "упр. 12"))
        v.onPhoto { photo }
        var s = v.state.value
        assertTrue(s.offline)
        assertTrue(s.hasPhoto)
        assertTrue(s.error!!.contains("Фото сохранено"))
        assertNotNull(photos.files["e1"])
        assertTrue(marked.isEmpty())
        // Экран закрыли и открыли снова — фото на месте
        val again = vm(entry(Subject.RUSSIAN, "Русский язык", "упр. 12"))
        assertTrue(again.state.value.hasPhoto)
        reviewer = { NotebookReview(true, 5, 5, 5, "Молодец!", emptyList()) }
        again.retry()
        s = again.state.value
        assertNull(s.error)
        assertTrue(s.review!!.allRight)
        assertEquals(listOf("e1" to TaskOutcome.DONE), marked)
        assertTrue(photos.files.isEmpty())
    }

    @Test
    fun `unreadable photo is not an outcome and asks for new shot`() {
        reviewer = { NotebookReview(false, null, null, null, "Не могу разобрать — сфотографируй ближе.", emptyList()) }
        val v = vm(entry(Subject.MATH, "Математика", "с. 45"))
        v.onPhoto { photo }
        assertTrue(marked.isEmpty())
        assertFalse(v.state.value.review!!.legible)
        v.again()
        assertNull(v.state.value.review)
    }

    @Test
    fun `literature of 2nd grade goes straight to reading check of the found page`() {
        val v = vm(
            entry(Subject.READING, "Литературное чтение", "с. 30–31, читать"),
            page = FoundTaskPage("lit", 31, "текст", ReadTarget(2, 5)),
        )
        assertEquals(DiaryCheckMode.READING, v.state.value.mode)
        assertEquals(DiaryCheckNav.Reading("lit", ReadTarget(2, 5)), v.state.value.nav)
        v.navHandled()
        v.readingAgain()
        assertEquals(DiaryCheckNav.Reading("lit", ReadTarget(2, 5)), v.state.value.nav)
    }

    @Test
    fun `literature without found page goes to reading check by photo`() {
        val v = vm(entry(Subject.READING, "Литературное чтение", "с. 50–51, читать"))
        assertEquals(DiaryCheckNav.ReadingByPhoto, v.state.value.nav)
    }

    @Test
    fun `literature by heart goes to poem mode`() {
        val v = vm(entry(Subject.READING, "Литературное чтение", "выучить стихотворение наизусть"))
        assertEquals(DiaryCheckMode.POEM, v.state.value.mode)
        assertEquals(DiaryCheckNav.Poem("e1"), v.state.value.nav)
    }

    @Test
    fun `literature of 8th grade is notebook check`() {
        val v = vm(entry(Subject.READING, "Русская литература", "ответить на вопросы с. 40"), grade = 8)
        assertEquals(DiaryCheckMode.NOTEBOOK, v.state.value.mode)
        assertNull(v.state.value.nav)
    }

    @Test
    fun `belarusian subject is reviewed in belarusian`() {
        val v = vm(entry(Subject.BELARUSIAN, "Беларуская мова", "пр. 12"))
        v.onPhoto { photo }
        assertEquals(Language.BE, asked[0].language)
    }

    @Test
    fun `missing diary entry shows message`() {
        val v = vm(null)
        assertEquals("Задание не найдено в дневнике.", v.state.value.error)
        v.onPhoto { photo }
        assertTrue(asked.isEmpty())
    }
}
