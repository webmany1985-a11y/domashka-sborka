package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FileDiaryStoreTest {
    private lateinit var dir: File
    private lateinit var file: File
    private var now = 1000L
    private var seq = 0

    @Before fun setUp() {
        dir = Files.createTempDirectory("domashka-diary").toFile()
        file = File(dir, "diary.json")
    }

    @After fun tearDown() { dir.deleteRecursively() }

    private fun store() = FileDiaryStore(file, clock = { now }, newId = { "id${++seq}" })

    private fun draft(text: String, subject: Subject = Subject.MATH, name: String = "Математика", date: String = "2026-10-13") =
        DiaryDraft(date, subject, name, text, "34", "5")

    @Test fun emptyWhenNoFile() = runBlocking { assertEquals(emptyList<DiaryEntry>(), store().load()) }

    @Test fun mergeAddsAndSurvivesRestart() = runBlocking {
        val r = store().merge(listOf(draft("с. 34 упр. 5")), DiarySource.SCHOOLS_BY)
        assertEquals(DiaryMergeResult(1, 0), r)
        val e = store().load().single()
        assertEquals("id1", e.id); assertEquals(DiarySource.SCHOOLS_BY, e.source)
        assertEquals("34", e.page); assertEquals(1000L, e.createdAt); assertFalse(e.checked)
        assertTrue(file.readText().contains("\"version\": 1") || file.readText().contains("\"version\":1"))
    }

    @Test fun duplicateIgnoringCasePunctuationAndSpaces() = runBlocking {
        val s = store()
        s.merge(listOf(draft("С. 34, упр. 5.")), DiarySource.SCHOOLS_BY)
        val r = s.merge(listOf(draft("с 34 упр 5")), DiarySource.SCHOOLS_BY)
        assertEquals(DiaryMergeResult(0, 0, 1), r)
        assertEquals(1, s.load().size)
    }

    @Test fun duplicateOfManualEntryNotAddedBySchoolsBy() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.MANUAL)
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(draft("Упр 5")), DiarySource.SCHOOLS_BY))
    }

    @Test fun changedSchoolsByTextReplacesAndClearsChecked() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.SCHOOLS_BY)
        now = 2000
        s.setChecked("id1", true)
        assertEquals(2000L, s.load().single().checkedAt)
        val r = s.merge(listOf(draft("упр. 6")), DiarySource.SCHOOLS_BY)
        assertEquals(DiaryMergeResult(0, 1), r)
        val e = s.load().single()
        assertEquals("id1", e.id); assertEquals("упр. 6", e.text); assertFalse(e.checked); assertNull(e.checkedAt)
        assertEquals("упр. 6", e.schoolsText); assertEquals("2026-10-13", e.schoolsDate)
    }

    // ручная запись выгрузку не перекрывает: задание учителя с другим текстом добавляется
    @Test fun changedTextDoesNotReplaceManualEntry() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.MANUAL)
        assertEquals(DiaryMergeResult(1, 0, 0), s.merge(listOf(draft("упр. 6")), DiarySource.SCHOOLS_BY))
        val all = s.load()
        assertEquals(listOf("упр. 5", "упр. 6"), all.map { it.text })
        assertEquals(DiarySource.MANUAL, all[0].source); assertNull(all[0].schoolsText)
        assertEquals(DiarySource.SCHOOLS_BY, all[1].source); assertEquals("упр. 6", all[1].schoolsText)
        // повторная выгрузка ничего не добавляет
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(draft("упр. 6")), DiarySource.SCHOOLS_BY))
        assertEquals(2, s.load().size)
    }

    /** Правка вручную, как её делает экран «Изменить»: source → MANUAL, schoolsText/schoolsDate сохраняются. */
    private suspend fun editByHand(s: FileDiaryStore, id: String, text: String? = null, date: String? = null) {
        s.update(id) { it.copy(text = text ?: it.text, date = date ?: it.date, source = DiarySource.MANUAL) }
    }

    @Test fun editedSchoolsByEntryIsNotDuplicatedByReExport() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.SCHOOLS_BY)
        editByHand(s, "id1", text = "упр. 5, 6")
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(draft("упр. 5")), DiarySource.SCHOOLS_BY))
        assertEquals(listOf("упр. 5, 6"), s.load().map { it.text })
    }

    @Test fun teacherChangedEditedTaskAddsNewEntryAndKeepsEdited() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.SCHOOLS_BY)
        editByHand(s, "id1", text = "упр. 5, 6")
        s.setChecked("id1", true, TaskOutcome.DONE)
        assertEquals(DiaryMergeResult(1, 0, 0), s.merge(listOf(draft("упр. 7")), DiarySource.SCHOOLS_BY))
        val all = s.load()
        assertEquals(2, all.size)
        val edited = all.single { it.id == "id1" }
        assertEquals("упр. 5, 6", edited.text); assertEquals(DiarySource.MANUAL, edited.source)
        assertTrue(edited.checked); assertEquals(TaskOutcome.DONE, edited.outcome); assertEquals("упр. 5", edited.schoolsText)
        val fresh = all.single { it.id != "id1" }
        assertEquals("упр. 7", fresh.text); assertEquals(DiarySource.SCHOOLS_BY, fresh.source)
        // и дальше выгрузка того же — без изменений
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(draft("упр. 7")), DiarySource.SCHOOLS_BY))
        assertEquals(2, s.load().size)
    }

    @Test fun movedEditedEntryIsNotReturnedByReExport() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.SCHOOLS_BY)
        editByHand(s, "id1", date = "2026-10-15") // перенесли на другой день
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(draft("упр. 5")), DiarySource.SCHOOLS_BY))
        val e = s.load().single()
        assertEquals("2026-10-15", e.date); assertEquals("2026-10-13", e.schoolsDate)
    }

    @Test fun schoolsMatchRequiresSameDaySubjectAndText() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.SCHOOLS_BY)
        editByHand(s, "id1", text = "упр. 5, 6")
        // тот же текст, но другой день или предмет — другое задание
        assertEquals(DiaryMergeResult(1, 0, 0), s.merge(listOf(draft("упр. 5", date = "2026-10-14")), DiarySource.SCHOOLS_BY))
        assertEquals(DiaryMergeResult(1, 0, 0), s.merge(listOf(draft("упр. 5", Subject.OTHER, "Литература")), DiarySource.SCHOOLS_BY))
        // вписанное вручную совпадение по schoolsText не ищет
        assertEquals(DiaryMergeResult(1, 0, 0), s.merge(listOf(draft("упр. 5")), DiarySource.MANUAL))
    }

    @Test fun updateIsAtomicAndKeepsId() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.MANUAL)
        assertEquals("б", s.update("id1") { it.copy(id = "чужой", text = "б") }?.text)
        assertEquals(listOf("id1" to "б"), s.load().map { it.id to it.text })
        assertNull(s.update("нет-такого") { it.copy(text = "в") })
        assertEquals(1, s.load().size)
    }

    @Test fun mergeCountsSkippedDrafts() = runBlocking {
        val s = store()
        val r = s.merge(listOf(draft("упр. 5"), draft("Упр 5"), draft("  ")), DiarySource.SCHOOLS_BY)
        assertEquals(DiaryMergeResult(1, 0, 2), r)
    }

    @Test fun otherSubjectsWithDifferentNamesAreIndependent() = runBlocking {
        val s = store()
        s.merge(listOf(draft("слова", Subject.OTHER, "Англ. яз.")), DiarySource.SCHOOLS_BY)
        val r = s.merge(listOf(draft("песня", Subject.OTHER, "Музыка")), DiarySource.SCHOOLS_BY)
        assertEquals(DiaryMergeResult(1, 0), r)
    }

    @Test fun twoLessonsSameSubjectSameDayBothKeptOnRepeat() = runBlocking {
        val s = store()
        val two = listOf(draft("упр. 5"), draft("упр. 6"))
        assertEquals(DiaryMergeResult(2, 0), s.merge(two, DiarySource.SCHOOLS_BY))
        assertEquals(DiaryMergeResult(0, 0, 2), s.merge(two, DiarySource.SCHOOLS_BY))
        assertEquals(2, s.load().size)
    }

    @Test fun putReplacesById() = runBlocking {
        val s = store()
        val e = DiaryEntry("x", "2026-10-13", Subject.MATH, "Математика", "а", source = DiarySource.MANUAL, createdAt = 1)
        s.put(e); s.put(e.copy(text = "б"))
        assertEquals(listOf("б"), s.load().map { it.text })
    }

    @Test fun loadSortedByDateThenCreatedAt() = runBlocking {
        val s = store()
        s.put(DiaryEntry("a", "2026-10-14", Subject.MATH, "М", "1", source = DiarySource.MANUAL, createdAt = 5))
        s.put(DiaryEntry("b", "2026-10-13", Subject.MATH, "М", "2", source = DiarySource.MANUAL, createdAt = 9))
        s.put(DiaryEntry("c", "2026-10-13", Subject.MATH, "М", "3", source = DiarySource.MANUAL, createdAt = 2))
        assertEquals(listOf("c", "b", "a"), s.load().map { it.id })
    }

    @Test fun setCheckedAndDelete() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.MANUAL)
        s.setChecked("id1", true)
        assertTrue(s.load().single().checked)
        s.setChecked("id1", false)
        assertFalse(s.load().single().checked)
        s.setChecked("нет-такого", true) // не падает
        s.delete("id1"); s.delete("id1")
        assertTrue(s.load().isEmpty())
    }

    @Test fun corruptFileIsMovedAsideNotOverwritten() = runBlocking {
        file.writeText("{это не json")
        val s = store()
        assertTrue(s.load().isEmpty())
        val bad = s.quarantinedTo
        assertNotNull(bad)
        assertEquals("diary.bad-1000.json", bad!!.name)
        assertEquals("{это не json", bad.readText())
        s.merge(listOf(draft("упр. 5")), DiarySource.MANUAL)
        assertEquals(1, s.load().size)
        assertEquals("{это не json", bad.readText())
    }

    @Test fun newerFormatVersionIsNotTouched() = runBlocking {
        file.writeText("""{"version":99,"entries":[]}""")
        val s = store()
        try { s.load(); throw AssertionError("ожидалось исключение") } catch (e: DiaryStoreException) { /* ok */ }
        assertTrue(file.exists())
        assertNull(s.quarantinedTo)
    }

    @Test fun unknownFieldsTolerated() = runBlocking {
        file.writeText("""{"version":1,"extra":1,"entries":[{"id":"q","date":"2026-10-13","subject":"MATH","subjectName":"М","text":"т","source":"MANUAL","createdAt":1,"новое":true}]}""")
        assertEquals("q", store().load().single().id)
    }

    @Test fun concurrentMergesDoNotLoseRecords() = runBlocking {
        val s = store()
        (1..20).map { i -> async { s.merge(listOf(draft("упр. $i")), DiarySource.MANUAL) } }.awaitAll()
        assertEquals(20, s.load().size)
    }

    @Test fun outcomeSavedClearedOnUncheckAndOnSchoolsByReplace() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.SCHOOLS_BY)
        s.setChecked("id1", true, TaskOutcome.DONE_WITH_MISTAKES)
        assertEquals(TaskOutcome.DONE_WITH_MISTAKES, store().load().single().outcome)
        s.setChecked("id1", false)
        assertNull(s.load().single().outcome)
        s.setChecked("id1", true, TaskOutcome.DONE)
        assertEquals(TaskOutcome.DONE, s.load().single().outcome)
        s.merge(listOf(draft("упр. 6")), DiarySource.SCHOOLS_BY) // учитель поправил
        val e = s.load().single()
        assertFalse(e.checked); assertNull(e.outcome)
    }

    @Test fun checkedWithoutOutcomeKeepsNullOutcome() = runBlocking {
        val s = store()
        s.merge(listOf(draft("упр. 5")), DiarySource.MANUAL)
        s.setChecked("id1", true)
        val e = s.load().single()
        assertTrue(e.checked); assertNull(e.outcome)
    }

    @Test fun oldFormatFileWithoutOutcomeIsRead() = runBlocking {
        file.writeText("""{"version":1,"entries":[{"id":"q","date":"2026-10-13","subject":"MATH","subjectName":"М","text":"т","source":"MANUAL","createdAt":1,"checked":true,"checkedAt":5}]}""")
        val e = store().load().single()
        assertTrue(e.checked); assertNull(e.outcome)
    }

    @Test fun oldFormatFileWithoutSchoolsFieldsIsReadAndEditedLegacyEntryGetsThem() = runBlocking {
        file.writeText("""{"version":1,"entries":[{"id":"q","date":"2026-10-13","subject":"MATH","subjectName":"Математика","text":"упр. 5","source":"SCHOOLS_BY","createdAt":1}]}""")
        val s = store()
        val e = s.load().single()
        assertNull(e.schoolsText); assertNull(e.schoolsDate)
        // повторная выгрузка старой записи — без изменений; замена другим текстом ставит поля
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(draft("упр. 5")), DiarySource.SCHOOLS_BY))
        assertEquals(DiaryMergeResult(0, 1, 0), s.merge(listOf(draft("упр. 6")), DiarySource.SCHOOLS_BY))
        assertEquals("упр. 6", s.load().single().schoolsText)
    }

    // --- строки уроков schools.by (задача 2026-10-21-domashka-dva-uchenika)

    private fun row(subject: Subject = Subject.MATH, name: String = "Математика", date: String = "2026-10-13", n: Int? = 1, time: String? = "08:30", mark: String? = null, text: String = "") =
        DiaryDraft(date, subject, name, text, null, null, lessonNumber = n, startTime = time, mark = mark)

    @Test fun lessonRowWithoutHomeworkIsSavedAndRepeatIsNotDuplicated() = runBlocking {
        val s = store()
        val rows = listOf(row(n = 1), row(Subject.RUSSIAN, "Русский язык", n = 2, time = "09:25"))
        assertEquals(DiaryMergeResult(2, 0, 0), s.merge(rows, DiarySource.SCHOOLS_BY))
        val e = s.load()
        assertEquals(listOf("", ""), e.map { it.text })
        assertEquals(listOf(1, 2), e.map { it.lessonNumber }); assertEquals("08:30", e[0].startTime)
        assertFalse(e[0].hasHomework)
        assertEquals(DiaryMergeResult(0, 0, 2), s.merge(rows, DiarySource.SCHOOLS_BY))
        assertEquals(2, s.load().size)
    }

    @Test fun twoRowsOfSameSubjectSameDayDifferByLessonNumber() = runBlocking {
        val s = store()
        val two = listOf(row(n = 1), row(n = 4, time = "12:00"))
        assertEquals(DiaryMergeResult(2, 0, 0), s.merge(two, DiarySource.SCHOOLS_BY))
        assertEquals(DiaryMergeResult(0, 0, 2), s.merge(two, DiarySource.SCHOOLS_BY))
    }

    @Test fun rowWithoutAnyLessonInfoOrFromOtherSourceIsSkipped() = runBlocking {
        val s = store()
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(row(n = null, time = null)), DiarySource.SCHOOLS_BY))
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(row(n = 1)), DiarySource.MANUAL))
        assertTrue(s.load().isEmpty())
    }

    @Test fun markAppearingAfterLessonUpdatesDuplicateRow() = runBlocking {
        val s = store()
        s.merge(listOf(row()), DiarySource.SCHOOLS_BY)
        assertEquals(DiaryMergeResult(0, 1, 0), s.merge(listOf(row(mark = "9")), DiarySource.SCHOOLS_BY))
        assertEquals("9", s.load().single().mark)
        // отметка пропала в ответе — прежняя остаётся; новая заменяет
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(row(mark = null)), DiarySource.SCHOOLS_BY))
        assertEquals("9", s.load().single().mark)
        assertEquals(DiaryMergeResult(0, 1, 0), s.merge(listOf(row(mark = "10")), DiarySource.SCHOOLS_BY))
        assertEquals("10", s.load().single().mark)
    }

    @Test fun duplicateWithHomeworkGetsMarkNumberAndTimeKeepingCheckedState() = runBlocking {
        val s = store()
        s.merge(listOf(draft("с. 34 упр. 5")), DiarySource.SCHOOLS_BY)
        s.setChecked("id1", true, TaskOutcome.DONE)
        val again = draft("с. 34, упр. 5").copy(lessonNumber = 3, startTime = "10:15", mark = "7")
        assertEquals(DiaryMergeResult(0, 1, 0), s.merge(listOf(again), DiarySource.SCHOOLS_BY))
        val e = s.load().single()
        assertEquals(3, e.lessonNumber); assertEquals("10:15", e.startTime); assertEquals("7", e.mark)
        assertTrue(e.checked); assertEquals(TaskOutcome.DONE, e.outcome)
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(again), DiarySource.SCHOOLS_BY))
    }

    @Test fun homeworkAppearingOnExistingRowFillsItInPlace() = runBlocking {
        val s = store()
        s.merge(listOf(row()), DiarySource.SCHOOLS_BY)
        val withText = row().copy(text = "упр. 7", number = "7")
        assertEquals(DiaryMergeResult(0, 1, 0), s.merge(listOf(withText), DiarySource.SCHOOLS_BY))
        val e = s.load().single()
        assertEquals("упр. 7", e.text); assertEquals(1, e.lessonNumber); assertTrue(e.hasHomework)
        // и повтор строки без задания не стирает записанное задание
        assertEquals(DiaryMergeResult(0, 0, 1), s.merge(listOf(row()), DiarySource.SCHOOLS_BY))
        assertEquals("упр. 7", s.load().single().text)
    }

    @Test fun sameHomeworkOnTwoLessonsOfOneDayKeepsBothRows() = runBlocking {
        val s = store()
        val two = listOf(draft("упр. 5").copy(lessonNumber = 1), draft("упр. 5").copy(lessonNumber = 4))
        assertEquals(DiaryMergeResult(2, 0, 0), s.merge(two, DiarySource.SCHOOLS_BY))
        assertEquals(DiaryMergeResult(0, 0, 2), s.merge(two, DiarySource.SCHOOLS_BY))
        assertEquals(listOf(1, 4), s.load().map { it.lessonNumber })
    }

    @Test fun lessonDetailsFromEschoolsAreStoredAndNotWipedByEmptyReload() = runBlocking {
        val d = DiaryDraft(
            "2026-10-27", Subject.OTHER, "Английский язык", "упр. 2,3, стр. 26-27", lessonNumber = 2, startTime = "08:55", mark = "9",
            topic = "Present Perfect", teacherMessage = "Принести тетрадь", markComment = "устно", teacher = "Иванова А. Б.",
            lessonId = "L2", hasAttachments = true,
        )
        store().merge(listOf(d), DiarySource.SCHOOLS_BY)
        val e = store().load().single()
        assertEquals("Present Perfect", e.topic)
        assertEquals("Принести тетрадь", e.teacherMessage)
        assertEquals("устно", e.markComment)
        assertEquals("Иванова А. Б.", e.teacher)
        assertEquals("L2", e.lessonId)
        assertTrue(e.hasAttachments)
        // Повторная выгрузка без темы и учителя прежнее не стирает; файлы сняли — признак снимается
        store().merge(listOf(d.copy(topic = null, teacher = null, hasAttachments = false)), DiarySource.SCHOOLS_BY)
        val again = store().load().single()
        assertEquals("Present Perfect", again.topic)
        assertEquals("Иванова А. Б.", again.teacher)
        assertFalse(again.hasAttachments)
    }

    @Test fun oldFilesWithoutLessonDetailsAreRead() = runBlocking {
        file.writeText("""{"version":1,"entries":[{"id":"a","date":"2026-10-13","subject":"MATH","subjectName":"Математика","text":"№5","source":"SCHOOLS_BY","createdAt":1}]}""")
        val e = store().load().single()
        assertNull(e.topic)
        assertFalse(e.hasAttachments)
    }

    // Снимок 12.11.2026: задания с фото вставали отдельными строками в конце дня вместо уроков расписания
    @Test fun photoTaskGoesIntoExistingLesson() = runBlocking {
        val d = "2026-11-12"
        fun row(n: Int, time: String, subject: Subject, name: String) = DiaryDraft(d, subject, name, "", lessonNumber = n, startTime = time)
        val s = store()
        s.merge(listOf(
            row(4, "11:15", Subject.OTHER, "Человек и мир"),
            row(5, "12:10", Subject.READING, "Беларуская літаратура (літаратурнае чытанне)"),
            row(6, "13:05", Subject.RUSSIAN, "Русский язык"),
        ), DiarySource.SCHOOLS_BY)
        val photo = listOf(
            DiaryDraft(d, Subject.READING, "Літаратурнае чытанне", "стар. 57, на памяць", "57", null),
            DiaryDraft(d, Subject.OTHER, "Человек и мир", "стр. 44–48, отв. на вопр.", "44-48", null),
            DiaryDraft(d, Subject.MATH, "Математика", "с. 20 № 3", "20", "3"),
        )
        val r = s.merge(photo, DiarySource.PHOTO)
        assertEquals(DiaryMergeResult(1, 2), r)
        val all = s.load()
        assertEquals(4, all.size)
        val lit = all.single { it.lessonNumber == 5 }
        assertEquals("стар. 57, на памяць", lit.text); assertEquals("12:10", lit.startTime); assertEquals(DiarySource.PHOTO, lit.source)
        assertEquals("стр. 44–48, отв. на вопр.", all.single { it.lessonNumber == 4 }.text)
        assertEquals("", all.single { it.lessonNumber == 6 }.text)
        // Математики в расписании нет — новая строка без № урока
        assertNull(all.single { it.subject == Subject.MATH }.lessonNumber)

        // Повторная выгрузка schools.by: строки уроков вписанное не стирают и не задваивают
        s.merge(listOf(row(5, "12:10", Subject.READING, "Беларуская літаратура (літаратурнае чытанне)")), DiarySource.SCHOOLS_BY)
        assertEquals("стар. 57, на памяць", s.load().single { it.lessonNumber == 5 }.text)
        assertEquals(4, s.load().size)
        // Задание учителя на тот же урок ложится рядом, вписанное с фото остаётся
        s.merge(listOf(DiaryDraft(d, Subject.READING, "Беларуская літаратура (літаратурнае чытанне)", "верш на памяць", lessonNumber = 5)), DiarySource.SCHOOLS_BY)
        val five = s.load().filter { it.lessonNumber == 5 }.map { it.text }.toSet()
        assertEquals(setOf("стар. 57, на памяць", "верш на памяць"), five)
    }

    @Test fun secondTaskForFilledLessonStandsNextToIt() = runBlocking {
        val d = "2026-11-12"
        val s = store()
        s.merge(listOf(DiaryDraft(d, Subject.RUSSIAN, "Русский язык", "упр. 1", lessonNumber = 2, startTime = "09:00")), DiarySource.SCHOOLS_BY)
        s.merge(listOf(DiaryDraft(d, Subject.RUSSIAN, "Русский язык", "выучить правило")), DiarySource.PHOTO)
        val added = s.load().single { it.text == "выучить правило" }
        assertEquals(2, added.lessonNumber); assertEquals("09:00", added.startTime)
    }
}
