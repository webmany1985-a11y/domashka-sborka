package by.semya.domashka.core.journal

import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Выгрузка журнала в ветку `zhurnaly` репозитория с выпусками — как в JARVIS
 * (PUT /repos/{repo}/contents/{путь}), но каталог `domashka/`.
 * Чистая логика: имя файла, адрес, тело запроса, разбор ответа GitHub.
 */
object JournalUploadLogic {
    const val BRANCH = "zhurnaly"
    const val DIR = "domashka"

    const val NO_TOKEN = "Токен GitHub не задан. Вставьте его в «Для родителя → Настройки» (тот же, что для обновления)."
    const val NO_NETWORK = "Нет сети: журнал не выгружен. Попробуйте, когда будет интернет."
    const val EMPTY = "Журнал пуст — выгружать нечего."
    const val DONE = "Журнал выгружен в репозиторий"

    private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")

    private val json = Json { ignoreUnknownKeys = true }

    /** Путь в репозитории: `domashka/ГГГГ-ММ-ДД_ЧЧ-ММ-СС.txt`. */
    fun fileName(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "$DIR/${STAMP.format(Instant.ofEpochMilli(millis).atZone(zone))}.txt"

    /** Адрес PUT: каждая часть пути кодируется отдельно, косые черты остаются. */
    fun contentsUrl(api: String, repo: String, path: String): String =
        "$api/repos/$repo/contents/" +
            path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    /** Тело PUT: сообщение, содержимое в base64, ветка. Экранирование — сериализатором. */
    fun requestBody(message: String, content: ByteArray): String =
        buildJsonObject {
            put("message", message)
            put("content", Base64.getEncoder().encodeToString(content))
            put("branch", BRANCH)
        }.toString()

    fun commitMessage(): String = "Журнал Домашки"

    /** Итог выгрузки для экрана: [ok] — записано; [text] — что показать. */
    data class Outcome(val ok: Boolean, val text: String)

    /**
     * Ответ GitHub на PUT. [body] — тело ответа (может быть пустым):
     * из него берётся `message`, чтобы отличить нехватку прав от
     * отсутствия ветки и от лимита запросов.
     */
    fun parseResponse(code: Int, body: String, path: String? = null): Outcome {
        val message = githubMessage(body)
        return when (code) {
            200, 201 -> Outcome(true, if (path != null) "$DONE: $path" else DONE)
            401 -> Outcome(false, "Токен GitHub неверен или просрочен. Создайте новый и вставьте в настройках.")
            403 -> if (message?.contains("rate limit", ignoreCase = true) == true) {
                Outcome(false, "GitHub временно ограничил число запросов. Попробуйте через несколько минут.")
            } else {
                Outcome(false, "Токену не хватает права записи: разрешите токену запись — Contents: Read and write.")
            }
            404 -> if (message?.contains("branch", ignoreCase = true) == true) {
                Outcome(false, "В репозитории нет ветки $BRANCH — создайте её (команде разработки).")
            } else {
                Outcome(false, "Токену не хватает права записи (Contents: Read and write) либо нет доступа к репозиторию.")
            }
            409, 422 -> if (message?.contains("sha", ignoreCase = true) == true) {
                Outcome(false, "Файл с таким именем уже есть в репозитории. Нажмите ещё раз через секунду.")
            } else Outcome(
                false,
                "GitHub отказал в записи (код $code" + (message?.let { ": $it" } ?: "") + "). Проверьте, что ветка $BRANCH существует.",
            )
            in 500..599 -> Outcome(false, "GitHub временно не отвечает (код $code). Попробуйте позже.")
            else -> Outcome(false, "GitHub ответил неожиданно (код $code).")
        }
    }

    /** Поле `message` ответа GitHub; null — тело не JSON или поля нет. */
    fun githubMessage(body: String): String? = try {
        val obj: JsonObject = json.parseToJsonElement(body).jsonObject
        (obj["message"] as? JsonPrimitive)?.contentOrNull
    } catch (e: Exception) {
        null
    }
}
