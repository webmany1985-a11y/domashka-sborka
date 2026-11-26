package by.semya.domashka.storage

import by.semya.domashka.core.catalog.TextbookSourceException
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Ответ сервера не 200: 5xx и 429 повторяются, остальное — отказ портала. */
class PortalHttpException(val code: Int) : IOException("Портал ответил кодом $code")

/** Что пришло при скачивании файла. */
class PortalDownload(val fileName: String?, val bytes: Long)

/**
 * Обмен с порталом e-padruchnik.adu.by по HTTP: сессия в cookie, форма списка,
 * скачивание файла потоком. Блокирующий — зовётся из фонового потока; подменяется в тестах.
 */
interface PortalTransport {
    /** Новая сессия: GET главной страницы, cookie запоминаются. */
    fun openSession()

    /** POST формы списка (application/x-www-form-urlencoded) → HTML ответа. */
    fun postForm(fields: List<Pair<String, String>>): String

    /**
     * POST multipart `id`, `getbook=` → тело ответа потоком в [target] (в память не целиком).
     * [onProgress]: получено байт и всего (null — размер неизвестен).
     * @throws TextbookSourceException файл крупнее [maxBytes]
     */
    fun download(id: String, target: File, maxBytes: Long, onProgress: (bytes: Long, total: Long?) -> Unit): PortalDownload

    /**
     * POST multipart `id`, `showbook=` на getbookurl.php → тело ответа (строка со ссылкой, разбор —
     * core [by.semya.domashka.core.catalog.DirectLink]).
     */
    fun bookUrl(id: String): String = throw TextbookSourceException("Прямая ссылка на учебник не поддерживается")

    /** Оборвать идущие запросы (из другого потока): отмена экрана не ждёт тайм-аута чтения. */
    fun cancel() {}
}

/** HttpURLConnection, как cloud/HttpTransport: OkHttp ради нескольких запросов — лишний вес APK. Только HTTPS. */
class HttpPortalTransport(
    private val baseUrl: String = BASE_URL,
    /** false — только для теста на локальном сервере. */
    private val requireHttps: Boolean = true,
) : PortalTransport {
    /** Поиск и скачивание идут из разных потоков: доступ к cookie — под замком на самой карте. */
    private val cookies = LinkedHashMap<String, String>()
    private val active = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<HttpURLConnection, Boolean>())

    override fun cancel() {
        for (c in active.toList()) runCatching { c.disconnect() }
    }

    override fun openSession() {
        synchronized(cookies) { cookies.clear() }
        val conn = connect("GET")
        try {
            val code = conn.responseCode
            remember(conn)
            if (code !in 200..299) throw PortalHttpException(code)
            conn.inputStream.use { it.skip(Long.MAX_VALUE) } // тело не нужно, но соединение дочитывается
        } finally {
            active.remove(conn)
            conn.disconnect()
        }
    }

    override fun postForm(fields: List<Pair<String, String>>): String {
        val body = fields.joinToString("&") { (k, v) -> enc(k) + "=" + enc(v) }.toByteArray(Charsets.UTF_8)
        val conn = connect("POST")
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            remember(conn)
            if (code !in 200..299) throw PortalHttpException(code)
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }.removePrefix("﻿")
        } finally {
            active.remove(conn)
            conn.disconnect()
        }
    }

    override fun bookUrl(id: String): String {
        val boundary = "----domashka" + UUID.randomUUID().toString().replace("-", "")
        val body = buildString {
            append("--$boundary\r\nContent-Disposition: form-data; name=\"id\"\r\n\r\n$id\r\n")
            append("--$boundary\r\nContent-Disposition: form-data; name=\"showbook\"\r\n\r\n\r\n")
            append("--$boundary--\r\n")
        }.toByteArray(Charsets.UTF_8)
        val conn = connect("POST", BOOK_URL_PATH)
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            remember(conn)
            if (code !in 200..299) throw PortalHttpException(code)
            // ответ — одна короткая строка; читаем с запасом, но не бесконечно
            val out = java.io.ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buf = ByteArray(1024)
                while (out.size() < MAX_URL_RESPONSE) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
            return out.toString(Charsets.UTF_8.name())
        } finally {
            active.remove(conn)
            conn.disconnect()
        }
    }

    override fun download(id: String, target: File, maxBytes: Long, onProgress: (Long, Long?) -> Unit): PortalDownload {
        val boundary = "----domashka" + UUID.randomUUID().toString().replace("-", "")
        val body = buildString {
            append("--$boundary\r\nContent-Disposition: form-data; name=\"id\"\r\n\r\n$id\r\n")
            append("--$boundary\r\nContent-Disposition: form-data; name=\"getbook\"\r\n\r\n\r\n")
            append("--$boundary--\r\n")
        }.toByteArray(Charsets.UTF_8)
        val conn = connect("POST")
        try {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            remember(conn)
            if (code !in 200..299) throw PortalHttpException(code)
            val total = conn.contentLengthLong.takeIf { it >= 0 }
            // размер известен по заголовку — отказ до скачивания тела, трафик не тратится
            if (total != null && total > maxBytes) throw tooBig(maxBytes, total)
            var received = 0L
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    onProgress(0, total)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        received += n
                        if (received > maxBytes) throw tooBig(maxBytes)
                        out.write(buf, 0, n)
                        onProgress(received, total)
                    }
                }
            }
            // оборванный ответ с известной длиной — обрыв связи, а не маленький файл
            if (total != null && received < total) throw IOException("Ответ оборван: получено $received из $total байт")
            return PortalDownload(by.semya.domashka.core.catalog.ContentDisposition.fileName(conn.getHeaderField("Content-Disposition")), received)
        } finally {
            active.remove(conn)
            conn.disconnect()
        }
    }

    private fun tooBig(maxBytes: Long, size: Long? = null) = TextbookSourceException(
        if (size != null) {
            "Учебник слишком большой: ${(size + 1_048_575) / 1_048_576} МБ, на телефоне такой PDF не откроется " +
                "(предел ${maxBytes / 1_048_576} МБ). Его можно читать на сайте e-padruchnik.adu.by"
        } else {
            "Учебник слишком большой для скачивания (больше ${maxBytes / 1_048_576} МБ)"
        },
    )

    private fun connect(method: String, path: String = ""): HttpURLConnection {
        if (requireHttps && !baseUrl.startsWith("https://")) throw TextbookSourceException("Портал открывается только по защищённому соединению")
        val conn = URL(baseUrl + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = READ_TIMEOUT_MS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "Domashka (Android)")
        conn.setRequestProperty("Accept-Language", "ru")
        val cookie = synchronized(cookies) { cookies.entries.joinToString("; ") { "${it.key}=${it.value}" } }
        if (cookie.isNotEmpty()) conn.setRequestProperty("Cookie", cookie)
        active.add(conn)
        return conn
    }

    private fun remember(conn: HttpURLConnection) {
        val headers = conn.headerFields ?: return
        for ((name, values) in headers) {
            if (name == null || !name.equals("Set-Cookie", ignoreCase = true)) continue
            for (v in values) {
                val pair = v.substringBefore(';')
                val k = pair.substringBefore('=').trim()
                if (k.isNotEmpty() && '=' in pair) synchronized(cookies) { cookies[k] = pair.substringAfter('=').trim() }
            }
        }
    }

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    companion object {
        const val BASE_URL = "https://e-padruchnik.adu.by/"
        private const val BOOK_URL_PATH = "getbookurl.php"
        private const val MAX_URL_RESPONSE = 8 * 1024
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 60_000
    }
}
