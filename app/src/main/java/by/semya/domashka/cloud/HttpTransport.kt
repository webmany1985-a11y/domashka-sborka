package by.semya.domashka.cloud

import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.AiTransport
import by.semya.domashka.core.ai.HttpReply
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Сеть на HttpURLConnection, как CloudClient в JARVIS: OkHttp ради одного
 * POST — лишний вес APK. Сборка тела и разбор ответа — в :core (кодеки).
 *
 * Зона ii-integraciya: тайм-ауты и тексты можно менять, сигнатуру — нет.
 */
class HttpTransport : AiTransport {

    override suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpReply =
        send("POST", url, headers, body)

    override suspend fun getJson(url: String, headers: Map<String, String>): HttpReply =
        send("GET", url, headers, null)

    private suspend fun send(method: String, url: String, headers: Map<String, String>, body: String?): HttpReply =
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = CONNECT_TIMEOUT_MS
                    // Распознавание страницы бесплатной моделью бывает долгим
                    readTimeout = READ_TIMEOUT_MS
                    doOutput = body != null
                    if (body != null) setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                try {
                    if (body != null) conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    HttpReply(code, text)
                } finally {
                    conn.disconnect()
                }
            } catch (e: IOException) {
                throw AiException(AiException.Kind.NETWORK, NO_NETWORK, cause = e)
            }
        }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 90_000
        const val NO_NETWORK = "Нет интернета. Проверьте подключение и попробуйте ещё раз."
    }
}
