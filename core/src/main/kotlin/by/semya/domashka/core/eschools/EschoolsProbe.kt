package by.semya.domashka.core.eschools

/**
 * Запись обмена с e-schools (задача 2026-10-22-domashka-ocenki): адреса запросов, которые делает сам сайт
 * diary.e-schools.by (их собирает окно сайта в приложении), повторяются с токеном ученика, а ответы —
 * в журнал без токенов и паролей. По ним настраиваются звонки, расписание уроков с кабинетами,
 * список предметов с преподавателями и итоговые отметки — те же данные, что на сайте.
 */
class EschoolsProbe(private val http: EschoolsHttp) {
    data class Captured(val url: String, val code: Int, val body: String)

    /** Только GET к программному интерфейсу дневника; повторы и адреса входа отбрасываются. */
    suspend fun replay(urls: Collection<String>, token: String): List<Captured> =
        urls.map { it.trim() }.filter(::isReplayable).filter(::isValidUrl).distinct().map { url ->
            try {
                val r = http.send(EschoolsRequest("GET", url, mapOf("Authorization" to token, "User-Agent" to UA)))
                Captured(url, r.code, r.body)
            } catch (e: EschoolsException) {
                Captured(url, -1, e.message.orEmpty())
            }
        }

    /** Итог разбора кода сайта: адреса интерфейса и сколько скриптов прочитано. */
    data class SiteScan(val paths: List<String>, val scripts: Int, val failed: Int)

    /**
     * Скачивает страницу сайта, её скрипты и подгружаемые части (до [maxScripts]) и выбирает из них адреса
     * программного интерфейса ([EschoolsSiteScan.apiPaths]). Скрипты сайта общедоступны — токен не нужен.
     */
    suspend fun scanSite(maxScripts: Int = 80): SiteScan {
        val page = get(EschoolsSiteScan.SITE) ?: return SiteScan(emptyList(), 0, 1)
        val queue = ArrayDeque(EschoolsSiteScan.scripts(page))
        val seen = HashSet<String>(queue)
        val paths = sortedSetOf<String>()
        var read = 0
        var failed = 0
        while (queue.isNotEmpty() && read + failed < maxScripts) {
            val url = queue.removeFirst()
            val js = get(url)
            if (js == null) { failed++; continue }
            read++
            // Разбор мегабайтных скриптов — тяжёлый: вызывать не из потока экрана (ANR 29.10.2026, 23:10 —
            // вызов шёл из обновления дневника; теперь [EschoolsSectionsCollector] уходит в фоновый поток сам)
            paths += EschoolsSiteScan.apiPaths(js)
            for (c in EschoolsSiteScan.chunks(js, url)) if (seen.add(c)) queue.addLast(c)
        }
        return SiteScan(paths.toList(), read, failed)
    }

    private suspend fun get(url: String): String? = try {
        val r = http.send(EschoolsRequest("GET", url, mapOf("User-Agent" to UA)))
        if (r.code in 200..299) r.body else null
    } catch (e: EschoolsException) {
        null
    }

    companion object {
        private const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Mobile Safari/537.36"

        /** Адрес программного интерфейса дневника, кроме входа и выхода. */
        fun isApi(url: String): Boolean {
            val u = url.trim().lowercase()
            return u.startsWith("https://diary.e-schools.by/api/")
        }

        /** Адрес разбирается как URI (без фигурных скобок, пробелов и т. п.) — иначе соединение отказывает. */
        fun isValidUrl(url: String): Boolean = try {
            java.net.URI(url).host != null
        } catch (e: java.net.URISyntaxException) {
            false
        }

        fun isReplayable(url: String): Boolean {
            if (!isApi(url)) return false
            val u = url.lowercase()
            return !u.contains("/auth/login") && !u.contains("/logout") && !u.contains("data_for_login")
        }
    }
}
