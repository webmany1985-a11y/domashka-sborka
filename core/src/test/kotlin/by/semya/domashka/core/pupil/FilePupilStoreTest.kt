package by.semya.domashka.core.pupil

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class FilePupilStoreTest {
    private lateinit var dir: File
    private lateinit var file: File
    private var seq = 0

    @Before fun setUp() {
        dir = Files.createTempDirectory("domashka-pupils").toFile()
        file = File(dir, "pupils.json")
    }

    @After fun tearDown() { dir.deleteRecursively() }

    private fun store(legacy: String = "Иван") = FilePupilStore(file, { legacy }, clock = { 5L }, newId = { "p${++seq}" })

    @Test fun firstLaunchCreatesPupilFromLegacyChildName() {
        val s = store("Миша")
        val only = s.pupils.value.single()
        assertEquals(Pupil.FIRST_ID, only.id)
        assertEquals("Миша", only.name)
        assertEquals(only, s.selected.value)
        assertTrue(file.exists())
        // второй запуск — тот же ученик, прежнее имя больше не читается
        assertEquals(listOf(only), store("Другое").pupils.value)
    }

    @Test fun blankLegacyNameGivesDefaultMark() {
        assertEquals("Иван", store("  ").selected.value.name)
    }

    @Test fun addSelectUpdateSurviveRestart() = runBlocking {
        val s = store()
        val anna = s.add(" Анна ", "1 «А»", "anna01")
        assertEquals(Pupil("p1", "Анна", "1 «А»", "anna01", 5L), anna)
        s.select(anna.id)
        assertEquals("Анна", s.selected.value.name)
        s.update(anna.copy(className = "2 «А»", name = " "))
        val again = store()
        assertEquals(listOf("Иван", "Анна"), again.pupils.value.map { it.name })
        assertEquals("2 «А»", again.selected.value.className)
    }

    @Test fun emptyNameRejected() = runBlocking {
        try { store().add("  "); fail() } catch (e: PupilStoreException) { assertEquals("Впишите имя ученика", e.message) }
    }

    @Test fun removeSelectedFallsBackAndLastCannotBeRemoved() = runBlocking {
        val s = store()
        val anna = s.add("Анна")
        s.select(anna.id)
        s.remove(anna.id)
        assertEquals(Pupil.FIRST_ID, s.selected.value.id)
        try { s.remove(Pupil.FIRST_ID); fail() } catch (_: PupilStoreException) {}
        assertEquals(1, store().pupils.value.size)
    }

    @Test fun corruptFileQuarantinedAndFirstPupilRecreated() {
        file.writeText("{не json")
        val s = store("Иван")
        assertNotNull(s.quarantinedTo)
        assertTrue(s.quarantinedTo!!.exists())
        assertEquals(Pupil.FIRST_ID, s.selected.value.id)
    }

    @Test fun corruptFileRestoresSecondPupilFromHisDiaryFiles() {
        File(dir, "diary.json").writeText("[]")
        File(dir, "diary-anna-2.json").writeText("[]").also { File(dir, "diary-anna-2.json").setLastModified(1000) }
        File(dir, "history-anna-2.json").writeText("[]")
        File(dir, "history-third.json").writeText("[]").also { File(dir, "history-third.json").setLastModified(2000) }
        File(dir, "diary-anna-2.bad-5.json").writeText("мусор")
        File(dir, "diary-1.json").writeText("[]") // id первого не дублируется
        file.writeText("{не json")
        val s = store("Иван")
        assertEquals(listOf("1", "anna-2", "third"), s.pupils.value.map { it.id })
        assertEquals(listOf("Иван", "Ученик 2", "Ученик 3"), s.pupils.value.map { it.name })
        assertEquals(Pupil.FIRST_ID, s.selected.value.id)
        // восстановленное записано: следующий запуск читает файл, а не сканирует каталог
        assertEquals(s.pupils.value, store("Другое").pupils.value)
        // исправный файл каталог не сканирует: лишние diary-* ученика не создают
        File(dir, "diary-stray.json").writeText("[]")
        assertEquals(3, store().pupils.value.size)
    }

    @Test fun newerVersionReadButNotOverwritten() = runBlocking {
        val text = """{"version":9,"selectedId":"1","pupils":[{"id":"1","name":"Иван","future":true}]}"""
        file.writeText(text)
        val s = store()
        assertEquals("Иван", s.selected.value.name)
        try { s.add("Анна"); fail() } catch (_: PupilStoreException) {}
        assertEquals(text, file.readText())
    }
}
