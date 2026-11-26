package by.semya.domashka.core.catalog

import java.io.IOException
import java.net.URI

/** Портал не вернул пригодную прямую ссылку на файл (нет ссылки, не https, чужой хост). */
class NoDirectLinkException(message: String, val foreignHost: Boolean = false) : IOException(message)

/**
 * Ответ `POST getbookurl.php` → прямая ссылка на PDF для системного загрузчика.
 *
 * Ответ — строка вида `book-viewer\web\viewer.html?file=https://e-padruchnik.adu.by/books/<раздел>/<имя>.pdf`
 * (образец: core/src/test/resources/portal/getbookurl-970.txt). Принимается только https и только
 * хост портала: ссылку из ответа сервера нельзя считать доверенной.
 */
object DirectLink {
    const val HOST = "e-padruchnik.adu.by"

    /** @throws NoDirectLinkException ссылки нет или она не на портал по https. */
    fun parse(response: String): String {
        val text = response.trim().removePrefix("﻿")
        val at = text.indexOf("file=")
        if (at < 0) throw NoDirectLinkException("Портал не дал ссылку на файл учебника")
        val raw = text.substring(at + "file=".length).lineSequence().first().trim()
        if (raw.isEmpty()) throw NoDirectLinkException("Портал не дал ссылку на файл учебника")
        val uri = try {
            URI(raw.replace(" ", "%20"))
        } catch (e: java.net.URISyntaxException) {
            throw NoDirectLinkException("Портал дал неразборчивую ссылку на файл учебника")
        }
        if (!"https".equals(uri.scheme, ignoreCase = true) || !HOST.equals(uri.host, ignoreCase = true) || uri.userInfo != null || (uri.port != -1 && uri.port != 443)) {
            throw NoDirectLinkException("Ссылка на файл ведёт не на портал учебников — скачивание отменено", foreignHost = true)
        }
        return uri.toASCIIString()
    }
}
