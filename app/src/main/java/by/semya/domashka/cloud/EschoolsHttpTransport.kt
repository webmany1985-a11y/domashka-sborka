package by.semya.domashka.cloud

import by.semya.domashka.core.eschools.EschoolsException
import by.semya.domashka.core.eschools.EschoolsHttp
import by.semya.domashka.core.eschools.EschoolsRequest
import by.semya.domashka.core.eschools.EschoolsResponse
import java.io.IOException
import java.net.HttpURLConnection
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.SSLException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Транспорт обмена со schools.by на HttpURLConnection: только https, без автоматических перенаправлений
 * (вход через РИОС идёт цепочкой 302 с куками на каждом шаге — их ведёт клиент), тайм-ауты, все заголовки
 * ответа (несколько Set-Cookie). Куки не хранит. Тело запроса и заголовки в сообщения об ошибках не попадают.
 */
class EschoolsHttpTransport(
    /**
     * Включён ли VPN. Сайты дневника за границей не открываются: на телефоне с VPN (28.10.2026) все запросы
     * к diary.e-schools.by и e-padruchnik.adu.by уходили в тайм-аут, а «попробуйте ещё раз» не помогало.
     */
    private val vpnActive: () -> Boolean = { false },
) : EschoolsHttp {

    override suspend fun send(request: EschoolsRequest): EschoolsResponse = withContext(Dispatchers.IO) {
        val url = try {
            URL(request.url)
        } catch (e: MalformedURLException) {
            throw EschoolsException(EschoolsException.Kind.SERVER, "Некорректный адрес запроса к schools.by.", e)
        }
        if (!url.protocol.equals("https", ignoreCase = true)) {
            throw EschoolsException(EschoolsException.Kind.SERVER, "Запрос по незащищённому адресу отклонён.")
        }
        try {
            val conn = (url.openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = request.method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                useCaches = false
                request.headers.forEach { (k, v) -> setRequestProperty(k, v) }
                if (request.body != null) doOutput = true
            }
            try {
                request.body?.let { b -> conn.outputStream.use { it.write(b.toByteArray(Charsets.UTF_8)) } }
                val code = conn.responseCode
                val headers = LinkedHashMap<String, List<String>>()
                // Ключ null — строка статуса
                conn.headerFields.forEach { (k, v) -> if (k != null) headers[k] = v.toList() }
                val stream = if (code < 400) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                EschoolsResponse(code, headers, text)
            } finally {
                conn.disconnect()
            }
        } catch (e: SocketTimeoutException) {
            throw EschoolsException(EschoolsException.Kind.NETWORK, viaVpn() ?: "schools.by не ответил вовремя. Попробуйте ещё раз.", e)
        } catch (e: SSLException) {
            // Часы телефона, MITM-прокси, корневой сертификат: «нет интернета» тут вводило бы в заблуждение
            throw EschoolsException(EschoolsException.Kind.NETWORK, viaVpn() ?: TLS_FAILED, e)
        } catch (e: IOException) {
            throw EschoolsException(EschoolsException.Kind.NETWORK, viaVpn() ?: NO_NETWORK, e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            // Недопустимый знак в адресе и прочие отказы HttpURLConnection вне IOException (запись обмена 22.10.2026
            // оборвалась «Не удалось записать ответы сайта») — сбой одного запроса, а не всей работы
            throw EschoolsException(EschoolsException.Kind.SERVER, "Запрос к schools.by не выполнен (${e.javaClass.simpleName}).", e)
        }
    }

    private fun viaVpn(): String? = VPN_BLOCKS.takeIf { runCatching(vpnActive).getOrDefault(false) }

    companion object {
        const val VPN_BLOCKS = "schools.by не отвечает: на телефоне включён VPN, а сайты дневника через зарубежный VPN " +
            "не открываются. Выключите VPN или исключите из него «Домашку» в настройках VPN."
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        const val TLS_FAILED = "Не удалось установить защищённое соединение со schools.by. Проверьте дату и время на телефоне, отключите VPN или прокси и попробуйте ещё раз."
        const val NO_NETWORK = "Нет связи со schools.by. Проверьте интернет и попробуйте ещё раз."
    }
}
