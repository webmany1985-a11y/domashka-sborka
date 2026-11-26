package by.semya.domashka.core.pupil

import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.lesson.LessonRecord
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Критерий 4: прежние записи после обновления принадлежат первому ученику и не теряются; у второго — свои. */
class PupilDataMigrationTest {
    private lateinit var dir: File

    @Before fun setUp() { dir = Files.createTempDirectory("domashka-migr").toFile() }

    @After fun tearDown() { dir.deleteRecursively() }

    /** diary.json прежней сборки: версия 1, без новых полей (№ урока, время, отметка). */
    private val oldDiary = """{"version":1,"entries":[{"id":"old1","date":"2026-10-13","subject":"MATH",""" +
        """"subjectName":"Математика","text":"с. 34, № 5","page":"34","number":"5","source":"MANUAL",""" +
        """"createdAt":100,"checked":true,"checkedAt":200,"outcome":"DONE"}]}"""

    private val oldHistory = """{"version":2,"lessons":[{"id":"l1","startedAt":50,"text":"Мама мыла раму"}],"tasks":[]}"""

    @Test fun oldFilesBelongToFirstPupilAndSecondPupilIsSeparate() = runBlocking {
        File(dir, "diary.json").writeText(oldDiary)
        File(dir, "history.json").writeText(oldHistory)
        val pupils = FilePupilStore(File(dir, "pupils.json"), { "Иван" }, newId = { "anna-1" })
        val data = PupilDataStores(dir)
        val diary = SelectedPupilDiaryStore({ pupils.selected.value.id }, data)
        val history = SelectedPupilHistoryStore({ pupils.selected.value.id }, data)

        // Иван: всё прежнее на месте, новые поля — по умолчанию
        val e = diary.load().single()
        assertEquals("old1", e.id); assertTrue(e.checked); assertEquals("с. 34, № 5", e.text)
        assertNull(e.lessonNumber); assertNull(e.startTime); assertNull(e.mark)
        assertEquals("l1", history.load().single().id)

        // Анна: пусто; её записи — в своих файлах и к Ивану не попадают
        val anna = pupils.add("Анна", "1 «А»")
        pupils.select(anna.id)
        assertTrue(diary.load().isEmpty())
        assertTrue(history.load().isEmpty())
        diary.merge(listOf(DiaryDraft("2026-10-14", Subject.RUSSIAN, "Русский язык", "упр. 3", lessonNumber = 2, startTime = "09:25", mark = "9")), DiarySource.SCHOOLS_BY)
        history.add(LessonRecord("l2", 60, "Текст Анны"))
        assertTrue(File(dir, "diary-anna-1.json").exists())
        assertTrue(File(dir, "history-anna-1.json").exists())
        val s = diary.load().single()
        assertEquals(2, s.lessonNumber); assertEquals("09:25", s.startTime); assertEquals("9", s.mark)

        pupils.select(Pupil.FIRST_ID)
        assertEquals(listOf("old1"), diary.load().map { it.id })
        assertEquals(listOf("l1"), history.load().map { it.id })
        // прежний файл Ивана не переписывался
        assertEquals(oldDiary, File(dir, "diary.json").readText())
    }

    @Test fun oneStorePerFile() {
        val data = PupilDataStores(dir)
        assertSame(data.diary("1"), data.diary("1"))
        assertSame(data.history("x-2"), data.history("x-2"))
        assertEquals(File(dir, "diary.json"), PupilDataStores.diaryFile(dir, Pupil.FIRST_ID))
        assertEquals(File(dir, "history-x-2.json"), PupilDataStores.historyFile(dir, "x-2"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun pathLikeIdRejected() { PupilDataStores(dir).diary("../evil") }
}
