package by.semya.domashka.core.ai

// Контракт задан координатором (задача 2026-10-06-domashka-v2); реализация —
// зона ii-integraciya, экран — interfeys.

/** Итог одной проверки. */
enum class ProbeCheck { OK, FAIL, NOT_CHECKED }

/** «Проверить модель» в настройках: что умеет связка служба + ключ + модель. */
data class ProbeResult(
    val keyAccepted: ProbeCheck,
    val modelKnown: ProbeCheck,
    val textWorks: ProbeCheck,
    val imageWorks: ProbeCheck,
    val toolsWork: ProbeCheck,
    /** Время ответа на текстовый запрос. */
    val latencyMs: Long? = null,
    /** Итог одной-двумя фразами по-русски для родителя. */
    val summary: String,
)

interface ModelProbe {
    /** Никогда не бросает: сбой — это результат с FAIL и пояснением. */
    suspend fun probe(config: AiConfig): ProbeResult
}
