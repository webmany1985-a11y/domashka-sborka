package by.semya.domashka.core.settings

import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiPresets
import by.semya.domashka.core.ai.AiProtocol

// Зона dannye. Секреты (ключ службы, токен GitHub) сюда НЕ входят —
// они в :app storage/SecureStore, в шифрованном хранилище.

/** Настройки, которые родитель меняет под ПИН (критерий 10). */
data class Settings(
    /** Имя по умолчанию — указание пользователя 06.10.2026. */
    val childName: String = "Иван",
    /**
     * Язык беседы «Спросить» без занятия. Язык занятия задаётся на каждое
     * занятие (PageContent.language / переключатель на экране чтения).
     */
    val defaultLanguage: Language = Language.RU,
    val serviceTitle: String = AiPresets.DEFAULT.title,
    val protocol: AiProtocol = AiPresets.DEFAULT.protocol,
    val baseUrl: String = AiPresets.DEFAULT.baseUrl,
    /** Модель для фото страницы (нужен ввод изображений). */
    val visionModel: String = AiPresets.DEFAULT.visionModel,
    /** Модель для отзыва, вопросов, оценки ответа и беседы. */
    val chatModel: String = AiPresets.DEFAULT.chatModel,
    /** Хэш ПИН-кода; null — ПИН ещё не задан (первый вход его задаёт). */
    val pinHash: String? = null,
    /** Голос синтеза (Voice.name) для русского; null — голос по умолчанию. */
    val voiceRu: String? = null,
    /** Голос синтеза для белорусского; null — голос по умолчанию. */
    val voiceBe: String? = null,
    /** Темп речи, 1.0 — обычный. Для ребёнка чуть медленнее. */
    val speechRate: Float = 0.9f,
    /** Высота голоса, 1.0 — обычная. */
    val speechPitch: Float = 1.0f,
    /** Адрес дома для кнопки «Домой» (маршрут в Яндекс Картах); пусто — не задан. Вписывает родитель. */
    val homeAddress: String = "",
    /**
     * Остановки, от которых строить маршрут домой, по одной в строке: «широта,долгота|название|stop__N»
     * («53.86,27.48|У школы|stop__10044948»); номер остановки Яндекса — для живого прибытия, может не быть.
     * Пусто — от места, где сейчас телефон. Название остановки Яндекс понимает неверно (29.10.2026) — только точка.
     */
    val startStop: String = "",
    /**
     * Автобусы, на которых ехать домой («323» или «323, 413»), — задаёт родитель (сборка 32). Задан — из вариантов
     * маршрута берётся тот, где он есть; пусто или его нет ни в одном варианте — маршрут, который предлагает Яндекс.
     */
    val preferredBuses: String = "",
    /** Отслеживание (сборка 34): "" — выключено, [MESTO_CHILD] — телефон ребёнка отправляет место, [MESTO_PARENT] — телефон родителя следит. */
    val mestoRole: String = "",
    /** Закрытый репозиторий семьи для места детей «владелец/имя». Ключ к нему — в шифрованном хранилище. */
    val mestoRepo: String = DEFAULT_MESTO_REPO,
    /** Чей это телефон (для телефона ребёнка); пусто — [childName]. */
    val mestoChild: String = "",
    /** Точка дома «широта,долгота» — для «дома / не дома»; пусто — не задана. */
    val homePoint: String = "",
    /** Через сколько минут после последнего урока тревожиться, если ребёнок не дома. */
    val afterLessonsMin: Int = 60,
    /** Телефон родителя: слежение приостановлено кнопкой в «Где дети» (сборка 38); роль остаётся, плитка — тоже. */
    val mestoPaused: Boolean = false,
    /**
     * Qwen (сборка 42, как в JARVIS): модель, мышление и поиск в сети, выбранные на сайте в «Помощнике»; ставятся
     * перед каждым вопросом. Пусто / null — как на сайте по умолчанию.
     */
    val qwenModel: String = "",
    val qwenThinking: String = "",
    val qwenSearch: Boolean? = null,
    /**
     * Кто ведёт помощника (сборка 50, как в JARVIS 248): [ChatSites.QWEN] или [ChatSites.DEEPSEEK]; вторая —
     * запасная, если [chatFallback]. Фото страницы разбирает только Qwen: DeepSeek на сайте с картинками не работает.
     */
    val chatMain: String = ChatSites.QWEN,
    val chatFallback: Boolean = true,
    /** DeepSeek: «DeepThink» (с рассуждением, дольше) и поиск в сети. */
    val deepseekThink: Boolean = false,
    val deepseekSearch: Boolean = false,
    /**
     * Лёгкий вид (сборка 50, для телефона Ивана): без 3D — неподвижное небо, плоская сфера, значки без вращения,
     * листание сдвигом. null — сам: на слабом телефоне включён.
     */
    val lightView: Boolean? = null,
    /** Норма скорости чтения 2 класса, слов в минуту, «40–50»: 1 и 2 полугодие; родитель может поправить. */
    val readingNormH1: String = "40–50",
    val readingNormH2: String = "50–60",
) {
    companion object {
        const val MESTO_CHILD = "child"
        const val MESTO_PARENT = "parent"
        const val DEFAULT_MESTO_REPO = "webmany1985-a11y/domashka-mesto"
    }
}

/** Сайты помощника и порядок обращения к ним (сборка 50). */
object ChatSites {
    const val QWEN = "qwen"
    const val DEEPSEEK = "deepseek"

    /**
     * Порядок: основная, затем — если [fallback] — вторая. С фото — только Qwen: DeepSeek на сайте картинки
     * не разбирает.
     */
    fun order(main: String, fallback: Boolean, hasImages: Boolean): List<String> {
        if (hasImages) return listOf(QWEN)
        val m = if (main == DEEPSEEK) DEEPSEEK else QWEN
        val other = if (m == QWEN) DEEPSEEK else QWEN
        return if (fallback) listOf(m, other) else listOf(m)
    }

    fun title(site: String): String = if (site == DEEPSEEK) "DeepSeek" else "Qwen"
}

/**
 * Маршрут домой общественным транспортом в Яндекс Картах (задача 2026-10-29-domashka-transport-i-geolokaciya):
 * откуда — где сейчас телефон, куда — [address]. Ссылка проверена на телефоне 29.10.2026: открывает приложение
 * Яндекс Карты (если стоит) с маршрутом «Моё местоположение → адрес», иначе — сайт. Пустой адрес — null.
 */
object HomeRoute {
    fun yandexUrl(address: String, from: Pair<Double, Double>? = null): String? {
        val a = address.trim().ifEmpty { return null }
        val start = from?.let { (lat, lon) -> String.format(java.util.Locale.ROOT, "%.6f%%2C%.6f", lat, lon) }.orEmpty()
        return "https://yandex.by/maps/?rtext=" + start + "~" + java.net.URLEncoder.encode(a, "UTF-8").replace("+", "%20") + "&rtt=mt"
    }

    /** Точка и название из [Settings.startStop]; не разобралось — null. */
    fun parseStop(value: String): Pair<Pair<Double, Double>, String>? {
        val (coords, name) = value.split('|').let { it[0] to it.getOrElse(1) { "" } }
        val parts = coords.split(',').map { it.trim().toDoubleOrNull() }
        val lat = parts.getOrNull(0) ?: return null
        val lon = parts.getOrNull(1) ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return (lat to lon) to name.trim()
    }

    fun formatStop(lat: Double, lon: Double, name: String): String =
        String.format(java.util.Locale.ROOT, "%.6f,%.6f|%s", lat, lon, name.replace('|', ' ').trim())

    /** Все остановки из [Settings.startStop] (сборка 31: несколько, «У школы», «У бабушки»); неразборчивые строки пропускаются. */
    fun parseStops(value: String): List<SavedStop> = value.lines().mapNotNull { line ->
        val (point, name) = parseStop(line) ?: return@mapNotNull null
        val id = line.split('|').getOrNull(2)?.trim()?.takeIf { STOP_ID.matches(it) }
        SavedStop(point.first, point.second, name, id)
    }

    fun formatStops(stops: List<SavedStop>): String = stops.joinToString("\n") { s ->
        formatStop(s.lat, s.lon, s.name.replace('\n', ' ')) + (s.stopId?.let { "|$it" } ?: "")
    }

    /**
     * Адрес карточки остановки в Яндексе: «…/stops/stop__10044948/?ll=27.4878,53.8584…» или «…/stops/1543325438/?ll=…»
     * (так открывается остановка из поиска, 29.10.2026) → номер и точка (ll — долгота, широта).
     */
    fun stopFromYandexUrl(url: String): Triple<String, Double, Double>? {
        val id = Regex("/stops/(stop__\\d+|\\d+)/").find(url)?.groupValues?.get(1) ?: return null
        val ll = Regex("[?&]ll=([-\\d.]+)(?:,|%2C)([-\\d.]+)", RegexOption.IGNORE_CASE).find(url) ?: return null
        val lon = ll.groupValues[1].toDoubleOrNull() ?: return null
        val lat = ll.groupValues[2].toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return Triple(id, lat, lon)
    }

    private val STOP_ID = Regex("stop__\\d+|\\d+")
}

/** Остановка, от которой ребёнок едет домой; [stopId] — номер остановки Яндекса («stop__10044948»), если выбрана на карте. */
data class SavedStop(val lat: Double, val lon: Double, val name: String, val stopId: String? = null)

/**
 * ПИН родителя: хэш с солью, сверка. Чистые функции (java.security / javax.crypto,
 * есть и на JVM, и в Android с API 26).
 *
 * PBKDF2-HMAC-SHA256, а не одиночный SHA-256: ПИН короткий (4–6 цифр), перебор
 * всех значений у одного SHA-256 занимает доли секунды, а PBKDF2 с десятками
 * тысяч итераций растягивает его (защита ограниченная — от ребёнка, не от
 * лаборатории). Соль у каждой установки своя ([newSalt]).
 */
object PinCheck {
    private const val ITERATIONS = 60_000
    private const val KEY_BITS = 256

    /** Случайная соль, шестнадцатеричной строкой. */
    fun newSalt(): String {
        val bytes = ByteArray(16)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.toHex()
    }

    fun hash(pin: String, salt: String): String {
        val spec = javax.crypto.spec.PBEKeySpec(pin.toCharArray(), salt.toByteArray(Charsets.UTF_8), ITERATIONS, KEY_BITS)
        try {
            val key = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec)
            return key.encoded.toHex()
        } finally {
            spec.clearPassword()
        }
    }

    /** Сравнение за постоянное время. */
    fun matches(pin: String, salt: String, hash: String): Boolean =
        java.security.MessageDigest.isEqual(
            hash(pin, salt).toByteArray(Charsets.UTF_8),
            hash.toByteArray(Charsets.UTF_8),
        )

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
