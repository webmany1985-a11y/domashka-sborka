package by.semya.domashka.core.eschools

/**
 * Минимальный разбор HTML без библиотеки: значения `<input name=… value=…>` и текст элементов по классу.
 * Заменяет cheerio из client.ts (`$('input[name="…"]').val()`, `.text()`). Для страниц входа РИОС и
 * schools.by этого хватает: форма — плоские теги input; если разметка станет другой, вход упадёт
 * с PARSE и телом страницы в журнале.
 */
internal object EschoolsHtml {
    private val INPUT = Regex("""<input\b(?:[^>"']|"[^"]*"|'[^']*')*>""", RegexOption.IGNORE_CASE)
    private val ATTR = Regex("""([^\s=/"'<>]+)(?:\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?""")
    private val OPEN_TAG = Regex("""<([A-Za-z][A-Za-z0-9]*)\b((?:[^>"']|"[^"]*"|'[^']*')*)>""")
    private val TAGS = Regex("<[^>]*>")

    /** Значение первого input с этим name (как cheerio `.val()`); null — такого input нет или value не задан. */
    fun inputValue(html: String, name: String): String? {
        for (m in INPUT.findAll(html)) {
            val attrs = attributes(m.value.removePrefix("<input").removePrefix("<INPUT").removeSuffix(">"))
            if (attrs["name"] == name) return attrs["value"]
        }
        return null
    }

    /** Теги input: все атрибуты (имена в нижнем регистре, значения с разобранными сущностями). */
    private fun attributes(inner: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in ATTR.findAll(inner)) {
            val key = m.groupValues[1].lowercase()
            val raw = m.groups[2]?.value ?: m.groups[3]?.value ?: m.groups[4]?.value ?: ""
            if (key !in out) out[key] = decode(raw)
        }
        return out
    }

    /** Элементы, у которых в class есть одно из [classes]: позиция начала и текст без тегов. Вложенные в найденный пропускаются. */
    fun elementsByClass(html: String, classes: Set<String>): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        var lastEnd = -1
        for (m in OPEN_TAG.findAll(html)) {
            if (m.range.first < lastEnd) continue
            val cls = attributes(m.groupValues[2])["class"] ?: continue
            if (cls.split(Regex("\\s+")).none { it in classes }) continue
            val tag = m.groupValues[1]
            val close = html.indexOf("</$tag>", m.range.last + 1, ignoreCase = true)
            val end = if (close < 0) html.length else close
            out += m.range.first to text(html.substring(m.range.last + 1, end))
            lastEnd = end
        }
        return out
    }

    /** Текст без тегов, сущности разобраны, пробелы схлопнуты. */
    fun text(fragment: String): String =
        decode(TAGS.replace(fragment, " ")).replace(Regex("\\s+"), " ").trim()

    fun decode(s: String): String {
        if ('&' !in s) return s
        return Regex("&(#x[0-9A-Fa-f]+|#[0-9]+|[A-Za-z]+);").replace(s) { m ->
            val e = m.groupValues[1]
            when {
                e.startsWith("#x") || e.startsWith("#X") -> e.substring(2).toIntOrNull(16)?.let(::chr)
                e.startsWith("#") -> e.substring(1).toIntOrNull()?.let(::chr)
                else -> when (e) {
                    "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
                    else -> null
                }
            } ?: m.value
        }
    }

    private fun chr(cp: Int): String? = if (Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else null
}
