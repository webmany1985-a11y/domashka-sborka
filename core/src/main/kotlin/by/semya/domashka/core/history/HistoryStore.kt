package by.semya.domashka.core.history

import by.semya.domashka.core.homework.TaskRecord
import by.semya.domashka.core.lesson.LessonRecord
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** История занятий. Экраны знают только этот интерфейс. */
interface HistoryStore {
    /** Все занятия, новые первыми. Пустой список, если файла ещё нет. */
    suspend fun load(): List<LessonRecord>

    /**
     * Добавить занятие; запись атомарная (временный файл + переименование).
     * Занятие с тем же id заменяет прежнее.
     * @throws HistoryStoreException не удалось записать (нет места и т. п.) —
     *   сообщение можно показывать как есть.
     */
    suspend fun add(record: LessonRecord)

    /** Все выполненные задания, новые первыми. Пусто, если их ещё нет (в том числе в старом файле). */
    suspend fun loadTasks(): List<TaskRecord>

    /**
     * Добавить задание (запись атомарная, как в [add]; занятия не затрагиваются).
     * Задание с тем же id заменяет прежнее.
     * @throws HistoryStoreException не удалось записать.
     */
    suspend fun addTask(record: TaskRecord)
}

/** Запись истории не удалась; [message] — понятный текст по-русски. */
class HistoryStoreException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Хранилище в одном JSON-файле. java.io.File, без Android — тестируется на
 * JVM во временном каталоге. :app передаёт `File(context.filesDir, "history.json")`.
 *
 * Данные не теряются:
 * - запись — во временный файл рядом, сброс на диск, затем переименование
 *   поверх старого: обрыв посередине оставляет прежний файл целым;
 * - повреждённый файл не затирается и не удаляется, а переименовывается в
 *   `history.bad-<время>.json` (родитель может достать его), история
 *   начинается заново; об этом говорит [quarantinedTo];
 * - все операции — под одним Mutex, два сохранения подряд не затрут друг друга.
 */
class FileHistoryStore(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
) : HistoryStore {
    private val mutex = Mutex()

    /** Куда убран повреждённый файл при последнем чтении; null — всё было в порядке. */
    @Volatile
    var quarantinedTo: File? = null
        private set

    override suspend fun load(): List<LessonRecord> = mutex.withLock {
        withContext(Dispatchers.IO) { readAll().lessons.sortedByDescending { it.startedAt } }
    }

    override suspend fun add(record: LessonRecord) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = readAll()
            write(HistoryCodec.encodeFile(current.copy(lessons = current.lessons.filterNot { it.id == record.id } + record)))
        }
    }

    override suspend fun loadTasks(): List<TaskRecord> = mutex.withLock {
        withContext(Dispatchers.IO) { readAll().tasks.sortedByDescending { it.at } }
    }

    override suspend fun addTask(record: TaskRecord) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val current = readAll()
            write(HistoryCodec.encodeFile(current.copy(tasks = current.tasks.filterNot { it.id == record.id } + record)))
        }
    }

    /** Читает файл; повреждённый убирает в сторону и возвращает пустой файл. */
    private fun readAll(): HistoryFile {
        if (!file.exists()) return HistoryFile()
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (e: IOException) {
            throw HistoryStoreException("Не удалось прочитать историю занятий", e)
        }
        if (text.isBlank()) return HistoryFile()
        return try {
            HistoryCodec.decodeFile(text)
        } catch (e: HistoryFormatException) {
            quarantine()
            HistoryFile()
        }
    }

    private fun quarantine() {
        val bad = File(file.parentFile, "${file.nameWithoutExtension}.bad-${clock()}.json")
        val moved = runCatching { file.renameTo(bad) }.getOrDefault(false)
        if (moved) {
            quarantinedTo = bad
        } else {
            // Не вышло убрать — не затираем: пусть запись остановится с ошибкой
            throw HistoryStoreException("История занятий повреждена, и убрать файл не удалось")
        }
    }

    private fun write(content: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        try {
            file.parentFile?.mkdirs()
            FileOutputStream(tmp).use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: IOException) {
            runCatching { tmp.delete() }
            throw HistoryStoreException("Не удалось сохранить занятие в историю (возможно, нет места)", e)
        }
    }
}
