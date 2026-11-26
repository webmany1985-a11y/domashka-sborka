package by.semya.domashka.core.ai

/**
 * Сеть для :core. Реализация — в :app (`by.semya.domashka.cloud.HttpTransport`,
 * HttpURLConnection, как CloudClient в JARVIS); в тестах — подставной.
 * Так сборка тела и разбор ответа проверяются на JVM без сети.
 */
interface AiTransport {
    /**
     * POST JSON. Возвращает код и тело (тело ошибки — тоже).
     * @throws AiException с kind = NETWORK, если связи нет.
     */
    suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpReply

    /**
     * GET (список моделей, проверка ключа). Код и тело — как у [postJson].
     * @throws AiException с kind = NETWORK, если связи нет.
     */
    suspend fun getJson(url: String, headers: Map<String, String>): HttpReply
}

data class HttpReply(val code: Int, val body: String)
