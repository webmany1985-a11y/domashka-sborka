package by.semya.domashka.qwen

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * Qwen через сайт chat.qwen.ai (задача 2026-10-29-domashka-novyj-vid, «Говорящая сфера»; образец — JARVIS,
 * `prilozheniya/jarvis/.../core/QwenWeb.kt`): страница открыта в WebView без окна, вопрос вписывается в поле
 * сайта скриптом `assets/qwen_chat.js`, ответ читается со страницы. Вход — семейной почтой и паролем
 * ([login]): форма входа заполняется скриптом (сверено 29.10.2026: почта, «Войти с паролем», пароль, «Войти»).
 * Все вызовы — из любого потока; WebView живёт в главном.
 */
object QwenWeb {
    const val URL = "https://chat.qwen.ai/"
    const val LOGIN_URL = "https://chat.qwen.ai/auth?action=signin"
    private const val LOAD_WAIT_MS = 30_000L
    private const val REPLY_WAIT_MS = 90_000L
    private const val POLL_MS = 700L
    private const val LOGIN_POLLS = 3
    private const val PAGE_W = 720
    private const val PAGE_H = 1440

    sealed interface Result {
        data class Answer(val text: String) : Result
        data object NeedLogin : Result
        data class Failed(val reason: String) : Result
    }

    /** Запись в журнал «Домашки» (без пароля); ставит AppContainer. */
    var log: (String) -> Unit = {}

    /** Модель, мышление, поиск — выбранные родителем ({model, thinking, search}); ставит AppContainer. */
    var want: () -> JSONObject = { JSONObject() }

    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var script: String? = null
    @Volatile private var loaded = false

    /**
     * Задать вопрос; [newChat] — начать новый чат (сайт ведёт свою беседу); [images] — фото страницы (тип, base64),
     * вставляются в поле до текста.
     */
    suspend fun ask(context: Context, text: String, newChat: Boolean, images: List<Pair<String, String>> = emptyList()): Result = withContext(Dispatchers.Main) {
        val w = web ?: create(context.applicationContext)
        if (newChat) { loaded = false; w.loadUrl(URL) }
        if (images.isNotEmpty()) {
            val until = SystemClock.elapsedRealtime() + LOAD_WAIT_MS
            while (!loaded && SystemClock.elapsedRealtime() < until) delay(300)
            delay(2_000)
            script?.let { eval(w, it) }
            for ((mime, data) in images) {
                val r = attach(w, mime, data)
                if (r != null) return@withContext r
            }
        }
        suspendCancellableCoroutine { cont ->
            var done = false
            fun finish(r: Result) { if (!done) { done = true; if (cont.isActive) cont.resume(r) } }
            cont.invokeOnCancellation { done = true }
            send(w, text, SystemClock.elapsedRealtime() + LOAD_WAIT_MS, { done }, ::finish)
        }
    }

    /**
     * Вход почтой и паролем: страница входа → «Войти с паролем» → почта и пароль родным сеттером (поля под React)
     * → «Войти». Успех — ушли со страницы входа и есть поле вопроса. Неудача — текст ошибки со страницы.
     */
    suspend fun login(context: Context, email: String, password: String): String? = withContext(Dispatchers.Main) {
        val w = web ?: create(context.applicationContext)
        loaded = false
        w.loadUrl(LOGIN_URL)
        val until = SystemClock.elapsedRealtime() + LOAD_WAIT_MS
        while (!loaded && SystemClock.elapsedRealtime() < until) delay(300)
        delay(2_500)
        val filled = eval(w, LOGIN_JS.replace("__EMAIL__", JSONObject.quote(email)).replace("__PASSWORD__", JSONObject.quote(password)))
        log("Qwen: вход — ${filled ?: "нет ответа"}")
        if (filled == null || !filled.contains("sent")) return@withContext "Не нашлась форма входа на сайте Qwen."
        val deadline = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < deadline) {
            delay(1_000)
            val st = eval(w, "(function(){var t=document.querySelector('textarea');var err=[].slice.call(document.querySelectorAll('.ant-message,.ant-form-item-explain-error,[class*=error]')).map(function(e){return e.innerText.trim();}).filter(function(x){return x;}).join(' ');" +
                "return JSON.stringify({auth:location.href.indexOf('/auth')>=0,input:!!t,err:err});})()")
            val o = st?.let { runCatching { JSONObject(it) }.getOrNull() } ?: continue
            if (!o.optBoolean("auth") && o.optBoolean("input")) { loaded = false; w.loadUrl(URL); return@withContext null }
            val err = o.optString("err")
            if (err.isNotBlank()) return@withContext "Qwen не пустил: ${err.take(160)}"
        }
        "Вход в Qwen не завершился за 25 с. Проверьте почту и пароль."
    }

    /** Одно фото: вставка; не появилось за 8 с — через поле файла; ждём окончания загрузки до 45 с. null — готово. */
    private suspend fun attach(w: WebView, mime: String, data: String): Result? {
        for (how in listOf("paste", "input")) {
            val sent = eval(w, "window.__jq ? __jq.attach(${JSONObject.quote(data)}, ${JSONObject.quote(mime)}, '$how') : null")
            if (sent == null || !sent.contains("\"ok\":true")) { log("Qwen: фото не вставилось ($how): ${sent ?: "нет скрипта"}"); continue }
            val until = SystemClock.elapsedRealtime() + (if (how == "paste") 8_000 else 45_000)
            var seen = false
            var st: JSONObject? = null
            while (SystemClock.elapsedRealtime() < until) {
                delay(700)
                st = eval(w, "window.__jq ? __jq.attached() : null")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: continue
                if (st.optBoolean("login")) return Result.NeedLogin
                if (st.optInt("imgs") > 0) {
                    seen = true
                    if (!st.optBoolean("busy")) { delay(800); log("Qwen: фото загружено ($how)"); return null }
                    // загружается — ждём дольше, чем на «появиться»
                    if (how == "paste") continue
                }
            }
            log("Qwen: фото ($how) — ${st?.toString()?.take(300)}")
            if (seen) return null
        }
        return Result.Failed("фото не загрузилось на сайт Qwen")
    }

    /** Модели, которые предлагает сайт (список у выбора модели); пусто — не вышло. */
    suspend fun models(context: Context): List<String> = withContext(Dispatchers.Main) {
        val w = web ?: create(context.applicationContext)
        val until = SystemClock.elapsedRealtime() + LOAD_WAIT_MS
        while (!loaded && SystemClock.elapsedRealtime() < until) delay(300)
        delay(2_000)
        script?.let { eval(w, it) }
        eval(w, "window.__jq ? __jq.openModels() : false")
        delay(1_000)
        val r = eval(w, "window.__jq ? __jq.models() : '[]'") ?: "[]"
        runCatching { org.json.JSONArray(r).let { a -> List(a.length()) { a.getString(it) } } }.getOrDefault(emptyList())
            .also { log("Qwen: модели на сайте — $it") }
    }

    /** Вход сделан на видимой странице: невидимая открывается заново, уже с cookies входа. */
    fun reset() {
        main.post { web?.destroy(); web = null; loaded = false }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(context: Context): WebView {
        script = runCatching { context.assets.open("qwen_chat.js").bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
        val w = WebView(context)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.withoutAppHeader()
        w.settings.mediaPlaybackRequiresUserGesture = true
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.scheme != "https"

            override fun onPageFinished(view: WebView, url: String) {
                loaded = true
                if (!url.contains("/auth")) script?.let { view.evaluateJavascript(it, null) }
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.message().startsWith("[QWEN]")) log("Qwen: " + m.message().removePrefix("[QWEN] "))
                return true
            }
        }
        // Раскладка без окна: иначе у страницы нет размера и сайт не рисует поле ввода
        w.measure(View.MeasureSpec.makeMeasureSpec(PAGE_W, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(PAGE_H, View.MeasureSpec.EXACTLY))
        w.layout(0, 0, PAGE_W, PAGE_H)
        w.resumeTimers()
        w.loadUrl(URL)
        web = w
        return w
    }

    private fun send(w: WebView, q: String, until: Long, cancelled: () -> Boolean, finish: (Result) -> Unit) {
        if (cancelled()) return
        if (!loaded) {
            if (SystemClock.elapsedRealtime() > until) finish(Result.Failed("страница Qwen не загрузилась"))
            else main.postDelayed({ send(w, q, until, cancelled, finish) }, 500)
            return
        }
        script?.let { w.evaluateJavascript(it, null) }
        w.evaluateJavascript("window.__jq ? __jq.send(${JSONObject.quote(q)}, ${want()}) : null") { r ->
            if (cancelled()) return@evaluateJavascript
            val o = parse(r)
            when {
                o == null ->
                    if (SystemClock.elapsedRealtime() > until) finish(Result.Failed("страница Qwen не отвечает"))
                    else main.postDelayed({ send(w, q, until, cancelled, finish) }, 500)
                !o.optBoolean("ok") ->
                    if (o.optBoolean("login")) { log("Qwen: нет поля вопроса, нужен вход"); finish(Result.NeedLogin) }
                    else if (SystemClock.elapsedRealtime() > until) finish(Result.Failed("нет поля для вопроса"))
                    else main.postDelayed({ send(w, q, until, cancelled, finish) }, 1000)
                else -> main.postDelayed({ poll(w, SystemClock.elapsedRealtime() + REPLY_WAIT_MS, null, cancelled, finish) }, POLL_MS)
            }
        }
    }

    private fun poll(w: WebView, deadline: Long, last: String?, cancelled: () -> Boolean, finish: (Result) -> Unit, logins: Int = 0) {
        if (cancelled()) return
        w.evaluateJavascript("window.__jq ? __jq.poll() : null") { r ->
            if (cancelled()) return@evaluateJavascript
            val o = parse(r)
            val state = o?.optString("state").orEmpty()
            val text = o?.optString("text").orEmpty()
            val have = text.ifEmpty { last }
            when {
                // «Не вошли» — только если держится 3 опроса подряд (сборка 39: ложное «вход нужен» мешало ответу)
                state == "login" && logins + 1 >= LOGIN_POLLS -> {
                    log("Qwen: нужен вход — ${o?.optString("why")}; ответов на странице ${o?.optInt("replies")}")
                    finish(Result.NeedLogin)
                }
                state == "login" -> main.postDelayed({ poll(w, deadline, have, cancelled, finish, logins + 1) }, POLL_MS)
                state == "done" -> {
                    log("Qwen: ответ ${text.length} зн., ${o?.optString("how")}")
                    finish(Result.Answer(text))
                }
                SystemClock.elapsedRealtime() > deadline -> {
                    log("Qwen: нет ответа за ${REPLY_WAIT_MS / 1000} с — " + (r ?: "").take(300))
                    if (!have.isNullOrEmpty()) finish(Result.Answer(have)) else finish(Result.Failed("Qwen не ответил за ${REPLY_WAIT_MS / 1000} с"))
                }
                else -> {
                    // Ответа долго нет — что на странице, в журнал (через 20 и 60 с)
                    val waited = REPLY_WAIT_MS - (deadline - SystemClock.elapsedRealtime())
                    if (waited in 20_000L until 20_000L + POLL_MS || waited in 60_000L until 60_000L + POLL_MS) {
                        w.evaluateJavascript("window.__jq && __jq.dump ? __jq.dump() : 'нет скрипта'") { d -> log("Qwen: жду ответ ${waited / 1000} с — " + (d ?: "").take(900)) }
                    }
                    main.postDelayed({ poll(w, deadline, have, cancelled, finish) }, POLL_MS)
                }
            }
        }
    }

    private suspend fun eval(w: WebView, js: String): String? = suspendCancellableCoroutine { c ->
        w.evaluateJavascript(js) { r -> if (c.isActive) c.resume(r?.takeIf { it != "null" }?.let { runCatching { JSONTokener(it).nextValue() as? String }.getOrNull() ?: it }) }
    }

    private fun parse(r: String?): JSONObject? {
        if (r == null || r == "null") return null
        return runCatching { (JSONTokener(r).nextValue() as? String)?.let { JSONObject(it) } }.getOrNull()
    }

    /** Заполнить и отправить форму входа (поля под React — значение родным сеттером, затем событие input). */
    private const val LOGIN_JS = """(function(){
function btn(t){return [].slice.call(document.querySelectorAll('button')).filter(function(b){return (b.innerText||'').trim()===t;})[0];}
function setv(el,v){var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');d.set.call(el,v);el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}
var pw=document.querySelector('input[type=password]');
if(!pw){var b=btn('Войти с паролем')||btn('Sign in with password')||btn('Log in with password');if(b)b.click();}
var tries=0;(function step(){pw=document.querySelector('input[type=password]');
var em=[].slice.call(document.querySelectorAll('input')).filter(function(i){return i.type!=='password'&&i.type!=='file'&&i.type!=='hidden'&&i.type!=='checkbox';})[0];
if((!pw||!em)&&tries++<20){setTimeout(step,250);return;}
if(!pw||!em)return;setv(em,__EMAIL__);setv(pw,__PASSWORD__);
setTimeout(function(){var go=btn('Войти')||btn('Sign in')||btn('Log in');if(go)go.click();},400);})();
return 'sent';})()"""
}
