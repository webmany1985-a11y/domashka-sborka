package by.semya.domashka.core.ai

import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import java.util.UUID

/**
 * Одно обращение к службе с повторами, расходом и записью в журнал. Общее для
 * [CloudHomeworkAssistant] и [CloudHomeworkChecker]: транспорт, ключ, журнал
 * (без ключа и без base64) устроены в одном месте.
 */
internal class ModelCaller(
    private val transport: AiTransport,
    private val usageSink: (AiUsage) -> Unit,
    private val journal: JournalSink,
    private val pause: suspend (Long) -> Unit,
    private val config: (AiTask) -> AiConfig?,
) {
    private val retryDelays get() = CloudHomeworkAssistant.RETRY_DELAYS_MS

    /** Одно обращение с повторами там, где они осмысленны (сеть, перегрузка, лимит «слишком часто»). */
    suspend fun ask(
        task: AiTask,
        operation: AiOperation,
        system: String,
        messages: List<AiMessage>,
        maxTokens: Int,
    ): String {
        val base = config(task) ?: throw AiException(AiException.Kind.NO_KEY, ErrorTexts.NO_KEY)
        if (base.apiKey.isBlank()) throw AiException(AiException.Kind.NO_KEY, ErrorTexts.NO_KEY)
        val cfg = base.copy(maxTokens = maxTokens)
        val codec = AiProtocolCodec.forProtocol(cfg.protocol)
        val body = codec.buildRequest(cfg, system, messages).toString()
        val scrub = SecretScrubber(cfg.apiKey)
        val requestText = scrub.clean(
            JournalSupport.cut(
                if (operation == AiOperation.CHAT) JournalSupport.chatRequestText(system, messages)
                else JournalSupport.requestText(system, messages),
            ),
        )
        var attempt = 0
        while (true) {
            val startedAt = System.currentTimeMillis()
            val t0 = System.nanoTime()
            var raw: String? = null
            var usage: TokenCounts? = null
            var text: String? = null
            try {
                val reply = transport.postJson(codec.endpoint(cfg), codec.headers(cfg), body)
                raw = reply.body
                if (reply.code !in 200..299) throw codec.parseError(reply.code, reply.body)
                text = codec.parseReply(reply.body)
                usage = codec.parseUsage(reply.body)
                usage?.let {
                    usageSink(AiUsage(operation, cfg.model, it.input, it.output, it.cacheRead, it.cacheWrite))
                }
                record(operation, cfg, startedAt, t0, requestText, scrub.clean(JournalSupport.cut(text)), null, usage)
                return text
            } catch (e: AiException) {
                // Текст для экрана тоже чистим: служба могла вернуть ключ в описании ошибки
                val clean = if (scrub.clean(e.message.orEmpty()) == e.message) e
                else AiException(e.kind, scrub.clean(e.message.orEmpty()), e.status, e.cause)
                val detail = buildString {
                    append(clean.message)
                    clean.status?.let { append(" [HTTP ").append(it).append("]") }
                    if (!raw.isNullOrBlank()) append("\nОтвет службы: ").append(JournalSupport.cut(raw, JournalSupport.MAX_RAW))
                }
                record(operation, cfg, startedAt, t0, requestText, null, scrub.clean(detail), null)
                val limit = retriesFor(clean)
                if (attempt >= limit) throw clean
                pause(retryDelays[attempt.coerceAtMost(retryDelays.lastIndex)])
                attempt++
            }
        }
    }

    /** Журнал не должен ломать работу: любой сбой записи глотаем. */
    private fun record(
        operation: AiOperation,
        cfg: AiConfig,
        startedAt: Long,
        t0: Long,
        request: String,
        response: String?,
        error: String?,
        usage: TokenCounts?,
    ) {
        runCatching {
            journal.record(
                JournalEntry(
                    id = UUID.randomUUID().toString(),
                    at = startedAt,
                    kind = JournalKind.MODEL_REQUEST,
                    operation = JournalSupport.operationTitle(operation),
                    model = cfg.model,
                    durationMs = (System.nanoTime() - t0) / 1_000_000,
                    request = request,
                    response = response,
                    error = error,
                    inputTokens = usage?.input,
                    outputTokens = usage?.output,
                ),
            )
        }
    }

    private fun retriesFor(e: AiException): Int = when (e.kind) {
        AiException.Kind.NETWORK -> 1
        AiException.Kind.SERVER -> 2
        AiException.Kind.RATE_LIMIT -> if (e.message == ErrorTexts.DAILY_LIMIT) 0 else 1
        else -> 0
    }
}
