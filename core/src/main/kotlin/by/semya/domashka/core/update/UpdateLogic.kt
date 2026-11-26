package by.semya.domashka.core.update

/**
 * Логика обновления приложения без Android: разбор списка выпусков GitHub,
 * выбор нужного, сравнение с установленной сборкой, тексты ошибок.
 *
 * Чистый Kotlin, чтобы проверять на реальных ответах GitHub обычными
 * тестами. Разбор JSON свой ([MiniJson]): `org.json` в тестах на JVM —
 * заглушка, а новую библиотеку ради этого подключать не стали.
 */
object UpdateLogic {

    /** Приставка тега выпусков «Домашки»; выпуски других приложений её не имеют. */
    const val TAG_PREFIX = "domashka-"

    /**
     * Ветка репозитория со свежей сборкой (сборка 62, 13.11.2026): выпуски создавал GitHub Actions, а он с 11.10.2026
     * не работает из-за оплаты. Облачная сессия выпуск создать не может, а ветку отправить может — в ветке лежат
     * [MANIFEST] и сам APK; телефон читает их через Contents API тем же токеном.
     */
    const val BRANCH = "vypusk-domashka"
    const val MANIFEST = "domashka.json"

    /**
     * Раздача без ключа GitHub (сборка 64): телефонам без ключа тоже нужно обновление кнопкой.
     * Адрес с неугадываемой частью задаётся при сборке и в исходниках не хранится.
     */
    /**
     * Адрес раздачи без ключа задаётся сборкой (секрет репозитория), в исходниках
     * не хранится: пусто — раздачи нет, обновление идёт через GitHub.
     */
    var publicBase: String = ""

    /** Выпуск с файлом сборки. */
    data class Release(
        val tag: String,
        /** Номер сборки — то же число, что versionCode. */
        val number: Int,
        val assetId: Long,
        val assetName: String,
        val assetSize: Long,
        /** Путь файла в ветке [BRANCH]; null — вложение выпуска [assetId]. */
        val path: String? = null,
        /** Прямой адрес без ключа ([PUBLIC_BASE]); важнее [path] и [assetId]. */
        val url: String? = null,
    )

    /** Итог сравнения с установленной сборкой. */
    sealed interface Decision {
        data class UpToDate(val installed: Int) : Decision
        data class Available(val release: Release) : Decision
    }

    /** Ошибка обновления, уже сформулированная для человека. */
    class UpdateException(message: String, cause: Throwable? = null) : Exception(message, cause)

    /** Номер из тега `domashka-<N>`; null — тег чужой или не по образцу. */
    fun tagNumber(tag: String): Int? {
        if (!tag.startsWith(TAG_PREFIX)) return null
        val digits = tag.removePrefix(TAG_PREFIX)
        if (digits.isEmpty() || digits.length > 9 || !digits.all { it in '0'..'9' }) return null
        return digits.toInt()
    }

    /**
     * Разбирает ответ `GET /repos/{repo}/releases` и оставляет выпуски «Домашки».
     *
     * Берётся вложение `domashka-<N>.apk` с тем же номером, что в теге; выпуск
     * без него (или черновик) в список не попадает. Ответ читается терпимо
     * к лишним полям.
     *
     * @throws UpdateException если ответ не JSON-массив
     */
    fun parseReleases(json: String): List<Release> {
        val root = try {
            MiniJson.parse(json)
        } catch (e: IllegalArgumentException) {
            throw UpdateException("Ответ GitHub не удалось разобрать", e)
        }
        val list = root as? List<*>
            ?: throw UpdateException("Ответ GitHub не похож на список выпусков")

        return list.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            if (obj["draft"] == true) return@mapNotNull null
            val tag = obj["tag_name"] as? String ?: return@mapNotNull null
            val number = tagNumber(tag) ?: return@mapNotNull null
            val assets = obj["assets"] as? List<*> ?: return@mapNotNull null
            val expected = "$TAG_PREFIX$number.apk"
            assets.firstNotNullOfOrNull { a ->
                val m = a as? Map<*, *> ?: return@firstNotNullOfOrNull null
                if (m["name"] != expected) return@firstNotNullOfOrNull null
                val id = (m["id"] as? Number)?.toLong() ?: return@firstNotNullOfOrNull null
                val size = (m["size"] as? Number)?.toLong() ?: 0L
                Release(tag, number, id, expected, size)
            }
        }
    }

    /**
     * Описание сборки в ветке: `{"nomer": 62, "fajl": "domashka-62.apk", "razmer": 11820427}`. Имя файла должно
     * совпадать с номером — иначе null (как и для выпусков: чужое или битое не ставится).
     */
    fun parseBranchManifest(json: String?): Release? {
        val obj = runCatching { MiniJson.parse(json ?: return null) }.getOrNull() as? Map<*, *> ?: return null
        val number = (obj["nomer"] as? Number)?.toInt()?.takeIf { it > 0 } ?: return null
        val name = obj["fajl"] as? String ?: return null
        if (name != "$TAG_PREFIX$number.apk") return null
        val size = (obj["razmer"] as? Number)?.toLong() ?: 0L
        return Release("$BRANCH/$name", number, -1L, name, size, path = name)
    }

    /** То же описание, но из раздачи без ключа: файл качается прямо по адресу. */
    fun parsePublicManifest(json: String?): Release? =
        parseBranchManifest(json)?.let { it.copy(tag = "public/${it.assetName}", path = null, url = "${publicBase}/${it.assetName}") }

    /** Выпуск с наибольшим номером; null — выпусков «Домашки» нет. */
    fun latest(releases: List<Release>): Release? = releases.maxByOrNull { it.number }

    fun decide(installed: Int, latest: Release): Decision =
        if (latest.number > installed) Decision.Available(latest) else Decision.UpToDate(installed)

    /** Ошибка HTTP-ответа GitHub, переведённая в текст для человека. */
    fun httpErrorText(code: Int): String = when (code) {
        401 -> "Токен GitHub неверен или просрочен. Создайте новый и вставьте в настройках."
        403, 404 -> "Нет доступа к репозиторию с выпусками. " +
                "Проверьте, что токен выдан на этот репозиторий с правом чтения содержимого."
        in 500..599 -> "GitHub временно не отвечает (код $code). Попробуйте позже."
        else -> "GitHub ответил неожиданно (код $code)."
    }

    const val NO_NETWORK = "Нет сети: не удалось связаться с GitHub. Проверьте интернет и повторите."
    const val NO_TOKEN = "Токен GitHub не задан. Вставьте его в настройках для родителя."
    const val NO_RELEASES = "В репозитории пока нет выпусков «Домашки»."

    /** Ход скачивания в процентах; 0, если размер неизвестен. */
    fun percent(done: Long, total: Long): Int =
        if (total <= 0) 0 else (done * 100 / total).toInt().coerceIn(0, 100)

    /**
     * Куда вести дальше при редиректе скачивания: только по https.
     * Заголовок доступа на новый адрес не передаётся.
     */
    fun redirectTarget(location: String?): String? =
        location?.trim()?.takeIf { it.startsWith("https://") }
}

/**
 * Минимальный разбор JSON: объекты, массивы, строки, числа, true/false/null.
 * Числа — Long или Double. Ошибка формата — IllegalArgumentException.
 */
object MiniJson {

    fun parse(text: String): Any? {
        val p = Parser(text)
        p.skipWs()
        val value = p.value()
        p.skipWs()
        require(p.atEnd()) { "Лишний текст после JSON в позиции ${p.pos}" }
        return value
    }

    private class Parser(val s: String) {
        var pos = 0

        fun atEnd() = pos >= s.length

        fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun peek(): Char {
            require(pos < s.length) { "Неожиданный конец JSON" }
            return s[pos]
        }

        fun value(): Any? {
            skipWs()
            return when (val c = peek()) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) num() else
                    throw IllegalArgumentException("Неожиданный символ '$c' в позиции $pos")
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            require(s.startsWith(word, pos)) { "Ожидалось $word в позиции $pos" }
            pos += word.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') { pos++; return map }
            while (true) {
                skipWs()
                require(peek() == '"') { "Ожидалось имя поля в позиции $pos" }
                val key = str()
                skipWs()
                require(peek() == ':') { "Ожидалось ':' в позиции $pos" }
                pos++
                map[key] = value()
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> { pos++; return map }
                    else -> throw IllegalArgumentException("Ожидалось ',' или '}' в позиции $pos")
                }
            }
        }

        private fun arr(): List<Any?> {
            pos++ // [
            val list = ArrayList<Any?>()
            skipWs()
            if (peek() == ']') { pos++; return list }
            while (true) {
                list.add(value())
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> { pos++; return list }
                    else -> throw IllegalArgumentException("Ожидалось ',' или ']' в позиции $pos")
                }
            }
        }

        private fun str(): String {
            pos++ // "
            val sb = StringBuilder()
            while (true) {
                val c = peek()
                pos++
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        val e = peek()
                        pos++
                        when (e) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                require(pos + 4 <= s.length) { "Обрезанная escape-последовательность" }
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Неизвестный escape '\\$e'")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun num(): Any {
            val start = pos
            if (peek() == '-') pos++
            while (pos < s.length && (s[pos].isDigit() || s[pos] in ".eE+-")) pos++
            val t = s.substring(start, pos)
            return t.toLongOrNull() ?: t.toDoubleOrNull()
            ?: throw IllegalArgumentException("Плохое число '$t'")
        }
    }
}
