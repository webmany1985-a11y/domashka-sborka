package by.semya.domashka.storage

import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalPolicy
import java.io.File
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class JournalStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var file: File
    private lateinit var exportDir: File
    private var now = 1_791_000_000_000L

    @Before fun setUp() {
        file = File(tmp.root, "files/journal.json")
        exportDir = File(tmp.root, "cache/zhurnal")
    }

    private fun store(secrets: List<String> = emptyList()) =
        JournalStore(file, exportDir, header = { "Домашка 1.7, Android 13" }, secrets = { secrets }, clock = { now })

    private fun e(n: Int, request: String = "запрос $n", response: String? = "ответ $n", error: String? = null,
                  kind: JournalKind = JournalKind.MODEL_REQUEST) =
        JournalEntry("id$n", now + n * 1000L, kind, "Беседа", "model-x", 1500, request, response, error, 11, 22)

    @Test
    fun recordedEntriesLoadNewestFirstAndSurviveRestart() = runBlocking {
        val s = store()
        (1..5).forEach { s.record(e(it)) }
        assertEquals(listOf("id5", "id4", "id3", "id2", "id1"), s.load().map { it.id })

        val afterRestart = store().load()
        assertEquals(listOf("id5", "id4", "id3", "id2", "id1"), afterRestart.map { it.id })
        assertEquals("запрос 3", afterRestart.first { it.id == "id3" }.request)
        assertEquals(11, afterRestart[0].inputTokens)
    }

    @Test
    fun recordNeverBlocksOrThrowsAndLosesNothingUnderConcurrency() = runBlocking {
        val s = store()
        val threads = (0 until 8).map { t -> thread { repeat(50) { i -> s.record(e(t * 100 + i)) } } }
        threads.forEach { it.join() }
        assertEquals(400, s.load().size)
        assertEquals(400, store().load().size)
    }

    @Test
    fun journalIsLimitedAndOldestAreDropped() = runBlocking {
        val s = store()
        (1..1100).forEach { s.record(e(it)) }
        val list = s.load()
        assertEquals(JournalPolicy.MAX_ENTRIES, list.size)
        assertEquals("id1100", list.first().id)
        assertEquals("id101", list.last().id)
        assertTrue("файл на диске в пределах ~2 МБ", file.length() < 2L * 1024 * 1024 + 200_000)
    }

    @Test
    fun secretsNeverReachTheFile() = runBlocking {
        val apiKey = "my-service-key-98765"
        val s = store(listOf(apiKey, "ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4"))
        s.record(e(1, request = "Authorization: Bearer $apiKey", response = "ключ sk-or-v1-" + "0123456789abcdef" + "0123456789abcdef",
            error = "HTTP 401 для ${apiKey} и github_" + "pat_" + "11ABCDEFG0abcdefghijkl_mnopqrstuvwxyz0123456789"))
        s.record(e(2, request = "Обычный вопрос про ёжика"))
        s.flush()
        val raw = file.readText()
        for (secret in listOf(apiKey, "sk-or-v1-0123", "ghp_A1b2", "github_pat_11ABC")) {
            assertFalse("в файле осталось «$secret»", raw.contains(secret))
        }
        assertTrue(raw.contains("Обычный вопрос про ёжика"))
        val exported = s.exportText()
        assertFalse(exported.contains(apiKey))
    }

    @Test
    fun clearEmptiesJournalAndFile() = runBlocking {
        val s = store()
        s.record(e(1))
        s.load()
        s.clear()
        assertEquals(emptyList<JournalEntry>(), s.load())
        assertEquals(emptyList<JournalEntry>(), store().load())
        s.record(e(2))
        assertEquals(listOf("id2"), s.load().map { it.id })
    }

    @Test
    fun exportFileIsReadableTextInShareDirectory() = runBlocking {
        val s = store()
        s.record(e(1, request = "Вопрос ребёнка", response = "Ответ помощника"))
        s.record(e(2, request = "Распознать страницу", response = null, error = "HTTP 429"))
        val out = s.exportFile()
        assertEquals(exportDir, out.parentFile)
        assertTrue(out.name.startsWith("domashka-zhurnal-2026-10-03_04-00-00") || out.name.startsWith("domashka-zhurnal-2026-10-0"))
        assertTrue(out.name.endsWith(".txt"))
        val text = out.readText()
        assertTrue(text.startsWith("Журнал «Домашки»: Домашка 1.7, Android 13"))
        assertTrue(text.contains("Вопрос ребёнка"))
        assertTrue(text.contains("HTTP 429"))
        assertTrue(text.indexOf("Вопрос ребёнка") < text.indexOf("HTTP 429"))
        // повторный экспорт не копит файлы
        now += 5000
        s.exportFile()
        assertEquals(1, exportDir.listFiles()!!.size)
    }

    @Test
    fun corruptFileIsKeptAsideAndJournalStartsOver() = runBlocking {
        file.parentFile!!.mkdirs()
        file.writeText("{это не журнал")
        val s = store()
        assertEquals(emptyList<JournalEntry>(), s.load())
        s.record(e(1))
        assertEquals(1, s.load().size)
        val aside = file.parentFile!!.listFiles()!!.filter { it.name.startsWith("journal.bad-") }
        assertEquals(1, aside.size)
        assertEquals("{это не журнал", aside[0].readText())
        assertFalse(file.parentFile!!.listFiles()!!.any { it.name.endsWith(".tmp") })
    }

    @Test
    fun fileFromNewerVersionWithExtraFieldsIsReadable() = runBlocking {
        file.parentFile!!.mkdirs()
        file.writeText("""{"version":9,"extra":1,"entries":[{"id":"z","at":5,"kind":"ERROR","operation":"Книга","error":"сбой","поле":1}]}""")
        val list = store().load()
        assertEquals("z", list.single().id)
        assertEquals("сбой", list.single().error)
    }
}
