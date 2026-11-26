package by.semya.domashka.core.ai

import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * «Проверить» в настройках: ключ принят / модель известна службе / отвечает
 * текстом / читает фото / вызывает инструменты.
 *
 * Расход сведён к минимуму (каждое обращение к модели — деньги или дневной
 * лимит бесплатных; GET списка моделей и ключа токенов не тратят):
 *  1. ступень без модели — GET: ключ и список моделей. У OpenRouter список
 *     открытый и отдаёт `input_modalities` и `supported_parameters`, у
 *     Anthropic `GET /models/{id}` отдаёт `capabilities.image_input`. Если
 *     служба сама говорит, что модель без картинок или без инструментов, —
 *     запрос на это не тратится, и неизвестная службе модель не гоняется.
 *  2. текст и картинка — ОДНИМ запросом («какого цвета картинка?»): ответ
 *     доказывает и текст, и зрение; время ответа — с этого запроса. Отдельно
 *     текстовый запрос делается, только если запрос с картинкой отклонён
 *     (иначе не понять, виновата картинка или сама модель).
 *  3. инструменты — отдельным запросом: смешивать с картинкой нельзя, иначе
 *     отказ 400 не объяснить. Принуждение `tool_choice` не используется
 *     (часть актуальных моделей отвечает на него 400) — только просьба в тексте.
 * Итого в норме 2 обращения к модели, в худшем случае 3.
 *
 * Каждое обращение (и GET) пишется в [journal] с операцией «Проверка модели».
 * Ключ в журнал не попадает.
 */
class CloudModelProbe(
    private val transport: AiTransport,
    private val journal: JournalSink = JournalSink.NONE,
) : ModelProbe {

    override suspend fun probe(config: AiConfig): ProbeResult {
        if (config.apiKey.isBlank()) {
            return result(key = ProbeCheck.FAIL, summary = ErrorTexts.NO_KEY)
        }
        val run = Run(config.copy(maxTokens = MAX_TOKENS))
        return try {
            run.execute()
        } catch (e: AiException) {
            run.failed(e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            run.finish(summary = "Проверка не удалась: ${run.scrub.clean(e.message ?: "неизвестная ошибка")}")
        }
    }

    private inner class Run(val cfg: AiConfig) {
        val codec = AiProtocolCodec.forProtocol(cfg.protocol)
        val scrub = SecretScrubber(cfg.apiKey)

        var key = ProbeCheck.NOT_CHECKED
        var known = ProbeCheck.NOT_CHECKED
        var text = ProbeCheck.NOT_CHECKED
        var image = ProbeCheck.NOT_CHECKED
        var tools = ProbeCheck.NOT_CHECKED
        var latency: Long? = null

        /** Причина, по которой что-то осталось непроверенным: лимит, перегрузка, нет связи. */
        var blocked: String? = null
        var textReason: String? = null
        var toolsReason: String? = null

        // Что служба сообщила о модели заранее; null — не сообщила
        var imageAdvertised: Boolean? = null
        var toolsAdvertised: Boolean? = null

        suspend fun execute(): ProbeResult {
            if (!catalogStep()) return finish()
            if (!textAndImageStep()) return finish()
            toolsStep()
            return finish()
        }

        // ---- ступень 1: ключ и список моделей (без токенов) -------------------------

        /** false — дальше идти незачем (ключ не принят / модель неизвестна). */
        private suspend fun catalogStep(): Boolean {
            val base = cfg.baseUrl.trim().trimEnd('/')
            when {
                cfg.protocol == AiProtocol.ANTHROPIC -> {
                    val r = get("$base/models/${cfg.model}", codec.headers(cfg), "Модель ${cfg.model}: ключ и возможности")
                    when {
                        r.code in 200..299 -> {
                            key = ProbeCheck.OK; known = ProbeCheck.OK
                            imageAdvertised = parseObject(r.body)?.let { anthropicImageInput(it) }
                        }
                        r.code == 401 || r.code == 403 -> { key = ProbeCheck.FAIL; return false }
                        r.code == 404 -> { key = ProbeCheck.OK; known = ProbeCheck.FAIL; return false }
                        r.code == 429 -> blocked = rateText(r.body)
                        else -> Unit // служба не ответила по делу — решат обращения
                    }
                }
                AiPresets.isOpenRouter(cfg.baseUrl) -> {
                    val k = get("$base/key", codec.headers(cfg), "Проверка ключа")
                    when {
                        k.code in 200..299 -> key = ProbeCheck.OK
                        k.code == 401 || k.code == 403 -> { key = ProbeCheck.FAIL; return false }
                        k.code == 429 -> blocked = rateText(k.body)
                        else -> Unit
                    }
                    // Список моделей открытый: ключ не шлём
                    val m = get("$base/models", emptyMap(), "Список моделей")
                    if (m.code in 200..299) {
                        val entry = findOpenRouterModel(m.body, cfg.model)
                        if (entry == null) { known = ProbeCheck.FAIL; return false }
                        known = ProbeCheck.OK
                        imageAdvertised = entry.image
                        toolsAdvertised = entry.tools
                    }
                }
                else -> {
                    val m = get("$base/models", codec.headers(cfg), "Список моделей")
                    when {
                        m.code in 200..299 -> {
                            key = ProbeCheck.OK
                            // Список у служб бывает неполным: отсутствие в нём не приговор, решит обращение
                            if (listedIds(m.body)?.let { cfg.model in it } == true) known = ProbeCheck.OK
                        }
                        m.code == 401 || m.code == 403 -> { key = ProbeCheck.FAIL; return false }
                        m.code == 429 -> blocked = rateText(m.body)
                        else -> Unit
                    }
                }
            }
            return true
        }

        // ---- ступень 2: текст + картинка одним запросом --------------------------------

        /** false — продолжать нельзя (ключ, неизвестная модель, лимит, сеть). */
        private suspend fun textAndImageStep(): Boolean {
            if (blocked != null) return false
            if (imageAdvertised == false) {
                image = ProbeCheck.FAIL
                return textOnly()
            }
            val msg = AiMessage(
                AiMessage.Role.USER,
                listOf(AiPart.Image(ProbeImage.red), AiPart.Text(COLOR_QUESTION)),
            )
            val a = chat(listOf(msg), SYSTEM_IMAGE, emptyList(), "Текст и картинка")
            if (a.exception == null) {
                val reply = a.text.orEmpty()
                text = ProbeCheck.OK
                latency = a.durationMs
                image = if (isRed(reply)) ProbeCheck.OK else ProbeCheck.FAIL
                return true
            }
            val e = a.exception
            return when {
                e.kind == AiException.Kind.AUTH -> { key = ProbeCheck.FAIL; false }
                e.kind == AiException.Kind.RATE_LIMIT -> { key = okIfUnknown(); blocked = rateText(a.raw.orEmpty()); false }
                e.kind == AiException.Kind.NETWORK || e.kind == AiException.Kind.SERVER -> { blocked = e.message; false }
                e.kind == AiException.Kind.UNKNOWN_MODEL && !ErrorTexts.isImageRejection(a.raw.orEmpty()) -> {
                    key = okIfUnknown(); known = ProbeCheck.FAIL; false
                }
                else -> {
                    // Отказ на запрос с картинкой: узнаём, жива ли модель без неё
                    key = okIfUnknown()
                    image = ProbeCheck.FAIL
                    textOnly()
                }
            }
        }

        private suspend fun textOnly(): Boolean {
            val a = chat(listOf(AiMessage.user(TEXT_QUESTION)), SYSTEM_TEXT, emptyList(), "Только текст")
            if (a.exception == null) {
                text = ProbeCheck.OK
                latency = a.durationMs
                return true
            }
            val e = a.exception
            when {
                e.kind == AiException.Kind.AUTH -> key = ProbeCheck.FAIL
                e.kind == AiException.Kind.RATE_LIMIT -> { key = okIfUnknown(); blocked = rateText(a.raw.orEmpty()) }
                e.kind == AiException.Kind.NETWORK || e.kind == AiException.Kind.SERVER -> blocked = e.message
                e.kind == AiException.Kind.UNKNOWN_MODEL -> { key = okIfUnknown(); known = ProbeCheck.FAIL }
                else -> { key = okIfUnknown(); text = ProbeCheck.FAIL; textReason = e.message }
            }
            return false
        }

        // ---- ступень 3: инструменты ------------------------------------------------------

        private suspend fun toolsStep() {
            if (toolsAdvertised == false) {
                tools = ProbeCheck.FAIL
                toolsReason = "служба не даёт ей инструменты"
                return
            }
            val a = chat(listOf(AiMessage.user(TOOL_QUESTION)), SYSTEM_TOOLS, listOf(TOOL), "Инструменты")
            val e = a.exception
            if (e == null) {
                if (TOOL.name in a.toolCalls) {
                    tools = ProbeCheck.OK
                } else {
                    tools = ProbeCheck.FAIL
                    toolsReason = "модель не вызвала инструмент, а ответила текстом"
                }
                return
            }
            when {
                e.kind == AiException.Kind.AUTH -> key = ProbeCheck.FAIL
                e.kind == AiException.Kind.RATE_LIMIT -> blocked = rateText(a.raw.orEmpty())
                e.kind == AiException.Kind.NETWORK || e.kind == AiException.Kind.SERVER -> blocked = e.message
                // 400/404 с упоминанием инструментов: «no endpoints found that support tool use»
                (e.status ?: 0) in 400..404 && ErrorTexts.isToolRejection(a.raw.orEmpty()) -> {
                    tools = ProbeCheck.FAIL
                    toolsReason = "служба не даёт ей инструменты"
                }
                // Ответ 200, но пустой: модель промолчала — вызова не было
                e.kind == AiException.Kind.FORMAT -> {
                    tools = ProbeCheck.FAIL
                    toolsReason = "модель не вызвала инструмент"
                }
                // Прочий отказ — не доказательство ни в ту, ни в другую сторону
                else -> blocked = e.message
            }
        }

        // ---- итог --------------------------------------------------------------------------

        fun failed(e: AiException): ProbeResult {
            when (e.kind) {
                AiException.Kind.AUTH -> key = ProbeCheck.FAIL
                else -> blocked = scrub.clean(e.message.orEmpty())
            }
            return finish()
        }

        fun finish(summary: String? = null): ProbeResult = result(
            key, known, text, image, tools, latency,
            summary ?: summarize(),
        )

        private fun okIfUnknown() = if (key == ProbeCheck.NOT_CHECKED) ProbeCheck.OK else key

        private fun summarize(): String {
            if (key == ProbeCheck.FAIL) return "Ключ не принят — проверьте ключ в настройках."
            if (known == ProbeCheck.FAIL) return "Служба не знает эту модель — выберите другую в настройках."
            if (text == ProbeCheck.FAIL) {
                return "Модель не отвечает текстом" + (textReason?.let { ": $it" } ?: ".")
            }
            blocked?.let { reason ->
                return when (reason) {
                    ErrorTexts.DAILY_LIMIT, ErrorTexts.TOO_OFTEN ->
                        "Проверка не завершена: $reason Остальное не проверено — повторите позже."
                    else -> "Проверка не завершена: $reason"
                }
            }
            val problems = ArrayList<String>()
            if (image == ProbeCheck.FAIL) problems += "не читает фото — для распознавания страниц выберите другую"
            if (tools == ProbeCheck.FAIL) problems += "не вызывает инструменты (" + (toolsReason ?: "модель не вызвала инструмент") + ")"
            if (problems.isNotEmpty()) return "Модель отвечает, но " + problems.joinToString(" и ") + "."
            return "Всё работает: ключ принят, модель отвечает, читает фото и вызывает инструменты" +
                (latency?.let { " (ответ за ${formatSeconds(it)} с)" } ?: "") + "."
        }

        // ---- обмен -------------------------------------------------------------------------

        private suspend fun get(url: String, headers: Map<String, String>, what: String): HttpReply {
            val startedAt = System.currentTimeMillis()
            val t0 = System.nanoTime()
            return try {
                val r = transport.getJson(url, headers)
                note(startedAt, t0, "GET: $what", "HTTP ${r.code}", if (r.code in 200..299) null else scrub.clean(JournalSupport.cut(r.body, JournalSupport.MAX_RAW)))
                r
            } catch (e: AiException) {
                note(startedAt, t0, "GET: $what", null, scrub.clean(e.message.orEmpty()))
                throw e
            }
        }

        private suspend fun chat(
            messages: List<AiMessage>,
            system: String,
            toolList: List<AiTool>,
            what: String,
        ): Answer {
            val body = codec.buildRequest(cfg, system, messages, toolList).toString()
            val request = scrub.clean("[$what]\n" + JournalSupport.requestText(system, messages) +
                (if (toolList.isEmpty()) "" else "\n[инструмент: ${toolList.joinToString { it.name }}]"))
            val startedAt = System.currentTimeMillis()
            val t0 = System.nanoTime()
            var raw: String? = null
            try {
                val reply = transport.postJson(codec.endpoint(cfg), codec.headers(cfg), body)
                raw = reply.body
                if (reply.code !in 200..299) throw codec.parseError(reply.code, reply.body)
                val calls = codec.parseToolCalls(reply.body)
                val txt = if (calls.isNotEmpty()) {
                    runCatching { codec.parseReply(reply.body) }.getOrNull().orEmpty()
                } else codec.parseReply(reply.body)
                val usage = codec.parseUsage(reply.body)
                val dur = (System.nanoTime() - t0) / 1_000_000
                val shown = if (calls.isNotEmpty()) "Вызов инструмента: ${calls.joinToString()}" +
                    (if (txt.isNotBlank()) "\n$txt" else "") else txt
                record(startedAt, dur, request, scrub.clean(JournalSupport.cut(shown)), null, usage)
                return Answer(txt, calls, dur, null, raw)
            } catch (e: AiException) {
                val dur = (System.nanoTime() - t0) / 1_000_000
                val detail = buildString {
                    append(e.message)
                    e.status?.let { append(" [HTTP ").append(it).append("]") }
                    if (!raw.isNullOrBlank()) append("\nОтвет службы: ").append(JournalSupport.cut(raw, JournalSupport.MAX_RAW))
                }
                record(startedAt, dur, request, null, scrub.clean(detail), null)
                // Ответ 200 без текста, но с вызовом инструмента — не ошибка
                val calls = if (raw != null && e.kind == AiException.Kind.FORMAT) codec.parseToolCalls(raw) else emptyList()
                if (calls.isNotEmpty()) return Answer("", calls, dur, null, raw)
                val clean = AiException(e.kind, scrub.clean(e.message.orEmpty()), e.status, e.cause)
                return Answer(null, emptyList(), dur, clean, raw)
            }
        }

        private fun record(at: Long, dur: Long, request: String, response: String?, error: String?, usage: TokenCounts?) {
            emit(
                JournalEntry(
                    id = UUID.randomUUID().toString(), at = at, kind = JournalKind.MODEL_REQUEST,
                    operation = JournalSupport.PROBE_OPERATION, model = cfg.model, durationMs = dur,
                    request = request, response = response, error = error,
                    inputTokens = usage?.input, outputTokens = usage?.output,
                ),
            )
        }

        private fun note(at: Long, t0: Long, request: String, response: String?, error: String?) {
            emit(
                JournalEntry(
                    id = UUID.randomUUID().toString(), at = at, kind = JournalKind.MODEL_REQUEST,
                    operation = JournalSupport.PROBE_OPERATION, model = cfg.model,
                    durationMs = (System.nanoTime() - t0) / 1_000_000,
                    request = request, response = response, error = error,
                ),
            )
        }

        private fun emit(entry: JournalEntry) {
            runCatching { journal.record(entry) }
        }

        private fun rateText(body: String): String =
            if (RateLimitHint.isFreeDailyLimit(body)) ErrorTexts.DAILY_LIMIT else ErrorTexts.TOO_OFTEN
    }

    private class Answer(
        val text: String?,
        val toolCalls: List<String>,
        val durationMs: Long,
        val exception: AiException?,
        val raw: String?,
    )

    private fun result(
        key: ProbeCheck = ProbeCheck.NOT_CHECKED,
        known: ProbeCheck = ProbeCheck.NOT_CHECKED,
        text: ProbeCheck = ProbeCheck.NOT_CHECKED,
        image: ProbeCheck = ProbeCheck.NOT_CHECKED,
        tools: ProbeCheck = ProbeCheck.NOT_CHECKED,
        latency: Long? = null,
        summary: String,
    ) = ProbeResult(key, known, text, image, tools, latency, summary)

    // ---- разбор каталогов (чистые функции) --------------------------------------------------

    internal class CatalogEntry(val image: Boolean?, val tools: Boolean?)

    internal companion object {
        const val MAX_TOKENS = 600
        private const val SYSTEM_IMAGE = "Ты проверяешь связь. Отвечай одним словом."
        private const val SYSTEM_TEXT = "Ты проверяешь связь. Отвечай коротко."
        private const val SYSTEM_TOOLS = "Ты проверяешь связь. Когда нужно узнать время, вызывай инструмент get_time и ничего не пиши."
        private const val COLOR_QUESTION =
            "Какого цвета эта картинка? Ответь одним словом: красный, зелёный, синий или чёрный."
        private const val TEXT_QUESTION = "Ответь одним словом: сколько будет два плюс два?"
        private const val TOOL_QUESTION = "Который сейчас час? Вызови инструмент get_time."

        val TOOL = AiTool(
            name = "get_time",
            description = "Возвращает текущее время. Вызови, когда спрашивают, который час.",
            schema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject { })
            },
        )

        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        private fun parseObject(body: String): JsonObject? =
            runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()

        fun isRed(reply: String): Boolean {
            val l = reply.lowercase()
            return "красн" in l || "red" in l
        }

        fun formatSeconds(ms: Long): String {
            val tenths = (ms + 50) / 100
            return "${tenths / 10},${tenths % 10}"
        }

        /** `capabilities.image_input.supported` из ответа `GET /v1/models/{id}`; null — поля нет. */
        fun anthropicImageInput(obj: JsonObject): Boolean? =
            (((obj["capabilities"] as? JsonObject)?.get("image_input") as? JsonObject)?.get("supported") as? JsonPrimitive)
                ?.booleanOrNull

        /** Идентификаторы из `{"data":[{"id":...}]}` (OpenAI-совместимые службы); null — формат не тот. */
        fun listedIds(body: String): Set<String>? {
            val data = parseObject(body)?.get("data") as? JsonArray ?: return null
            return data.mapNotNull { ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull }.toSet()
        }

        private val VARIANTS = listOf(":nitro", ":floor", ":online", ":exacto", ":extended")

        /**
         * Модель в каталоге OpenRouter. Суффиксы-режимы (`:nitro`, `:floor` …) в
         * каталоге отдельными строками не значатся — отбрасываются; `:free` значится.
         */
        fun findOpenRouterModel(body: String, model: String): CatalogEntry? {
            val data = parseObject(body)?.get("data") as? JsonArray ?: return null
            val wanted = VARIANTS.fold(model.trim()) { m, v -> m.removeSuffix(v) }
            val entry = data.firstOrNull {
                ((it as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull == wanted
            } as? JsonObject ?: return null
            val modalities = ((entry["architecture"] as? JsonObject)?.get("input_modalities") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            val params = (entry["supported_parameters"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            return CatalogEntry(
                image = modalities?.let { "image" in it },
                tools = params?.let { "tools" in it },
            )
        }
    }
}
