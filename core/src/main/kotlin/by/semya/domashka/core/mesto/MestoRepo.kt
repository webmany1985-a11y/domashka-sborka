package by.semya.domashka.core.mesto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Ответ GitHub: код и тело. */
class GhReply(val code: Int, val body: String)

/** Один запрос к api.github.com. Подменяется в тестах. */
fun interface GhHttp {
    fun call(method: String, url: String, token: String, body: String?): GhReply
}

/**
 * Закрытый репозиторий семьи для места детей (сборка 34): `deti/<имя>.json` — последняя запись ребёнка;
 * история — в истории коммитов. Ключ — токен GitHub с доступом только к этому репозиторию (contents: write).
 * Формат ответов сверен 29.10.2026: файл — `{sha, content: base64 с переносами, encoding}`, папка — массив `{name, path, type}`.
 */
class MestoRepo(
    private val repo: String,
    private val token: String,
    private val http: GhHttp,
    private val api: String = "https://api.github.com",
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var lastSha: String? = null

    enum class Check { OK, BAD_TOKEN, NO_ACCESS, NETWORK }

    /** Есть ли доступ: 200 — да, 401 — ключ неверный или отозван, 403/404 — ключ не к этому репозиторию. */
    fun check(): Check = try {
        when (http.call("GET", "$api/repos/$repo", token, null).code) {
            200 -> Check.OK
            401 -> Check.BAD_TOKEN
            else -> Check.NO_ACCESS
        }
    } catch (e: java.io.IOException) {
        Check.NETWORK
    }

    /** Записать место ребёнка; true — записано. Чужой sha (409/422) — sha перечитывается и запись повторяется раз. */
    fun put(m: Mesto): Boolean {
        val url = fileUrl(MestoJson.path(m.name))
        repeat(2) { attempt ->
            val sha = lastSha ?: if (attempt == 0) currentSha(url) else null
            val body = buildJsonObject {
                put("message", "место: ${m.name}")
                put("content", java.util.Base64.getEncoder().encodeToString(MestoJson.encode(m).toByteArray(Charsets.UTF_8)))
                if (sha != null) put("sha", sha)
            }.toString()
            val r = http.call("PUT", url, token, body)
            if (r.code in 200..299) {
                lastSha = runCatching { ((json.parseToJsonElement(r.body) as JsonObject)["content"] as JsonObject)["sha"].str() }.getOrNull()
                return true
            }
            lastSha = null
            if (r.code != 409 && r.code != 422) return false
            lastSha = currentSha(url)
        }
        return false
    }

    /**
     * Записать текстовый файл [path] (сборка 57: общий дневник `dnevnik/…`); true — записано. Тот же порядок, что у
     * [put]: sha файла читается перед записью, при чужом sha (409/422) — перечитывается и запись повторяется раз.
     */
    fun putText(path: String, text: String, message: String): Boolean {
        val url = fileUrl(path)
        repeat(2) {
            val sha = currentSha(url)
            val body = buildJsonObject {
                put("message", message)
                put("content", java.util.Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8)))
                if (sha != null) put("sha", sha)
            }.toString()
            val r = http.call("PUT", url, token, body)
            if (r.code in 200..299) return true
            if (r.code != 409 && r.code != 422) return false
        }
        return false
    }

    /** Текст файла [path]; файла нет — null; сбой — IOException. */
    fun getText(path: String): String? {
        val r = http.call("GET", fileUrl(path), token, null)
        if (r.code == 404) return null
        if (r.code !in 200..299) throw java.io.IOException("GitHub ответил ${r.code}")
        return decodeContent(r.body)
    }

    /** Все дети из `deti/`. Папки ещё нет (никто не писал) — пусто. */
    fun readAll(): List<Mesto> {
        val r = http.call("GET", "$api/repos/$repo/contents/deti", token, null)
        if (r.code == 404) return emptyList()
        if (r.code !in 200..299) throw java.io.IOException("GitHub ответил ${r.code}")
        val files = (json.parseToJsonElement(r.body) as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            o["path"].str()?.takeIf { o["type"].str() == "file" && it.endsWith(".json") }
        }
        return files.mapNotNull { p ->
            val f = http.call("GET", fileUrl(p), token, null)
            if (f.code !in 200..299) null else MestoJson.decode(decodeContent(f.body))
        }
    }

    private fun currentSha(url: String): String? {
        val r = http.call("GET", url, token, null)
        if (r.code !in 200..299) return null
        return runCatching { (json.parseToJsonElement(r.body) as JsonObject)["sha"].str() }.getOrNull()
    }

    private fun fileUrl(path: String): String =
        "$api/repos/$repo/contents/" + path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    private fun kotlinx.serialization.json.JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull

    companion object {
        /** Содержимое файла из ответа GitHub: base64 с переносами строк. */
        fun decodeContent(body: String): String? = runCatching {
            val o = Json.parseToJsonElement(body) as JsonObject
            val b64 = (o["content"] as JsonPrimitive).content
            String(java.util.Base64.getMimeDecoder().decode(b64), Charsets.UTF_8)
        }.getOrNull()
    }
}
