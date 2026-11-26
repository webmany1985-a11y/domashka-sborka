package by.semya.domashka.qwen

import android.content.Context
import by.semya.domashka.core.ai.AiTransport
import by.semya.domashka.core.ai.HttpReply
import by.semya.domashka.core.ai.QwenPrompt
import by.semya.domashka.core.ai.QwenWebCodec
import by.semya.domashka.core.settings.ChatSites
import by.semya.domashka.storage.SecureStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Транспорт помощника: обращения к [QwenWebCodec.QWEN_ENDPOINT] — в сайт Qwen ([QwenWeb]) или DeepSeek ([DeepSeekWeb]):
 * основная — из настроек, вторая — запасная ([ChatSites.order], сборка 50); остальное — в сеть ([fallback],
 * распознавание фото с ключом). С фото — только Qwen. Беседа на сайте продолжается, если запрос — её продолжение
 * ([QwenPrompt.send]), отвечал тот же сайт и прошло меньше [NEW_CHAT_PAUSE_MS]; иначе новый чат. Не вошли — вход
 * почтой и паролем из шифрованного хранилища и один повтор; не вышло — следующий сайт, а если и он не ответил — 401.
 */
class QwenTransport(
    private val context: Context,
    private val fallback: AiTransport,
    /** Основная модель и включена ли запасная — из настроек. */
    private val plan: () -> Pair<String, Boolean> = { ChatSites.QWEN to false },
) : AiTransport {
    private val lock = Mutex()
    private var previous: List<QwenPrompt.Turn>? = null
    private var previousSite: String? = null
    private var lastAt = 0L

    override suspend fun postJson(url: String, headers: Map<String, String>, body: String): HttpReply {
        if (url != QwenWebCodec.QWEN_ENDPOINT) return fallback.postJson(url, headers, body)
        return lock.withLock {
            val req = QwenPrompt.parse(body)
            val (main, spare) = plan()
            var login: String? = null
            var failure: String? = null
            for (site in ChatSites.order(main, spare, req.images.isNotEmpty())) {
                val fresh = System.currentTimeMillis() - lastAt < NEW_CHAT_PAUSE_MS && previousSite == site
                when (val r = ask(site, req, previous.takeIf { fresh })) {
                    is QwenWeb.Result.Answer -> {
                        // беседа с фото не продолжается текстом
                        previous = if (req.images.isEmpty()) req.turns + QwenPrompt.Turn(false, r.text) else null
                        previousSite = site
                        lastAt = System.currentTimeMillis()
                        return@withLock HttpReply(200, JSONObject().put("text", r.text).toString())
                    }
                    QwenWeb.Result.NeedLogin -> if (login == null) login = ChatSites.title(site)
                    is QwenWeb.Result.Failed -> {
                        QwenWeb.log("${ChatSites.title(site)}: сбой — ${r.reason}")
                        if (failure == null) failure = r.reason
                    }
                }
                QwenWeb.log("${ChatSites.title(site)} не ответил — спрашиваю следующего, если он включён")
            }
            previous = null
            previousSite = null
            if (login != null) HttpReply(401, login) else HttpReply(503, failure ?: "")
        }
    }

    /** Один сайт: вопрос; слетел вход — войти самому паролем и повторить новым чатом. */
    private suspend fun ask(site: String, req: QwenPrompt.Request, prev: List<QwenPrompt.Turn>?): QwenWeb.Result {
        val plan = QwenPrompt.send(req, prev)
        var r = askOnce(site, plan)
        if (r !is QwenWeb.Result.NeedLogin) return r
        val s = SecureStore.get(context)
        val email = if (site == ChatSites.DEEPSEEK) s.deepseekEmail else s.qwenEmail
        val pass = if (site == ChatSites.DEEPSEEK) s.deepseekPassword else s.qwenPassword
        val title = ChatSites.title(site)
        if (email.isNullOrBlank() || pass.isNullOrBlank()) {
            QwenWeb.log("$title: вход слетел, пароля нет — войти заново в «Помощнике»")
            return r
        }
        QwenWeb.log("$title: вход слетел — вхожу сам паролем")
        val err = if (site == ChatSites.DEEPSEEK) DeepSeekWeb.login(context, email, pass) else QwenWeb.login(context, email, pass)
        if (err != null) { QwenWeb.log("$title: $err"); return QwenWeb.Result.NeedLogin }
        // После входа — новый чат с полным запросом
        r = askOnce(site, QwenPrompt.send(req, null))
        return r
    }

    private suspend fun askOnce(site: String, p: QwenPrompt.Send): QwenWeb.Result =
        if (site == ChatSites.DEEPSEEK) DeepSeekWeb.ask(context, p.text, p.newChat)
        else QwenWeb.ask(context, p.text, p.newChat, p.images.map { it.mime to it.data })

    override suspend fun getJson(url: String, headers: Map<String, String>): HttpReply = fallback.getJson(url, headers)

    companion object {
        /** Пауза, после которой — новый чат (как история JARVIS). */
        const val NEW_CHAT_PAUSE_MS = 5 * 60_000L
    }
}
