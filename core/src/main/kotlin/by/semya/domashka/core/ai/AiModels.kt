package by.semya.domashka.core.ai

import by.semya.domashka.core.Language
import kotlinx.serialization.Serializable
import java.util.Base64

// Зона ii-integraciya. Контракт задан архитектором — менять сигнатуры
// только по согласованию с координатором: на них опираются ui и dannye.

/** Фото страницы учебника. Байты уже сжаты :app (JPEG), сюда — как есть. */
class PageImage(val bytes: ByteArray, val mimeType: String = "image/jpeg") {
    /** Для обоих протоколов изображение уходит строкой base64 без переносов. */
    fun base64(): String = Base64.getEncoder().encodeToString(bytes)
}

/**
 * Что модель увидела на странице: текст для чтения, вопросы (если есть) и
 * язык учебника, определённый по фото.
 */
@Serializable
data class PageContent(
    val text: String,
    val questions: List<String> = emptyList(),
    val language: Language = Language.RU,
)

/**
 * Оценка ответа ребёнка.
 * @param reply похвала (correct = true) либо подсказка, где искать в тексте,
 *   без готового ответа (correct = false). Произносится вслух.
 */
@Serializable
data class AnswerVerdict(
    val correct: Boolean,
    val reply: String,
)

/** Реплика беседы «Спросить». */
@Serializable
data class ChatTurn(val role: Role, val text: String) {
    enum class Role { CHILD, ASSISTANT }
}

/**
 * Текущее задание — подставляется в системный промпт беседы, чтобы помощник
 * узнавал просьбу «реши за меня» и наводил вопросом (критерий 8).
 */
@Serializable
data class TaskContext(
    val text: String = "",
    val questions: List<String> = emptyList(),
    val language: Language = Language.RU,
)

/** Протокол службы — как в JARVIS (CloudModels.kt). */
enum class AiProtocol {
    /** Chat Completions: OpenRouter (по умолчанию), aiai.by. Картинка — `image_url` с data:-URL. */
    OPENAI_COMPATIBLE,

    /** Messages API. Картинка — блок `image`, `source.type = base64`. */
    ANTHROPIC,

    /**
     * Сайт chat.qwen.ai в невидимом окне приложения — бесплатно, без ключа (решение 29.10.2026: всё, кроме
     * распознавания фото, на Qwen). Запрос уходит не по сети, а в окно ([QwenWebCodec], транспорт :app).
     */
    QWEN_WEB;

    companion object {
        fun from(value: String?): AiProtocol =
            entries.firstOrNull { it.name == value } ?: OPENAI_COMPATIBLE
    }
}

/** Всё для одного обращения к службе. Ключ сюда кладёт :app из SecureStore. */
data class AiConfig(
    val protocol: AiProtocol,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val maxTokens: Int = 1024,
) {
    override fun toString(): String =
        "AiConfig(protocol=$protocol, baseUrl=$baseUrl, model=$model, maxTokens=$maxTokens)"
}

/**
 * Отказ службы или сети, уже сформулированный для экрана (критерий 11).
 * Экран показывает [message] как есть; по [kind] решает, предлагать ли
 * «Повторить» (NETWORK, SERVER, RATE_LIMIT) или «Проверьте ключ» (AUTH).
 */
class AiException(
    val kind: Kind,
    message: String,
    val status: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Kind { NO_KEY, NETWORK, AUTH, RATE_LIMIT, UNKNOWN_MODEL, BAD_REQUEST, SERVER, FORMAT }
}

/** Какая операция обратилась к модели — для журнала расхода. */
enum class AiOperation { RECOGNIZE_PAGE, FEEDBACK, QUESTIONS, CHECK_ANSWER, CHAT, FIND_TASK, CHECK_ORAL, CHECK_NOTEBOOK, PARSE_DIARY, PARENT_ANSWER }

/**
 * Расход одного обращения (вход, выход, кэш). Токены, которые служба не
 * назвала, — 0. [cacheRead] — часть входа, взятая из кэша; [cacheWrite] —
 * записанная в кэш (только Anthropic).
 */
data class AiUsage(
    val operation: AiOperation,
    val model: String,
    val inputTokens: Int,
    val outputTokens: Int,
    val cacheRead: Int = 0,
    val cacheWrite: Int = 0,
)
