package by.semya.domashka.storage

import android.util.Log
import by.semya.domashka.core.journal.JournalUploadLogic
import by.semya.domashka.ui.viewmodel.JournalUpload
import by.semya.domashka.update.AppUpdater
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/** Ответ GitHub: код и тело (для разбора причины). */
class HttpReply(val code: Int, val body: String)

/** Один PUT к GitHub. Подменяется в тестах. */
fun interface GithubPut {
    @Throws(IOException::class)
    fun put(url: String, token: String, body: ByteArray): HttpReply
}

/** Настоящая сеть: HttpURLConnection с тайм-аутами (как в JARVIS). */
object HttpGithubPut : GithubPut {
    override fun put(url: String, token: String, body: ByteArray): HttpReply {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.requestMethod = "PUT"
            conn.doOutput = true
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.setRequestProperty("User-Agent", "Domashka-Journal")
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            conn.setFixedLengthStreamingMode(body.size)
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = runCatching {
                stream?.use {
                    val bytes = it.readBytes()
                    String(bytes, 0, minOf(bytes.size, 64 * 1024), Charsets.UTF_8)
                }
            }.getOrNull().orEmpty()
            return HttpReply(code, text)
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * «Выгрузить в репозиторий»: журнал файлом `domashka/<дата-время>.txt` в
 * ветку `zhurnaly` (как JARVIS), тем же токеном GitHub, что для обновления.
 * Только по кнопке; сеть не на главном потоке, тайм-аут 15 с на соединение и
 * 60 с на ответ. Токен уходит только на api.github.com и в журнал не пишется.
 */
class JournalUploader(
    private val journal: JournalStore,
    private val token: () -> String?,
    private val http: GithubPut = HttpGithubPut,
    private val repo: String = AppUpdater.REPO,
    private val api: String = "https://api.github.com",
    private val clock: () -> Long = System::currentTimeMillis,
) : JournalUpload {
    private val running = Mutex()

    /** Итог для экрана: «Журнал выгружен…» или причина отказа. Не бросает. */
    override suspend fun upload(): String {
        if (!running.tryLock()) return "Выгрузка уже идёт"
        try {
            return withContext(Dispatchers.IO) { doUpload() }
        } finally {
            running.unlock()
        }
    }

    private suspend fun doUpload(): String {
        val secret = token()?.trim()
        if (secret.isNullOrEmpty()) return JournalUploadLogic.NO_TOKEN
        val text = try {
            if (journal.load().isEmpty()) return JournalUploadLogic.EMPTY
            journal.exportText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Журнал не прочитан для выгрузки", e)
            return "Не удалось прочитать журнал"
        }
        val path = JournalUploadLogic.fileName(clock())
        val url = JournalUploadLogic.contentsUrl(api, repo, path)
        val body = JournalUploadLogic.requestBody(JournalUploadLogic.commitMessage(), text.toByteArray(Charsets.UTF_8))
            .toByteArray(Charsets.UTF_8)
        val reply = try {
            http.put(url, secret, body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.w(TAG, "Выгрузка журнала: нет сети (${e::class.simpleName})")
            return JournalUploadLogic.NO_NETWORK
        } catch (e: Exception) {
            Log.w(TAG, "Выгрузка журнала: сбой (${e::class.simpleName})")
            return "Выгрузка не удалась: ${e::class.simpleName}"
        }
        return JournalUploadLogic.parseResponse(reply.code, reply.body, path).text
    }

    private companion object {
        const val TAG = "DomashkaJournalUp"
    }
}
