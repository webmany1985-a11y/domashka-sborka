package by.semya.domashka.core.book

/** Событие разбора разметки. Имена тегов — в нижнем регистре, с префиксом пространства имён («w:p»). */
sealed interface MarkupEvent {
    data class Start(val name: String, val attrs: Map<String, String>, val selfClosing: Boolean) : MarkupEvent
    data class End(val name: String) : MarkupEvent
    data class Text(val text: String) : MarkupEvent
}

/**
 * Лёгкий терпимый разбор XML/XHTML/HTML без javax.xml и без внешних
 * сущностей: одинаков на JVM и на Android, не открывает DTD (нет XXE) и не
 * падает на `&nbsp;` и незакрытых тегах, которые встречаются в книгах.
 * Комментарии, PI, DOCTYPE и CDATA-обёртка обрабатываются; `<script>` и
 * `<style>` отдаются как обычные теги, их текст пропускает потребитель.
 */
object MarkupTokenizer {

    fun tokenize(source: String): List<MarkupEvent> {
        val out = ArrayList<MarkupEvent>()
        var i = 0
        val n = source.length
        val text = StringBuilder()
        fun flushText() {
            if (text.isNotEmpty()) {
                out.add(MarkupEvent.Text(decodeEntities(text.toString())))
                text.setLength(0)
            }
        }
        while (i < n) {
            val c = source[i]
            if (c != '<') {
                text.append(c)
                i++
                continue
            }
            when {
                source.startsWith("<!--", i) -> {
                    val end = source.indexOf("-->", i + 4)
                    i = if (end < 0) n else end + 3
                }
                source.startsWith("<![CDATA[", i) -> {
                    val end = source.indexOf("]]>", i + 9)
                    val body = source.substring(i + 9, if (end < 0) n else end)
                    flushText()
                    if (body.isNotEmpty()) out.add(MarkupEvent.Text(body))
                    i = if (end < 0) n else end + 3
                }
                source.startsWith("<?", i) -> {
                    val end = source.indexOf("?>", i + 2)
                    i = if (end < 0) n else end + 2
                }
                source.startsWith("<!", i) -> {
                    // DOCTYPE (возможно, с внутренним подмножеством в [...]) — пропускаем целиком
                    var depth = 0
                    var j = i + 2
                    while (j < n) {
                        val ch = source[j]
                        if (ch == '[') depth++
                        else if (ch == ']') depth--
                        else if (ch == '>' && depth <= 0) break
                        j++
                    }
                    i = if (j >= n) n else j + 1
                }
                else -> {
                    val end = findTagEnd(source, i + 1)
                    if (end < 0) {
                        // «<» без закрытия — просто знак
                        text.append(c)
                        i++
                    } else {
                        val inner = source.substring(i + 1, end)
                        i = end + 1
                        val ev = parseTag(inner)
                        if (ev == null) {
                            text.append('<').append(inner).append('>')
                        } else {
                            flushText()
                            out.add(ev)
                        }
                    }
                }
            }
        }
        flushText()
        return out
    }

    /** Конец тега с учётом `>` внутри кавычек атрибутов. */
    private fun findTagEnd(s: String, from: Int): Int {
        var quote = 0.toChar()
        var j = from
        while (j < s.length) {
            val ch = s[j]
            if (quote != 0.toChar()) {
                if (ch == quote) quote = 0.toChar()
            } else if (ch == '"' || ch == '\'') {
                quote = ch
            } else if (ch == '>') {
                return j
            } else if (ch == '<') {
                return -1
            }
            j++
        }
        return -1
    }

    private fun parseTag(inner: String): MarkupEvent? {
        if (inner.isEmpty()) return null
        if (inner[0] == '/') {
            val name = inner.substring(1).trim().lowercase()
            return if (name.isEmpty() || !name[0].isLetter()) null else MarkupEvent.End(name)
        }
        if (!inner[0].isLetter()) return null
        var body = inner
        var selfClosing = false
        if (body.endsWith("/")) {
            selfClosing = true
            body = body.dropLast(1)
        }
        var i = 0
        while (i < body.length && !body[i].isWhitespace()) i++
        val name = body.substring(0, i).lowercase()
        val attrs = LinkedHashMap<String, String>()
        while (i < body.length) {
            while (i < body.length && body[i].isWhitespace()) i++
            if (i >= body.length) break
            val ks = i
            while (i < body.length && !body[i].isWhitespace() && body[i] != '=') i++
            val key = body.substring(ks, i).lowercase()
            while (i < body.length && body[i].isWhitespace()) i++
            var value = ""
            if (i < body.length && body[i] == '=') {
                i++
                while (i < body.length && body[i].isWhitespace()) i++
                if (i < body.length && (body[i] == '"' || body[i] == '\'')) {
                    val q = body[i]
                    val ve = body.indexOf(q, i + 1).let { if (it < 0) body.length else it }
                    value = body.substring(i + 1, ve)
                    i = minOf(ve + 1, body.length)
                } else {
                    val vs = i
                    while (i < body.length && !body[i].isWhitespace()) i++
                    value = body.substring(vs, i)
                }
            }
            if (key.isNotEmpty()) attrs[key] = decodeEntities(value)
        }
        return MarkupEvent.Start(name, attrs, selfClosing)
    }

    private val NAMED = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
        "nbsp" to " ", "laquo" to "«", "raquo" to "»", "mdash" to "—", "ndash" to "–",
        "hellip" to "…", "ldquo" to "“", "rdquo" to "”", "lsquo" to "‘", "rsquo" to "’",
        "bdquo" to "„", "shy" to "­", "copy" to "©", "middot" to "·", "bull" to "•",
        "deg" to "°", "euro" to "€", "sect" to "§", "para" to "¶", "thinsp" to " ",
        "ensp" to " ", "emsp" to " ", "times" to "×",
    )

    fun decodeEntities(s: String): String {
        if (s.indexOf('&') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '&') {
                val semi = s.indexOf(';', i + 1)
                if (semi in (i + 2)..(i + 10)) {
                    val ref = s.substring(i + 1, semi)
                    val decoded: String? = when {
                        ref.startsWith("#x") || ref.startsWith("#X") ->
                            ref.substring(2).toIntOrNull(16)?.let(::codePoint)
                        ref.startsWith("#") -> ref.substring(1).toIntOrNull()?.let(::codePoint)
                        else -> NAMED[ref]
                    }
                    if (decoded != null) {
                        sb.append(decoded)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(c)
            i++
        }
        return sb.toString()
    }

    private fun codePoint(cp: Int): String? =
        if (cp in 1..0x10FFFF && cp !in 0xD800..0xDFFF) String(Character.toChars(cp)) else null
}

/** Имя без префикса пространства имён: «w:p» → «p». */
internal fun String.localName(): String = substringAfterLast(':')

internal fun Map<String, String>.attrLocal(local: String): String? =
    entries.firstOrNull { it.key.localName() == local }?.value
