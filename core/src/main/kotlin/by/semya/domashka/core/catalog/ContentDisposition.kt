package by.semya.domashka.core.catalog

import java.net.URLDecoder

/** Имя файла из заголовка Content-Disposition ответа скачивания (портал отдаёт `attachment; filename=имя.pdf`). */
object ContentDisposition {
    private val STAR = Regex("""filename\*\s*=\s*([\w-]+)'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
    private val PLAIN = Regex("""filename\s*=\s*("([^"]*)"|[^;]+)""", RegexOption.IGNORE_CASE)

    /** Только имя, без пути; null — в заголовке имени нет. */
    fun fileName(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val star = STAR.find(header)
        val raw = if (star != null) {
            try {
                URLDecoder.decode(star.groupValues[2].trim().replace("+", "%2B"), star.groupValues[1])
            } catch (e: Exception) {
                null
            }
        } else {
            null
        } ?: PLAIN.find(header)?.let { m -> m.groupValues[2].ifEmpty { m.groupValues[1] } }?.trim()
        return raw?.substringAfterLast('/')?.substringAfterLast('\\')?.trim()?.takeIf { it.isNotEmpty() }
    }
}
