package by.semya.domashka.core.ai

import by.semya.domashka.core.io.AtomicFiles
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Сохранённые «Ответы» для родителя (сборка 66, задача 2026-11-13-domashka-bagi-i-proverka-dz, пункт 3: «если случайно
 * выйти — ответ сбрасывается, нужно ждать заново, да и решение может отличаться»). Ответ хранится по заданию:
 * учебник + страница + текст задания. Изменился текст задания — ключ другой, ответ ищется заново. Хранится
 * [TTL_MS] (14 дней — не меньше 7 по критерию), не больше [MAX_ENTRIES] ответов; старые вычищаются при записи.
 * Только на этом телефоне: файл в каталоге приложения.
 */
interface AnswerCache {
    suspend fun get(bookId: String, page: Int, task: String): SavedAnswer?
    suspend fun put(bookId: String, page: Int, task: String, answer: String)

    companion object {
        const val TTL_MS = 14L * 24 * 60 * 60 * 1000
        const val MAX_ENTRIES = 300

        /** Ключ задания: пробелы и регистр не различаются («§12, с. 55» и «§12,  с. 55 » — одно задание). */
        fun key(bookId: String, page: Int, task: String): String {
            val norm = task.trim().lowercase().replace(Regex("\\s+"), " ")
            val bytes = MessageDigest.getInstance("SHA-256").digest("$bookId|$page|$norm".toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

@Serializable
data class SavedAnswer(val key: String, val answer: String, val savedAt: Long)

/** Хранилище в одном JSON-файле; повреждённый файл — как пустой (ответ просто запросится заново). */
class FileAnswerCache(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
) : AnswerCache {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Stored(val version: Int = 1, val answers: List<SavedAnswer> = emptyList())

    override suspend fun get(bookId: String, page: Int, task: String): SavedAnswer? = withContext(Dispatchers.IO) {
        val key = AnswerCache.key(bookId, page, task)
        val now = clock()
        mutex.withLock { read() }.firstOrNull { it.key == key && fresh(it, now) }
    }

    override suspend fun put(bookId: String, page: Int, task: String, answer: String) = withContext(Dispatchers.IO) {
        if (answer.isBlank()) return@withContext
        val key = AnswerCache.key(bookId, page, task)
        val now = clock()
        mutex.withLock {
            val kept = read().filter { it.key != key && fresh(it, now) }
                .sortedByDescending { it.savedAt }.take(AnswerCache.MAX_ENTRIES - 1)
            AtomicFiles.writeText(file, json.encodeToString(Stored.serializer(), Stored(answers = listOf(SavedAnswer(key, answer, now)) + kept)))
        }
    }

    private fun fresh(a: SavedAnswer, now: Long) = now - a.savedAt in 0..AnswerCache.TTL_MS

    private fun read(): List<SavedAnswer> =
        if (!file.isFile) emptyList()
        else runCatching { json.decodeFromString(Stored.serializer(), file.readText(Charsets.UTF_8)).answers }.getOrDefault(emptyList())
}
