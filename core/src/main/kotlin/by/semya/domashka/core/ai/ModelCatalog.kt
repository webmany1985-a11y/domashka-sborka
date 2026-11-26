package by.semya.domashka.core.ai

import by.semya.domashka.core.io.AtomicFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Модель из перечня OpenRouter со сведениями, нужными для выбора.
 * Перенесено из JARVIS (core/cloud/ModelCatalog.kt), разбор — на kotlinx.serialization.
 */
@Serializable
data class ModelInfo(
    val id: String,
    val name: String,
    val free: Boolean,
    /** Доллары за 1 млн входных токенов; null — цена не названа или зависит от выбранной моделью-распределителем. */
    val promptPerMillion: Double? = null,
    /** Доллары за 1 млн выходных токенов; null — как выше. */
    val completionPerMillion: Double? = null,
    /** Принимает ли изображения (`architecture.input_modalities` содержит "image"); null — перечень не сказал. */
    val acceptsImages: Boolean? = null,
    /** Умеет ли инструменты (`supported_parameters` содержит "tools"); null — не сказал. */
    val supportsTools: Boolean? = null,
)

/** Перечень, загруженный в [loadedAtMs]. */
@Serializable
data class CatalogSnapshot(val loadedAtMs: Long, val models: List<ModelInfo>)

/** Разбор перечня моделей и поиск по нему — чистая логика без Android. */
object ModelCatalog {

    /** Сколько совпадений показывать: больше на телефоне не прочесть. */
    const val SEARCH_LIMIT = 40

    /** Пометка у модели, которая не принимает изображения. */
    const val NO_IMAGES_LABEL = "не видит картинки"

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Разбор ответа OpenRouter `GET /api/v1/models`.
     *
     * Цены там — строки с долларами за один токен; у моделей-распределителей
     * бывает «-1». Модели, которые не выдают текст (только картинки), пропускаются:
     * собеседниками они быть не могут. Записи без id пропускаются.
     * @return пусто, если тело не разобрать.
     */
    fun parseOpenRouter(body: String): List<ModelInfo> {
        val data = (runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject)
            ?.get("data") as? JsonArray ?: return emptyList()
        return data.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val id = obj.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null

            val arch = obj["architecture"] as? JsonObject
            val outputs = arch.strings("output_modalities")
            if (!outputs.isNullOrEmpty() && "text" !in outputs) return@mapNotNull null
            val inputs = arch.strings("input_modalities")

            val pricing = obj["pricing"] as? JsonObject
            val prompt = perMillion(pricing?.str("prompt"))
            val completion = perMillion(pricing?.str("completion"))
            val params = (obj["supported_parameters"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

            ModelInfo(
                id = id,
                name = obj.str("name")?.takeIf { it.isNotBlank() } ?: id,
                free = AiPresets.isOpenRouterFree(id) || (prompt == 0.0 && completion == 0.0),
                promptPerMillion = prompt,
                completionPerMillion = completion,
                acceptsImages = inputs?.let { "image" in it },
                supportsTools = params?.let { "tools" in it },
            )
        }.sortedBy { it.id }
    }

    private fun JsonObject?.str(key: String): String? = (this?.get(key) as? JsonPrimitive)?.contentOrNull

    private fun JsonObject?.strings(key: String): List<String>? =
        (this?.get(key) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

    private fun perMillion(perToken: String?): Double? {
        val value = perToken?.toBigDecimalOrNull() ?: return null
        if (value.signum() < 0) return null
        return value.multiply(BigDecimal(1_000_000)).toDouble()
    }

    /**
     * Поиск по названию и идентификатору, без учёта регистра. Слова запроса —
     * все обязаны встретиться (в любом порядке).
     */
    fun search(
        models: List<ModelInfo>,
        query: String,
        onlyFree: Boolean = false,
        limit: Int = SEARCH_LIMIT,
    ): List<ModelInfo> {
        val words = query.lowercase().split(' ', '\t').filter { it.isNotBlank() }
        return models.asSequence()
            .filter { !onlyFree || it.free }
            .filter { model ->
                val haystack = (model.id + " " + model.name).lowercase()
                words.all { it in haystack }
            }
            .take(limit)
            .toList()
    }

    /** Сколько всего моделей и сколько из них бесплатных. */
    fun counts(models: List<ModelInfo>): Pair<Int, Int> = models.size to models.count { it.free }

    /** Строка цены: «бесплатно» или «$1 / $5 за 1 млн токенов» (вход / выход). */
    fun priceLabel(model: ModelInfo): String = when {
        model.free -> "бесплатно"
        model.promptPerMillion == null || model.completionPerMillion == null -> "цена не указана"
        else -> "$${money(model.promptPerMillion)} / $${money(model.completionPerMillion)} за 1 млн токенов"
    }

    private fun money(value: Double): String {
        val rounded = BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP)
        if (rounded.signum() == 0 && value > 0) return "меньше 0,01"
        return rounded.stripTrailingZeros().toPlainString().replace('.', ',')
    }

    /** Нужна ли пометка «не видит картинки»: перечень ясно сказал, что изображений модель не принимает. */
    fun noImages(model: ModelInfo): Boolean = model.acceptsImages == false

    /** Модель из перечня по идентификатору. */
    fun find(models: List<ModelInfo>, id: String): ModelInfo? = models.firstOrNull { it.id == id.trim() }

    // Хранение на диске: загруженный раз перечень не грузится при каждом открытии

    fun toJson(snapshot: CatalogSnapshot): String = json.encodeToString(CatalogSnapshot.serializer(), snapshot)

    fun fromJson(text: String): CatalogSnapshot? =
        runCatching { json.decodeFromString(CatalogSnapshot.serializer(), text) }.getOrNull()
            ?.takeIf { it.models.isNotEmpty() }
}

/** Что нужно экрану настроек от перечня. */
interface ModelCatalogSource {
    /** Сохранённый на диске перечень без обращения к сети; null — ещё не загружался. */
    suspend fun cached(): CatalogSnapshot?

    /**
     * Перечень: с диска, если он есть и [force] = false; иначе из сети с записью на диск.
     * @throws AiException нет связи или служба не ответила.
     */
    suspend fun load(force: Boolean): CatalogSnapshot
}

/** Перечень OpenRouter: открытый `GET /models` (ключ не нужен), копия — в [file]. */
class OpenRouterModelCatalog(
    private val transport: AiTransport,
    private val file: File,
    private val baseUrl: String = AiPresets.OPENROUTER_BASE_URL,
    private val now: () -> Long = System::currentTimeMillis,
) : ModelCatalogSource {

    override suspend fun cached(): CatalogSnapshot? = withContext(Dispatchers.IO) {
        if (!file.isFile) null else runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.let(ModelCatalog::fromJson)
    }

    override suspend fun load(force: Boolean): CatalogSnapshot {
        if (!force) cached()?.let { return it }
        val reply = transport.getJson(baseUrl.trimEnd('/') + "/models", emptyMap())
        if (reply.code !in 200..299) {
            throw AiException(
                if (reply.code == 429) AiException.Kind.RATE_LIMIT else AiException.Kind.SERVER,
                "OpenRouter не отдал перечень моделей (код ${reply.code}). Попробуйте позже.",
                status = reply.code,
            )
        }
        val models = ModelCatalog.parseOpenRouter(reply.body)
        if (models.isEmpty()) {
            throw AiException(AiException.Kind.FORMAT, "Перечень моделей OpenRouter пришёл в непонятном виде.")
        }
        val snapshot = CatalogSnapshot(now(), models)
        // Не записалось — перечень всё равно показываем, просто в следующий раз загрузим снова
        withContext(Dispatchers.IO) {
            runCatching { AtomicFiles.writeText(file, ModelCatalog.toJson(snapshot)) }
        }
        return snapshot
    }
}
