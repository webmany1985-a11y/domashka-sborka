package by.semya.domashka.core.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Qwen через сайт (задача 2026-10-29-domashka-novyj-vid, «Говорящая сфера»): запрос — системные правила и реплики
 * текстом, транспорт :app ([QWEN_ENDPOINT]) вписывает их в чат сайта и возвращает `{"text": ответ}`. Ключа нет:
 * вход — семейной почтой и паролем Qwen; не вошли — ответ 401. Фото страницы (указание пользователя 29.10.2026:
 * «всё на Qwen») — base64 в `images`, транспорт вставляет его в поле сайта, как вставку из буфера.
 */
object QwenWebCodec : AiProtocolCodec {
    const val QWEN_ENDPOINT = "qwen-web://chat"

    override fun endpoint(config: AiConfig): String = QWEN_ENDPOINT
    override fun headers(config: AiConfig): Map<String, String> = emptyMap()

    override fun buildRequest(config: AiConfig, system: String, messages: List<AiMessage>, tools: List<AiTool>): JsonObject =
        buildJsonObject {
            put("system", system)
            put("messages", buildJsonArray {
                for (m in messages) {
                    add(buildJsonObject {
                        put("role", if (m.role == AiMessage.Role.USER) "user" else "assistant")
                        put("text", m.parts.filterIsInstance<AiPart.Text>().joinToString("\n") { it.text })
                        val images = m.parts.filterIsInstance<AiPart.Image>()
                        if (images.isNotEmpty()) put("images", buildJsonArray {
                            for (i in images) add(buildJsonObject { put("mime", i.image.mimeType); put("data", i.image.base64()) })
                        })
                    })
                }
            })
        }

    override fun parseReply(body: String): String = runCatching {
        (QwenPrompt.json.parseToJsonElement(body).jsonObject["text"] as JsonPrimitive).contentOrNull
    }.getOrNull()?.trim()?.ifEmpty { null } ?: throw AiException(AiException.Kind.FORMAT, "Помощник не ответил. Попробуйте ещё раз.")

    override fun parseError(code: Int, body: String): AiException = when (code) {
        401 -> AiException(AiException.Kind.AUTH, "Нет входа в помощник" + body.trim().takeIf { it.isNotEmpty() && it.length < 40 }?.let { " ($it)" }.orEmpty() + ". Родителю: «Для родителя» → «Помощник» — войти паролем или кодом на почту.", code)
        else -> AiException(AiException.Kind.SERVER, "Помощник не ответил" + body.trim().takeIf { it.isNotEmpty() && it.length < 200 }?.let { ": $it" }.orEmpty() + ".", code)
    }
}

/**
 * Как запрос ложится в чат сайта. Сайт ведёт свою беседу, поэтому: продолжение той же беседы (прежние реплики и
 * ответ сайта совпали) — отправляется только новая реплика; иначе — новый чат и всё одним сообщением: правила,
 * прежние реплики, вопрос.
 */
object QwenPrompt {
    val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

    data class Turn(val user: Boolean, val text: String)
    /** Картинка для вставки в поле сайта: тип и base64. */
    data class Image(val mime: String, val data: String)
    data class Request(val system: String, val turns: List<Turn>, val images: List<Image> = emptyList())
    /** Что вписать в сайт; [newChat] — начать новый чат; [images] — вставить перед текстом. */
    data class Send(val text: String, val newChat: Boolean, val images: List<Image> = emptyList())

    fun parse(body: String): Request {
        val o = json.parseToJsonElement(body).jsonObject
        val system = (o["system"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val msgs = (o["messages"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { it.jsonObject }
        val turns = msgs.map { m ->
            Turn((m["role"] as? JsonPrimitive)?.contentOrNull == "user", (m["text"] as? JsonPrimitive)?.contentOrNull.orEmpty())
        }
        val images = msgs.flatMap { m ->
            (m["images"] as? kotlinx.serialization.json.JsonArray).orEmpty().map { i ->
                val io = i.jsonObject
                Image((io["mime"] as? JsonPrimitive)?.contentOrNull ?: "image/jpeg", (io["data"] as? JsonPrimitive)?.contentOrNull.orEmpty())
            }
        }
        return Request(system, turns, images)
    }

    /**
     * [previous] — реплики прошлого запроса вместе с ответом сайта (null — разговора не было или он устарел).
     */
    fun send(req: Request, previous: List<Turn>?): Send {
        // С фото — всегда новый чат: распознавание страницы не продолжает беседу
        if (req.images.isNotEmpty()) return Send(full(req), true, req.images)
        val last = req.turns.lastOrNull()?.takeIf { it.user } ?: return Send(full(req), true)
        val before = req.turns.dropLast(1)
        if (previous != null && previous.isNotEmpty() && before == previous) return Send(last.text, false)
        return Send(full(req), true)
    }

    /**
     * Беседа «Спросить» и сфера (правила начинаются с [Prompts.CHAT_PERSONA]) — в Qwen уходит только вопрос, без
     * правил и пересказа беседы: указание пользователя 29.10.2026 («удалим изначальное сообщение с инструкцией»).
     * Проверка заданий, отзыв о чтении, разбор дневника и фото — с правилами: без них ответ не разобрать.
     */
    private fun full(req: Request): String =
        if (req.system.trimStart().startsWith(Prompts.CHAT_PERSONA)) req.turns.lastOrNull()?.text?.trim().orEmpty() else withRules(req)

    private fun withRules(req: Request): String = buildString {
        append("Правила для тебя (выполняй их всю беседу):\n").append(req.system.trim()).append("\n\n")
        val before = req.turns.dropLast(1)
        if (before.isNotEmpty()) {
            append("Беседа до этого:\n")
            for (t in before) append(if (t.user) "Ученик: " else "Ты: ").append(t.text.trim()).append('\n')
            append('\n')
        }
        req.turns.lastOrNull()?.let { append(it.text.trim()) }
    }
}
