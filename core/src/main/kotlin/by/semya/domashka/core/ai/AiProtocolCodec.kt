package by.semya.domashka.core.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Сообщение в нейтральном виде; в JSON его раскладывает кодек протокола. */
data class AiMessage(val role: Role, val parts: List<AiPart>) {
    enum class Role { USER, ASSISTANT }

    companion object {
        fun user(text: String) = AiMessage(Role.USER, listOf(AiPart.Text(text)))
        fun assistant(text: String) = AiMessage(Role.ASSISTANT, listOf(AiPart.Text(text)))
    }
}

sealed interface AiPart {
    data class Text(val text: String) : AiPart
    /**
     * [cacheable] — неизменная картинка (страница на все попытки): у Anthropic на блок
     * ставится cache_control, и кэшируется всё до него (системный промпт и картинка).
     * Картинка стоит раньше текста, поэтому меняющийся текст префикс не ломает.
     */
    class Image(val image: PageImage, val cacheable: Boolean = false) : AiPart
}

/** Инструмент для проверки модели: имя, описание, JSON Schema параметров. */
data class AiTool(val name: String, val description: String, val schema: JsonObject)

/**
 * Перевод нейтрального запроса в формат службы и обратно. Чистые функции —
 * тестируются на образцах JSON без сети.
 */
interface AiProtocolCodec {
    /** Полный адрес: baseUrl + `/chat/completions` или `/messages`. */
    fun endpoint(config: AiConfig): String

    /** Заголовки: ключ (`Authorization: Bearer` / `x-api-key` + `anthropic-version`). */
    fun headers(config: AiConfig): Map<String, String>

    /** [tools] — только для проверки модели; `tool_choice` не шлётся (часть моделей отвечает на него 400). */
    fun buildRequest(
        config: AiConfig,
        system: String,
        messages: List<AiMessage>,
        tools: List<AiTool> = emptyList(),
    ): JsonObject

    /** Имена инструментов, которые модель вызвала в этом ответе (пусто — вызовов нет). */
    fun parseToolCalls(body: String): List<String> = emptyList()

    /** Текст ответа модели. @throws AiException(FORMAT) */
    fun parseReply(body: String): String

    /** Отказ службы → AiException с текстом для экрана. */
    fun parseError(code: Int, body: String): AiException

    /** Расход токенов из успешного ответа; null, если служба его не назвала. */
    fun parseUsage(body: String): TokenCounts? = null

    companion object {
        fun forProtocol(protocol: AiProtocol): AiProtocolCodec = when (protocol) {
            AiProtocol.OPENAI_COMPATIBLE -> OpenAiCodec
            AiProtocol.ANTHROPIC -> AnthropicCodec
            AiProtocol.QWEN_WEB -> QwenWebCodec
        }
    }
}

/** Токены из ответа службы (без привязки к операции и модели). */
data class TokenCounts(val input: Int, val output: Int, val cacheRead: Int = 0, val cacheWrite: Int = 0)

/** Chat Completions. Изображение: `{"type":"image_url","image_url":{"url":"data:<mime>;base64,..."}}`. */
object OpenAiCodec : AiProtocolCodec {
    override fun endpoint(config: AiConfig): String = config.baseUrl.trim().trimEnd('/') + "/chat/completions"

    override fun headers(config: AiConfig): Map<String, String> = mapOf(
        "Authorization" to "Bearer ${config.apiKey}",
        "Content-Type" to "application/json",
    )

    override fun buildRequest(
        config: AiConfig,
        system: String,
        messages: List<AiMessage>,
        tools: List<AiTool>,
    ): JsonObject =
        buildJsonObject {
            put("model", config.model)
            put("max_tokens", config.maxTokens)
            if (tools.isNotEmpty()) {
                putJsonArray("tools") {
                    tools.forEach { t ->
                        add(buildJsonObject {
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", t.name)
                                put("description", t.description)
                                put("parameters", t.schema)
                            })
                        })
                    }
                }
            }
            putJsonArray("messages") {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                messages.forEach { m ->
                    add(buildJsonObject {
                        put("role", if (m.role == AiMessage.Role.USER) "user" else "assistant")
                        val hasImage = m.parts.any { it is AiPart.Image }
                        if (!hasImage) {
                            // Без картинки — обычная строка: так принимают все совместимые службы
                            put("content", m.parts.filterIsInstance<AiPart.Text>().joinToString("\n") { it.text })
                        } else {
                            put("content", buildJsonArray {
                                m.parts.forEach { p ->
                                    add(when (p) {
                                        is AiPart.Text -> buildJsonObject { put("type", "text"); put("text", p.text) }
                                        is AiPart.Image -> buildJsonObject {
                                            put("type", "image_url")
                                            put("image_url", buildJsonObject {
                                                put("url", "data:${p.image.mimeType};base64,${p.image.base64()}")
                                            })
                                        }
                                    })
                                }
                            })
                        }
                    })
                }
            }
        }

    override fun parseReply(body: String): String {
        val root = parseRoot(body)
        val choices = root["choices"] as? JsonArray
        if (choices.isNullOrEmpty()) {
            // OpenRouter бывает отвечает 200 с телом {"error": {...}}
            (root["error"] as? JsonObject)?.let { err ->
                throw ErrorTexts.from(err["code"].intOrNullSafe() ?: 502, body)
            }
            throw formatError("Служба вернула пустой ответ. Попробуйте ещё раз.")
        }
        val first = choices[0] as? JsonObject ?: throw formatError(UNREADABLE)
        (first["error"] as? JsonObject)?.let { err ->
            throw ErrorTexts.from(err["code"].intOrNullSafe() ?: 502, body)
        }
        val message = first["message"] as? JsonObject
        // content бывает null (модель думала или отказалась), строкой или массивом частей
        val text = when (val content = message?.get("content")) {
            null, JsonNull -> (first["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            is JsonPrimitive -> content.contentOrNull.orEmpty()
            is JsonArray -> content.joinToString("") { part ->
                when (part) {
                    is JsonPrimitive -> part.contentOrNull.orEmpty()
                    is JsonObject -> (part["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    else -> ""
                }
            }
            else -> ""
        }
        if (text.isBlank()) {
            val truncated = (first["finish_reason"] as? JsonPrimitive)?.contentOrNull == "length"
            throw formatError(
                if (truncated) "Ответ модели оборвался, не успев начаться. Попробуйте ещё раз."
                else "Модель не ответила. Попробуйте ещё раз.",
            )
        }
        return text
    }

    override fun parseToolCalls(body: String): List<String> {
        val root = runCatching { parseRoot(body) }.getOrNull() ?: return emptyList()
        val message = ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
        val calls = message?.get("tool_calls") as? JsonArray ?: return emptyList()
        return calls.mapNotNull { c ->
            (((c as? JsonObject)?.get("function") as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull
        }
    }

    override fun parseError(code: Int, body: String): AiException = ErrorTexts.from(code, body)

    override fun parseUsage(body: String): TokenCounts? {
        val usage = runCatching { parseRoot(body)["usage"] as? JsonObject }.getOrNull() ?: return null
        val details = usage["prompt_tokens_details"] as? JsonObject
        return TokenCounts(
            input = usage["prompt_tokens"].intOrNullSafe() ?: 0,
            output = usage["completion_tokens"].intOrNullSafe() ?: 0,
            cacheRead = details?.get("cached_tokens").intOrNullSafe() ?: 0,
            cacheWrite = details?.get("cache_write_tokens").intOrNullSafe() ?: 0,
        )
    }
}

/**
 * Messages API. Изображение: `{"type":"image","source":{"type":"base64","media_type":...,"data":...}}`.
 * Системный промпт уходит блоком с `cache_control` — неизменная часть кэшируется
 * (кэш срабатывает, когда префикс не короче минимума модели; короче — молча без кэша).
 * Параметры сэмплирования (temperature и т. п.) не шлются: часть актуальных моделей
 * отвечает на них 400.
 */
object AnthropicCodec : AiProtocolCodec {
    const val VERSION = "2023-06-01"

    override fun endpoint(config: AiConfig): String = config.baseUrl.trim().trimEnd('/') + "/messages"

    override fun headers(config: AiConfig): Map<String, String> = mapOf(
        "x-api-key" to config.apiKey,
        "anthropic-version" to VERSION,
        "Content-Type" to "application/json",
    )

    override fun buildRequest(
        config: AiConfig,
        system: String,
        messages: List<AiMessage>,
        tools: List<AiTool>,
    ): JsonObject =
        buildJsonObject {
            put("model", config.model)
            put("max_tokens", config.maxTokens)
            if (tools.isNotEmpty()) {
                putJsonArray("tools") {
                    tools.forEach { t ->
                        add(buildJsonObject {
                            put("name", t.name)
                            put("description", t.description)
                            put("input_schema", t.schema)
                        })
                    }
                }
            }
            putJsonArray("system") {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", system)
                    put("cache_control", buildJsonObject { put("type", "ephemeral") })
                })
            }
            putJsonArray("messages") {
                messages.forEach { m ->
                    add(buildJsonObject {
                        put("role", if (m.role == AiMessage.Role.USER) "user" else "assistant")
                        put("content", buildJsonArray {
                            // Картинки раньше текста — так советует документация по зрению
                            val ordered = m.parts.filterIsInstance<AiPart.Image>() + m.parts.filterIsInstance<AiPart.Text>()
                            ordered.forEach { p ->
                                add(when (p) {
                                    is AiPart.Text -> buildJsonObject { put("type", "text"); put("text", p.text) }
                                    is AiPart.Image -> buildJsonObject {
                                        put("type", "image")
                                        put("source", buildJsonObject {
                                            put("type", "base64")
                                            put("media_type", p.image.mimeType)
                                            put("data", p.image.base64())
                                        })
                                        if (p.cacheable) put("cache_control", buildJsonObject { put("type", "ephemeral") })
                                    }
                                })
                            }
                        })
                    })
                }
            }
        }

    override fun parseReply(body: String): String {
        val root = parseRoot(body)
        if ((root["type"] as? JsonPrimitive)?.contentOrNull == "error") throw ErrorTexts.from(500, body)
        val blocks = root["content"] as? JsonArray ?: throw formatError(UNREADABLE)
        val text = blocks.mapNotNull { b ->
            val o = b as? JsonObject ?: return@mapNotNull null
            if ((o["type"] as? JsonPrimitive)?.contentOrNull == "text") (o["text"] as? JsonPrimitive)?.contentOrNull else null
        }.joinToString("")
        if (text.isBlank()) {
            val stop = (root["stop_reason"] as? JsonPrimitive)?.contentOrNull
            throw formatError(
                when (stop) {
                    "refusal" -> "Модель отказалась отвечать на этот запрос."
                    "max_tokens" -> "Ответ модели оборвался, не успев начаться. Попробуйте ещё раз."
                    else -> "Модель не ответила. Попробуйте ещё раз."
                },
            )
        }
        return text
    }

    override fun parseToolCalls(body: String): List<String> {
        val root = runCatching { parseRoot(body) }.getOrNull() ?: return emptyList()
        val blocks = root["content"] as? JsonArray ?: return emptyList()
        return blocks.mapNotNull { b ->
            val o = b as? JsonObject ?: return@mapNotNull null
            if ((o["type"] as? JsonPrimitive)?.contentOrNull == "tool_use") (o["name"] as? JsonPrimitive)?.contentOrNull else null
        }
    }

    override fun parseError(code: Int, body: String): AiException = ErrorTexts.from(code, body)

    override fun parseUsage(body: String): TokenCounts? {
        val usage = runCatching { parseRoot(body)["usage"] as? JsonObject }.getOrNull() ?: return null
        return TokenCounts(
            input = usage["input_tokens"].intOrNullSafe() ?: 0,
            output = usage["output_tokens"].intOrNullSafe() ?: 0,
            cacheRead = usage["cache_read_input_tokens"].intOrNullSafe() ?: 0,
            cacheWrite = usage["cache_creation_input_tokens"].intOrNullSafe() ?: 0,
        )
    }
}

private const val UNREADABLE = "Не удалось разобрать ответ службы. Попробуйте ещё раз."

private val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

private fun formatError(message: String) = AiException(AiException.Kind.FORMAT, message)

private fun parseRoot(body: String): JsonObject =
    try {
        lenientJson.parseToJsonElement(body).jsonObject
    } catch (e: Exception) {
        throw AiException(AiException.Kind.FORMAT, UNREADABLE, cause = e)
    }

private fun JsonElement?.intOrNullSafe(): Int? = (this as? JsonPrimitive)?.intOrNull

/** Как назвать 429 человеку: под одним кодом у OpenRouter два разных ограничения. */
object RateLimitHint {
    /** Упёрлись ли в дневной лимит бесплатных моделей (ждать минуту бесполезно). */
    fun isFreeDailyLimit(body: String): Boolean {
        val lower = body.lowercase()
        if ("free-models-per-day" in lower) return true
        if ("per-min" in lower || "per min" in lower) return false
        return "free" in lower && ("per-day" in lower || "per day" in lower)
    }
}

/** Тексты отказов службы — по-русски, для родителя/ребёнка на экране. */
object ErrorTexts {
    const val DAILY_LIMIT =
        "Исчерпан дневной лимит бесплатных запросов. Попробуйте завтра или выберите другую модель в настройках."
    const val TOO_OFTEN = "Слишком много запросов. Подождите минуту и попробуйте снова."
    const val AUTH = "Служба не приняла ключ. Проверьте ключ в настройках."
    const val NO_KEY = "Не задан ключ службы. Откройте настройки и введите ключ."

    private val MODEL_HINTS = listOf(
        "unknown model", "model not found", "invalid model", "unsupported model", "no such model",
        "not a valid model", "does not exist", "no endpoints found",
    )
    private val IMAGE_HINTS = listOf("image input", "support image", "image_url", "images are not supported", "vision")

    /** Отказ из-за картинки (а не из-за модели вообще): служба пишет «image input not supported» и т. п. */
    fun isImageRejection(body: String): Boolean {
        val lower = (extractMessage(body) ?: body).lowercase()
        return IMAGE_HINTS.any { it in lower } && "image" in lower
    }

    /** Отказ из-за инструментов: «no endpoints found that support tool use», «function calling not supported». */
    fun isToolRejection(body: String): Boolean {
        val lower = (extractMessage(body) ?: body).lowercase()
        return "tool" in lower || "function" in lower
    }

    fun from(code: Int, body: String): AiException {
        val detail = extractMessage(body)
        val lower = (detail ?: body).lowercase()
        return when {
            code == 401 -> AiException(AiException.Kind.AUTH, AUTH, code)
            code == 403 -> AiException(
                AiException.Kind.AUTH,
                "Служба отказала в доступе. Проверьте ключ и выбранную модель в настройках.", code,
            )
            code == 402 -> AiException(
                AiException.Kind.BAD_REQUEST,
                "У службы нет средств на этот запрос. Выберите бесплатную модель в настройках.", code,
            )
            code == 429 -> AiException(
                AiException.Kind.RATE_LIMIT,
                if (RateLimitHint.isFreeDailyLimit(body)) DAILY_LIMIT else TOO_OFTEN, code,
            )
            code == 408 -> AiException(AiException.Kind.SERVER, "Служба долго не отвечает. Попробуйте ещё раз.", code)
            code == 413 -> AiException(
                AiException.Kind.BAD_REQUEST, "Фото слишком большое. Сфотографируйте ещё раз.", code,
            )
            code >= 500 -> AiException(
                AiException.Kind.SERVER,
                "Служба сейчас перегружена или недоступна. Попробуйте через минуту.", code,
            )
            IMAGE_HINTS.any { it in lower } && "image" in lower -> AiException(
                AiException.Kind.UNKNOWN_MODEL,
                "Эта модель не читает фото. Выберите для фото другую модель в настройках.", code,
            )
            code == 404 || MODEL_HINTS.any { it in lower } -> AiException(
                AiException.Kind.UNKNOWN_MODEL,
                "Служба не знает выбранную модель. Выберите другую в настройках.", code,
            )
            else -> AiException(
                AiException.Kind.BAD_REQUEST,
                "Служба не приняла запрос" + (detail?.let { ": " + snippet(it) } ?: " (код $code).") ,
                code,
            )
        }
    }

    /** error бывает объектом {message}, строкой или {error:{message}} / {message}. */
    private fun extractMessage(body: String): String? = runCatching {
        val root = lenientJson.parseToJsonElement(body).jsonObject
        val err = root["error"]
        ((err as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
            ?: (err as? JsonPrimitive)?.contentOrNull
            ?: (root["message"] as? JsonPrimitive)?.contentOrNull
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Короткая выжимка чужого текста: без разметки и переносов (его могут озвучить). */
    private fun snippet(text: String): String =
        text.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim()
            .let { if (it.length > 120) it.take(120).trimEnd() + "…" else it }
}
