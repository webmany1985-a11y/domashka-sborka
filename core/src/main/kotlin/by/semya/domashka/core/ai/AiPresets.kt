package by.semya.domashka.core.ai

/**
 * Наборы служб — по образцу JARVIS (prilozheniya/jarvis/.../core/cloud/CloudModels.kt,
 * CloudPresets). Названия моделей у каждой службы свои.
 *
 * По умолчанию — OpenRouter с бесплатными моделями (указание пользователя
 * 06.10.2026); с 21.10.2026 ограничение «только бесплатные» снято — выбрать можно
 * любую модель из полного перечня ([ModelCatalog]), по умолчанию остаются прежние. Модели с вводом изображений сверены координатором по
 * GET https://openrouter.ai/api/v1/models 06.10.2026 (input_modalities).
 *
 * У каждого набора две модели: [visionModel] читает фото страницы (качество
 * распознавания кириллицы важнее скорости), [chatModel] — отзыв, вопросы,
 * оценка ответа и беседа (отвечает вслух, важна скорость).
 *
 * Поддержку изображений у aiai.by из облака проверить нельзя (нет ключа).
 */
data class AiPreset(
    val title: String,
    val baseUrl: String,
    val protocol: AiProtocol,
    val visionModel: String,
    val chatModel: String,
    val models: List<String>,
)

object AiPresets {
    const val OPENROUTER_BASE_URL = "https://openrouter.ai/api/v1"
    const val AIAI_BASE_URL = "https://api.aiai.by/v1"
    const val ANTHROPIC_BASE_URL = "https://api.anthropic.com/v1"

    /** Распределитель OpenRouter: сам выбирает свободную бесплатную модель. Запасная. */
    const val OPENROUTER_FREE_ROUTER = "openrouter/free"

    val OPENROUTER = AiPreset(
        title = "OpenRouter",
        baseUrl = OPENROUTER_BASE_URL,
        protocol = AiProtocol.OPENAI_COMPATIBLE,
        visionModel = "google/gemma-4-31b-it:free",
        chatModel = "google/gemma-4-26b-a4b-it:free",
        models = listOf(
            "google/gemma-4-31b-it:free",
            "google/gemma-4-26b-a4b-it:free",
            OPENROUTER_FREE_ROUTER,
        ),
    )

    val AIAI = AiPreset(
        title = "aiai.by",
        baseUrl = AIAI_BASE_URL,
        protocol = AiProtocol.OPENAI_COMPATIBLE,
        visionModel = "claude-haiku-4.5",
        chatModel = "claude-haiku-4.5",
        models = listOf("claude-haiku-4.5", "claude-sonnet-4-20250514", "gpt-4o-mini"),
    )

    val ANTHROPIC = AiPreset(
        title = "Anthropic",
        baseUrl = ANTHROPIC_BASE_URL,
        protocol = AiProtocol.ANTHROPIC,
        visionModel = "claude-haiku-4-5",
        chatModel = "claude-haiku-4-5",
        models = listOf("claude-haiku-4-5", "claude-sonnet-5-5"),
    )

    /** OpenRouter первым — он по умолчанию. */
    val ALL = listOf(OPENROUTER, AIAI, ANTHROPIC)
    val DEFAULT = OPENROUTER

    fun byTitle(title: String?): AiPreset = ALL.firstOrNull { it.title == title } ?: DEFAULT

    fun isOpenRouter(baseUrl: String): Boolean = baseUrl.trim().trimEnd('/') == OPENROUTER_BASE_URL

    /** Бесплатная ли модель по имени (для пометки в перечне; выбор этим не ограничен). */
    fun isOpenRouterFree(model: String): Boolean =
        model.endsWith(":free") || model == OPENROUTER_FREE_ROUTER

    /** Быстрые варианты под полем модели: все модели набора, без отбора по цене. */
    fun visibleModels(@Suppress("UNUSED_PARAMETER") baseUrl: String, models: List<String>): List<String> = models
}
