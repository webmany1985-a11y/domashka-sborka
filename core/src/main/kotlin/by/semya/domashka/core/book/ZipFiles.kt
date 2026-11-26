package by.semya.domashka.core.book

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipInputStream

/** Чтение zip-контейнера (EPUB, DOCX, FB2.ZIP) в память с защитой от «бомб». */
internal object ZipFiles {
    /** Предел одного распакованного файла внутри архива. */
    const val MAX_ENTRY_BYTES = 40L * 1024 * 1024

    /** Предел суммы того, что оставлено в памяти. */
    const val MAX_TOTAL_BYTES = 40L * 1024 * 1024

    fun isZip(bytes: ByteArray): Boolean =
        bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            (bytes[2] == 3.toByte() || bytes[2] == 5.toByte() || bytes[2] == 7.toByte())

    /**
     * Файлы архива, для которых [keep] вернул true (по имени). Остальное
     * (картинки, шрифты) пропускается без распаковки в память.
     * @throws BookFormatException архив повреждён или слишком велик.
     */
    fun read(bytes: ByteArray, keep: (String) -> Boolean): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var total = 0L
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    val name = entry.name.replace('\\', '/')
                    if (!keep(name)) continue
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var size = 0L
                    while (true) {
                        val n = zip.read(buf)
                        if (n < 0) break
                        size += n
                        total += n
                        if (size > MAX_ENTRY_BYTES || total > MAX_TOTAL_BYTES) {
                            throw BookFormatException("Файл слишком велик после распаковки — книга не принята")
                        }
                        out.write(buf, 0, n)
                    }
                    result[name] = out.toByteArray()
                }
            }
        } catch (e: BookFormatException) {
            throw e
        } catch (e: IOException) {
            throw BookFormatException("Файл повреждён: архив не открывается", e)
        } catch (e: IllegalArgumentException) {
            throw BookFormatException("Файл повреждён: архив не открывается", e)
        }
        return result
    }

    /** Относительная ссылка [href] от файла [baseFile] → путь внутри архива (без «..», с декодированием %20). */
    fun resolve(baseFile: String, href: String): String {
        val clean = urlDecode(href.substringBefore('#').substringBefore('?'))
        val parts = ArrayList<String>()
        if (!clean.startsWith("/")) {
            baseFile.substringBeforeLast('/', "").split('/').filter { it.isNotEmpty() }.forEach(parts::add)
        }
        for (p in clean.split('/')) {
            when (p) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                else -> parts.add(p)
            }
        }
        return parts.joinToString("/")
    }

    private fun urlDecode(s: String): String {
        if (s.indexOf('%') < 0) return s
        return try {
            java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        } catch (e: IllegalArgumentException) {
            s
        }
    }
}
