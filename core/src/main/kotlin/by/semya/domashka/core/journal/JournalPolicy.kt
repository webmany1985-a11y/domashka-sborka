package by.semya.domashka.core.journal

/**
 * Правила журнала: очистка записи перед сохранением и ограничение размера.
 * Старые записи удаляются первыми; новая запись не пропадает никогда.
 */
object JournalPolicy {
    const val MAX_ENTRIES = 1000
    const val MAX_BYTES = 2L * 1024 * 1024

    /** Длинный запрос или ответ обрезается: одна запись не должна съесть весь журнал. */
    const val MAX_FIELD_CHARS = 20_000

    /** Очищенная и укороченная запись — то, что попадает на диск. [extraSecrets] — буквальные ключи. */
    fun prepare(entry: JournalEntry, extraSecrets: List<String> = emptyList()): JournalEntry {
        fun clean(s: String): String =
            truncate(SecretRedactor.redact(SecretRedactor.redactExact(s, extraSecrets)))
        return entry.copy(
            operation = clean(entry.operation),
            model = entry.model?.let(::clean),
            request = clean(entry.request),
            response = entry.response?.let(::clean),
            error = entry.error?.let(::clean),
        )
    }

    private fun truncate(s: String): String =
        if (s.length <= MAX_FIELD_CHARS) s else s.take(MAX_FIELD_CHARS) + "… (обрезано, всего ${s.length} знаков)"

    /** Приблизительный размер записи на диске (UTF-8 текста + служебное). */
    fun sizeOf(e: JournalEntry): Long {
        fun b(s: String?): Long = s?.let { utf8Length(it).toLong() } ?: 0L
        return 160L + b(e.id) + b(e.operation) + b(e.model) + b(e.request) + b(e.response) + b(e.error)
    }

    private fun utf8Length(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            n += when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                Character.isHighSurrogate(c) -> { i++; 4 }
                else -> 3
            }
            i++
        }
        return n
    }

    /**
     * Не больше [maxEntries] записей и [maxBytes] байт: удаляются самые
     * старые (по времени). Порядок оставшихся сохраняется.
     */
    fun trim(entries: List<JournalEntry>, maxEntries: Int = MAX_ENTRIES, maxBytes: Long = MAX_BYTES): List<JournalEntry> {
        if (entries.isEmpty()) return entries
        // Новые — с конца списка (записи добавляются по мере появления), но ориентируемся на время
        val byAge = entries.withIndex().sortedByDescending { it.value.at * 1_000_000L + it.index }
        val keep = HashSet<Int>()
        var total = 0L
        for ((index, e) in byAge) {
            if (keep.size >= maxEntries) break
            val size = sizeOf(e)
            // Самая новая запись остаётся всегда, даже если одна превышает предел
            if (keep.isNotEmpty() && total + size > maxBytes) break
            keep.add(index)
            total += size
        }
        return entries.filterIndexed { i, _ -> i in keep }
    }
}
