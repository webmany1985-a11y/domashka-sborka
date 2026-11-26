package by.semya.domashka.core.ai

/** Образцы ответов служб из core/src/test/resources/ai. */
internal fun sample(name: String): String =
    object {}.javaClass.getResource("/ai/$name")?.readText() ?: error("нет образца $name")

internal fun cfg(
    protocol: AiProtocol = AiProtocol.OPENAI_COMPATIBLE,
    model: String = "m",
    key: String = "sk-test",
    baseUrl: String = if (protocol == AiProtocol.ANTHROPIC) AiPresets.ANTHROPIC_BASE_URL else AiPresets.OPENROUTER_BASE_URL,
) = AiConfig(protocol, baseUrl, key, model, 512)

/** Подставной транспорт: отдаёт ответы по очереди, запоминает запросы. */
internal class FakeTransport(private vararg val replies: Any) : AiTransport {
    class Call(val url: String, val headers: Map<String, String>, val body: String)

    val calls = mutableListOf<Call>()

    override suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpReply {
        calls += Call(url, headers, body)
        val r = replies[minOf(calls.size - 1, replies.lastIndex)]
        if (r is Throwable) throw r
        return r as HttpReply
    }

    override suspend fun getJson(url: String, headers: Map<String, String>): HttpReply =
        error("GET не ожидается в этом тесте: $url")
}

/**
 * Транспорт для проверки модели: ответы по адресу и способу. [routes] — функция
 * (метод, адрес, тело) -> HttpReply | Throwable; запросы запоминаются по порядку.
 */
internal class RoutedTransport(private val routes: (String, String, String) -> Any) : AiTransport {
    class Call(val method: String, val url: String, val headers: Map<String, String>, val body: String)

    val calls = mutableListOf<Call>()
    val posts get() = calls.filter { it.method == "POST" }
    val gets get() = calls.filter { it.method == "GET" }

    private fun answer(method: String, url: String, headers: Map<String, String>, body: String): HttpReply {
        calls += Call(method, url, headers, body)
        val r = routes(method, url, body)
        if (r is Throwable) throw r
        return r as HttpReply
    }

    override suspend fun postJson(url: String, headers: Map<String, String>, body: String) =
        answer("POST", url, headers, body)

    override suspend fun getJson(url: String, headers: Map<String, String>) =
        answer("GET", url, headers, "")
}
