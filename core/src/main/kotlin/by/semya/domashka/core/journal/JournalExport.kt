package by.semya.domashka.core.journal

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Журнал текстом для человека: для «Поделиться» и выгрузки в репозиторий. Хронологически, старые первыми. */
object JournalExport {
    private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    fun kindTitle(kind: JournalKind): String = when (kind) {
        JournalKind.MODEL_REQUEST -> "Запрос к модели"
        JournalKind.CHAT_TURN -> "Беседа"
        JournalKind.LESSON_EVENT -> "Занятие"
        JournalKind.ERROR -> "Ошибка"
    }

    fun time(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        TIME.format(Instant.ofEpochMilli(millis).atZone(zone))

    /**
     * @param header строка о приложении и телефоне (версия, Android) — первой строкой файла
     * @return весь журнал; секреты вырезаны ещё раз — на выходе тоже.
     */
    fun text(
        entries: List<JournalEntry>,
        header: String,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val sb = StringBuilder()
        sb.append("Журнал «Домашки»: ").append(header).append('\n')
        sb.append("Выгружено: ").append(time(nowMs, zone)).append(", записей: ").append(entries.size).append('\n')
        for (e in entries.sortedBy { it.at }) {
            sb.append("\n==== ").append(time(e.at, zone)).append(" · ").append(kindTitle(e.kind))
                .append(" · ").append(e.operation).append('\n')
            val facts = ArrayList<String>()
            e.model?.let { facts.add("модель: $it") }
            e.durationMs?.let { facts.add("длительность: ${seconds(it)}") }
            if (e.inputTokens != null || e.outputTokens != null) {
                facts.add("токены: ${e.inputTokens ?: "?"} → ${e.outputTokens ?: "?"}")
            }
            if (facts.isNotEmpty()) sb.append(facts.joinToString("; ")).append('\n')
            if (e.request.isNotBlank()) block(sb, "Запрос", e.request)
            e.response?.takeIf { it.isNotBlank() }?.let { block(sb, "Ответ", it) }
            e.error?.takeIf { it.isNotBlank() }?.let { block(sb, "Ошибка", it) }
        }
        return SecretRedactor.redact(sb.toString())
    }

    fun seconds(ms: Long): String = "%.1f с".format(java.util.Locale.ROOT, ms / 1000.0).replace('.', ',')

    private fun block(sb: StringBuilder, title: String, body: String) {
        sb.append(title).append(":\n")
        for (line in body.trimEnd().lines()) sb.append("    ").append(line).append('\n')
    }
}
