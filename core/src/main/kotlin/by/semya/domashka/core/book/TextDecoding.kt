package by.semya.domashka.core.book

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Перевод байтов файла в текст: BOM, UTF-8, иначе windows-1251. */
object TextDecoding {
    private val WIN1251: Charset = Charset.forName("windows-1251")

    /**
     * UTF-8 (в том числе с BOM) или UTF-16 с BOM; если байты не складываются
     * в UTF-8 — windows-1251 (старые русские тексты).
     */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        return strictUtf8(bytes) ?: String(bytes, WIN1251)
    }

    /** Для XML: кодировка из `<?xml … encoding="…"?>`, иначе как у [decode]. */
    fun decodeXml(bytes: ByteArray): String {
        val hasBom = bytes.size >= 2 &&
            ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))
        if (!hasBom) {
            val head = String(bytes, 0, minOf(bytes.size, 200), Charsets.ISO_8859_1)
            val name = Regex("""encoding\s*=\s*["']([A-Za-z0-9_\-.:]+)["']""").find(head)?.groupValues?.get(1)
            val charset = name?.let { runCatching { Charset.forName(it) }.getOrNull() }
            if (charset != null && charset != Charsets.UTF_8) {
                val skip = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
                return String(bytes, skip, bytes.size - skip, charset)
            }
        }
        return decode(bytes)
    }

    private fun strictUtf8(bytes: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }
}

/** Пробелы подряд → один; перевод строки внутри абзаца (из `<br>`) сохраняется как '\n'. */
internal fun normalizeSpace(raw: String): String {
    val sb = StringBuilder(raw.length)
    var pendingSpace = false
    var pendingNewline = false
    for (ch in raw) {
        when {
            ch == NEWLINE_MARK -> pendingNewline = true
            ch == '­' -> Unit // мягкий перенос
            ch.isWhitespace() || ch == ' ' -> pendingSpace = true
            else -> {
                if (sb.isNotEmpty()) {
                    if (pendingNewline) sb.append('\n') else if (pendingSpace) sb.append(' ')
                }
                pendingSpace = false
                pendingNewline = false
                sb.append(ch)
            }
        }
    }
    return sb.toString()
}

/** Метка переноса строки внутри абзаца (стих): превращается в '\n' при нормализации. */
internal const val NEWLINE_MARK = ' '
