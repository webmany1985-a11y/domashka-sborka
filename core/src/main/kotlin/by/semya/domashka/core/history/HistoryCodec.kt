package by.semya.domashka.core.history

import by.semya.domashka.core.homework.TaskRecord
import by.semya.domashka.core.lesson.LessonRecord
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Файл истории занятий: `files/history.json`, корень — объект с версией.
 * Формат решён архитектором сразу, потому что потом — только переносы:
 * версия в корне, незнакомые поля пропускаются (файл от новой сборки
 * читается старой), отсутствующие берут значения по умолчанию.
 */
@Serializable
data class HistoryFile(
    val version: Int = CURRENT_VERSION,
    val lessons: List<LessonRecord> = emptyList(),
    /** Выполненные домашние задания (с версии 2); в файле версии 1 поля нет — пусто. */
    val tasks: List<TaskRecord> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 2
    }
}

object HistoryCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun encode(lessons: List<LessonRecord>): String = encodeFile(HistoryFile(lessons = lessons))

    fun encodeFile(file: HistoryFile): String =
        json.encodeToString(HistoryFile.serializer(), file.copy(version = HistoryFile.CURRENT_VERSION))

    /** @throws HistoryFormatException файл повреждён — хранилище решает, что делать. */
    fun decode(text: String): List<LessonRecord> = decodeFile(text).lessons

    /** Файл целиком: занятия и задания. @throws HistoryFormatException файл повреждён. */
    fun decodeFile(text: String): HistoryFile = try {
        json.decodeFromString(HistoryFile.serializer(), text)
    } catch (e: SerializationException) {
        throw HistoryFormatException("Файл истории повреждён", e)
    } catch (e: IllegalArgumentException) {
        throw HistoryFormatException("Файл истории повреждён", e)
    }
}

class HistoryFormatException(message: String, cause: Throwable) : Exception(message, cause)
