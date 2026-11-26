package by.semya.domashka.core.journal

/**
 * Защитная очистка секретов перед записью журнала. Приложение ключ и токен
 * в журнал не кладёт; это страховка на случай, если они окажутся в тексте
 * чужой ошибки или ответа службы. Что похоже на ключ — вырезается.
 */
object SecretRedactor {
    const val MASK = "[скрыто]"

    /** Ключи служб: sk-…, sk-ant-…, sk-or-v1-…; ключи Google (AIza…). */
    private val KEY = Regex("""\bsk-[A-Za-z0-9_\-]{12,}|\bAIza[0-9A-Za-z_\-]{30,}""")

    /** Токены GitHub: ghp_/gho_/ghu_/ghs_/ghr_ и github_pat_. */
    private val GITHUB = Regex("""\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})""")

    /** Заголовки и поля, несущие ключ: Authorization, x-api-key, Bearer …, api_key=…, "apiKey":"…". */
    private val HEADER = Regex(
        """(?i)(authorization\s*[:=]\s*(?:bearer\s+|basic\s+|token\s+)?|x-api-key\s*[:=]\s*|\bbearer\s+)[^\s,;"']+"""
    )
    private val FIELD = Regex(
        """(?i)(["']?(?:api[_-]?key|access[_-]?token|github[_-]?token|secret)["']?\s*[:=]\s*["']?)[^\s,;"'&}]+"""
    )
    private val QUERY_KEY = Regex("""(?i)([?&]key=)[^\s&"']+""")

    fun redact(text: String): String {
        if (text.isEmpty()) return text
        var t = KEY.replace(text, "sk-$MASK")
        t = GITHUB.replace(t, "gh-$MASK")
        t = HEADER.replace(t) { it.groupValues[1] + MASK }
        t = FIELD.replace(t) { it.groupValues[1] + MASK }
        t = QUERY_KEY.replace(t) { it.groupValues[1] + MASK }
        return t
    }

    /** Точные значения (ключ и токен из хранилища) вырезаются буквально, если они длиннее 7 знаков. */
    fun redactExact(text: String, secrets: List<String>): String {
        var t = text
        for (s in secrets) if (s.length >= 8) t = t.replace(s, MASK)
        return t
    }
}
