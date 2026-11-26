package by.semya.domashka.core.journal

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Файл журнала `files/journal.json`: `{"version":1,"entries":[…]}`. Версия в
 * корне, незнакомые поля пропускаются (файл от новой сборки читается старой),
 * новые поля — только со значением по умолчанию. Константы JournalKind и
 * имена полей JournalEntry не переименовывать.
 */
@Serializable
data class JournalFile(
    val version: Int = CURRENT_VERSION,
    /** По порядку записи: старые первыми. */
    val entries: List<JournalEntry> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

class JournalFormatException(message: String, cause: Throwable? = null) : Exception(message, cause)

object JournalCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    fun encode(entries: List<JournalEntry>): String =
        json.encodeToString(JournalFile.serializer(), JournalFile(entries = entries))

    /** @throws JournalFormatException файл повреждён — хранилище откладывает его в сторону. */
    fun decode(text: String): List<JournalEntry> = try {
        json.decodeFromString(JournalFile.serializer(), text).entries
    } catch (e: SerializationException) {
        throw JournalFormatException("Файл журнала повреждён", e)
    } catch (e: IllegalArgumentException) {
        throw JournalFormatException("Файл журнала повреждён", e)
    }
}
