package by.semya.domashka.core.ai

import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.DiaryParser
import by.semya.domashka.core.journal.JournalSink
import kotlinx.coroutines.delay

/**
 * Разбор дневника моделью через облачную службу. Транспорт, ключ, повторы и журнал —
 * общие с [CloudHomeworkChecker] ([ModelCaller]).
 *
 * Фото уходит config(VISION), речь и текст страницы — config(CHAT). Нет ключа — [AiException] NO_KEY.
 * Ответ, не разобравшийся как JSON, повторяется один раз (FORMAT). Пустой список — заданий
 * не найдено, не ошибка. Правила дат — в [DiaryPrompts]. Журнал: операция «Разбор дневника»,
 * фото — «[фото N КБ]»; расход — в [usageSink].
 */
class CloudDiaryParser(
    transport: AiTransport,
    usageSink: (AiUsage) -> Unit = {},
    journal: JournalSink = JournalSink.NONE,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    config: (AiTask) -> AiConfig?,
) : DiaryParser {

    private val caller = ModelCaller(transport, usageSink, journal, pause, config)

    override suspend fun fromPhoto(image: PageImage, today: String): List<DiaryDraft> {
        val day = DiaryPrompts.requireToday(today)
        val system = DiaryPrompts.photoSystem(day)
        val parts = listOf(AiPart.Image(image), AiPart.Text(DiaryPrompts.photoMessage()))
        return ask(AiTask.VISION, system, parts, day)
    }

    override suspend fun fromSpeech(spoken: String, today: String): List<DiaryDraft> {
        val day = DiaryPrompts.requireToday(today)
        if (spoken.isBlank()) return emptyList()
        return ask(AiTask.CHAT, DiaryPrompts.speechSystem(day), listOf(AiPart.Text(DiaryPrompts.speechMessage(spoken))), day)
    }

    override suspend fun fromDiaryPageText(pageText: String, today: String): List<DiaryDraft> {
        val day = DiaryPrompts.requireToday(today)
        if (pageText.isBlank()) return emptyList()
        return ask(AiTask.CHAT, DiaryPrompts.pageSystem(day), listOf(AiPart.Text(DiaryPrompts.pageMessage(pageText))), day)
    }

    private suspend fun ask(task: AiTask, system: String, parts: List<AiPart>, day: java.time.LocalDate): List<DiaryDraft> {
        val messages = listOf(AiMessage(AiMessage.Role.USER, parts))
        return withFormatRetry {
            val reply = caller.ask(task, AiOperation.PARSE_DIARY, system, messages, MAX_TOKENS)
            DiaryPrompts.parse(reply, day)
        }
    }

    /** Один повтор, если ответ модели не разобрался (бесплатные модели иногда отвечают не в формате). */
    private suspend fun <T> withFormatRetry(block: suspend () -> T): T =
        try {
            block()
        } catch (e: AiException) {
            if (e.kind != AiException.Kind.FORMAT) throw e
            pause(CloudHomeworkAssistant.RETRY_DELAYS_MS[0])
            block()
        }

    companion object {
        /** Потолок на одно обращение: неделя заданий по всем предметам с запасом на «рассуждения». */
        const val MAX_TOKENS = 3000
    }
}
