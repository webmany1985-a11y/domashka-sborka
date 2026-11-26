package by.semya.domashka.core.history

import by.semya.domashka.core.Language
import by.semya.domashka.core.lesson.LessonRecord
import by.semya.domashka.core.lesson.QuestionOutcome
import by.semya.domashka.core.lesson.QuestionResult
import by.semya.domashka.core.reading.ReadingAligner
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FileHistoryStoreTest {
    private lateinit var dir: File
    private lateinit var file: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("domashka-history").toFile()
        file = File(dir, "history.json")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun record(id: String, at: Long) = LessonRecord(
        id = id,
        startedAt = at,
        text = "Мама мыла раму",
        language = Language.BE,
        reading = ReadingAligner.align("Мама мыла раму", listOf("мама раму"), 6_000),
        feedback = "Молодец!",
        questions = listOf(QuestionOutcome("Кто мыл?", listOf("Мама"), 0, QuestionResult.CORRECT)),
    )

    @Test
    fun emptyWhenNoFile() = runBlocking {
        assertTrue(FileHistoryStore(file).load().isEmpty())
    }

    @Test
    fun addThenNewInstanceSeesIt() = runBlocking {
        FileHistoryStore(file).add(record("a", 1_000))
        val loaded = FileHistoryStore(file).load()
        assertEquals(1, loaded.size)
        assertEquals(record("a", 1_000), loaded.single())
        // подробности по существу: пропуск и недочитанное сохранились
        val reading = loaded.single().reading!!
        assertEquals(1, reading.skippedCount)
        assertEquals(0, reading.notReachedCount)
        assertEquals(Language.BE, loaded.single().language)
        assertTrue(File(dir, "history.json.tmp").exists().not())
    }

    @Test
    fun newestFirstAndSameIdReplaces() = runBlocking {
        val store = FileHistoryStore(file)
        store.add(record("old", 1_000))
        store.add(record("new", 5_000))
        store.add(record("old", 1_000).copy(feedback = "Исправлено"))
        val loaded = store.load()
        assertEquals(listOf("new", "old"), loaded.map { it.id })
        assertEquals("Исправлено", loaded[1].feedback)
    }

    @Test
    fun parallelAddsDoNotLoseRecords() = runBlocking {
        val store = FileHistoryStore(file)
        (1..30).map { async(kotlinx.coroutines.Dispatchers.Default) { store.add(record("r$it", it.toLong())) } }.awaitAll()
        assertEquals(30, FileHistoryStore(file).load().size)
    }

    @Test
    fun corruptFileIsKeptNotLost() = runBlocking {
        file.writeText("{ это не json")
        val store = FileHistoryStore(file) { 123L }
        assertTrue(store.load().isEmpty())
        val bad = store.quarantinedTo
        assertNotNull(bad)
        assertEquals("history.bad-123.json", bad!!.name)
        assertEquals("{ это не json", bad.readText())
        assertTrue(!file.exists())

        // и новая запись работает поверх чистого листа
        store.add(record("a", 1))
        assertEquals(1, FileHistoryStore(file).load().size)
        assertEquals("{ это не json", bad.readText())
    }

    @Test
    fun addOverCorruptFileQuarantinesFirst() = runBlocking {
        file.writeText("[]")
        val store = FileHistoryStore(file) { 7L }
        store.add(record("a", 1))
        assertEquals(listOf("a"), store.load().map { it.id })
        assertEquals("[]", File(dir, "history.bad-7.json").readText())
    }

    @Test
    fun healthyFileIsNotQuarantined() = runBlocking {
        val store = FileHistoryStore(file)
        store.add(record("a", 1))
        store.load()
        assertNull(store.quarantinedTo)
        assertEquals(listOf("history.json"), dir.list()!!.toList())
    }

    @Test
    fun readsFileWrittenByCodecWithUnknownFields() = runBlocking {
        file.writeText(
            """{"version":1,"future":true,"lessons":[{"id":"x","startedAt":5,"text":"т","extra":1}]}""",
        )
        val loaded = FileHistoryStore(file).load()
        assertEquals("x", loaded.single().id)
    }
}

class FileHistoryStoreTasksTest {
    private lateinit var dir: File
    private lateinit var file: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("domashka-history-tasks").toFile()
        file = File(dir, "history.json")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun task(id: String, at: Long, outcome: by.semya.domashka.core.homework.TaskOutcome =
        by.semya.domashka.core.homework.TaskOutcome.DONE) = by.semya.domashka.core.homework.TaskRecord(
        id = id, at = at,
        subject = by.semya.domashka.core.homework.Subject.MATH,
        language = Language.RU,
        bookTitle = "Математика", pageLabel = "с. 7",
        task = by.semya.domashka.core.homework.IdentifiedTask(
            "3", "Реши примеры", "2+3", by.semya.domashka.core.homework.AnswerMode.ORAL_THEN_WRITE, true, "Верно",
        ),
        oralAnswers = listOf("4", "5"), hints = listOf("Посчитай ещё раз"),
        notebookResults = listOf("Всё верно"), outcome = outcome,
    )

    private fun lesson(id: String, at: Long) = LessonRecord(id = id, startedAt = at, text = "т")

    @Test
    fun oldVersionOneFileReadsWithNoTasks() = runBlocking {
        file.writeText("""{"version":1,"lessons":[{"id":"x","startedAt":5,"text":"т"}]}""")
        val store = FileHistoryStore(file)
        assertTrue(store.loadTasks().isEmpty())
        assertEquals("x", store.load().single().id)
        assertNull(store.quarantinedTo)
    }

    @Test
    fun addingTaskToOldFileKeepsLessons() = runBlocking {
        file.writeText("""{"version":1,"lessons":[{"id":"x","startedAt":5,"text":"т"}]}""")
        FileHistoryStore(file).addTask(task("t1", 10))
        val fresh = FileHistoryStore(file)
        assertEquals(listOf("x"), fresh.load().map { it.id })
        assertEquals(listOf("t1"), fresh.loadTasks().map { it.id })
        assertTrue(file.readText().startsWith("{\"version\":2"))
    }

    @Test
    fun taskRoundTripAcrossRestart() = runBlocking {
        FileHistoryStore(file).addTask(task("t1", 10))
        assertEquals(task("t1", 10), FileHistoryStore(file).loadTasks().single())
        assertTrue(!File(dir, "history.json.tmp").exists())
    }

    @Test
    fun newestFirstAndSameIdReplaces() = runBlocking {
        val store = FileHistoryStore(file)
        store.addTask(task("old", 1_000))
        store.addTask(task("new", 5_000))
        store.addTask(task("old", 1_000, by.semya.domashka.core.homework.TaskOutcome.POSTPONED))
        val loaded = store.loadTasks()
        assertEquals(listOf("new", "old"), loaded.map { it.id })
        assertEquals(by.semya.domashka.core.homework.TaskOutcome.POSTPONED, loaded[1].outcome)
    }

    @Test
    fun addingLessonKeepsTasksAndViceVersa() = runBlocking {
        val store = FileHistoryStore(file)
        store.addTask(task("t1", 10))
        store.add(lesson("l1", 20))
        store.addTask(task("t2", 30))
        val fresh = FileHistoryStore(file)
        assertEquals(listOf("l1"), fresh.load().map { it.id })
        assertEquals(listOf("t2", "t1"), fresh.loadTasks().map { it.id })
    }

    @Test
    fun parallelTaskAddsDoNotLoseRecords() = runBlocking {
        val store = FileHistoryStore(file)
        (1..30).map { async(kotlinx.coroutines.Dispatchers.Default) { store.addTask(task("r$it", it.toLong())) } }.awaitAll()
        assertEquals(30, FileHistoryStore(file).loadTasks().size)
    }

    @Test
    fun fileWithTasksIsReadByOldLogicIgnoringTasks() {
        // прежняя сборка читает через ignoreUnknownKeys: поле tasks ей незнакомо
        val text = HistoryCodec.encodeFile(HistoryFile(lessons = listOf(lesson("l", 1)), tasks = listOf(task("t", 2))))
        val oldReader = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        @kotlinx.serialization.Serializable
        data class OldFile(val version: Int = 1, val lessons: List<LessonRecord> = emptyList())
        val old = oldReader.decodeFromString(OldFile.serializer(), text)
        assertEquals(listOf("l"), old.lessons.map { it.id })
    }

    @Test
    fun corruptFileIsKeptOnTaskAdd() = runBlocking {
        file.writeText("{ мусор")
        val store = FileHistoryStore(file) { 9L }
        store.addTask(task("t", 1))
        assertEquals("{ мусор", File(dir, "history.bad-9.json").readText())
        assertEquals(listOf("t"), store.loadTasks().map { it.id })
    }
}
