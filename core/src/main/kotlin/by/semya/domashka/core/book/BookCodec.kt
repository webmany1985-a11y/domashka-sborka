package by.semya.domashka.core.book

import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Формат хранения разобранной книги в `files/books/<id>/`:
 * `info.json` — [BookInfo] (мелкий, читается для списка и пишется при каждой
 * смене места); `book.json` — главы и отрывки (читается при открытии).
 * Версия в корне, незнакомые поля пропускаются.
 */
@Serializable
data class BookInfoFile(val version: Int = BookCodec.VERSION, val info: BookInfo)

@Serializable
data class BookChaptersFile(val version: Int = BookCodec.VERSION, val chapters: List<BookChapter>)

object BookCodec {
    const val VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encodeInfo(info: BookInfo): String = json.encodeToString(BookInfoFile.serializer(), BookInfoFile(info = info))

    fun encodeChapters(chapters: List<BookChapter>): String =
        json.encodeToString(BookChaptersFile.serializer(), BookChaptersFile(chapters = chapters))

    /** @throws BookFormatException файл повреждён. */
    fun decodeInfo(text: String): BookInfo = try {
        json.decodeFromString(BookInfoFile.serializer(), text).info
    } catch (e: SerializationException) {
        throw BookFormatException("Описание книги повреждено", e)
    } catch (e: IllegalArgumentException) {
        throw BookFormatException("Описание книги повреждено", e)
    }

    /** @throws BookFormatException файл повреждён. */
    fun decodeChapters(text: String): List<BookChapter> = try {
        json.decodeFromString(BookChaptersFile.serializer(), text).chapters
    } catch (e: SerializationException) {
        throw BookFormatException("Текст книги повреждён", e)
    } catch (e: IllegalArgumentException) {
        throw BookFormatException("Текст книги повреждён", e)
    }
}
