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
 * DeepSeek через сайт chat.deepseek.com (сборка 50, как в JARVIS 248 и JARVIS Auto): страница в WebView без окна,
 * вопрос вписывается скриптом `assets/deepseek_chat.js`, ответ читается со страницы. Вход — почтой и паролем
 * ([login]); код с почты или «я не робот» — вход вручную на видимой странице. Фото не принимает: их разбирает Qwen.
 * WebView создаётся только при первом вопросе к DeepSeek — без него памяти не тратит.
 */
object DeepSeekWeb {
    const val URL = "https://chat.deepseek.com/"
    const val LOGIN_URL = "https://chat.deepseek.com/sign_in"
    private const val LOAD_WAIT_MS = 30_000L
    private const val REPLY_WAIT_MS = 90_000L
    private const val POLL_MS = 700L
    private const val LOGIN_POLLS = 3
    private const val PAGE_W = 720
    private const val PAGE_H = 1440

    /** DeepThink и поиск — выбранные родителем ({thinking, search}); ставит AppContainer. */
    var want: () -> JSONObject = { JSONObject() }

    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var script: String? = null
    @Volatile private var loaded = false

    private fun log(line: String) = QwenWeb.log(line)

    /** Задать вопрос; [newChat] — начать новый чат. */
    suspend fun ask(context: Context, text: String, newChat: Boolean): QwenWeb.Result = withContext(Dispatchers.Main) {
        val w = web ?: create(context.applicationContext)
        if (newChat) { loaded = false; w.loadUrl(URL) }
        suspendCancellableCoroutine { cont ->
            var done = false
            fun finish(r: QwenWeb.Result) { if (!done) { done = true; if (cont.isActive) cont.resume(r) } }
            cont.invokeOnCancellation { done = true }
            send(w, text, SystemClock.elapsedRealtime() + LOAD_WAIT_MS, { done }, ::finish)
        }
    }

    /**
     * Вход почтой и паролем: страница входа → «Пароль» (если сайт открыл вход по коду) → почта и пароль родным
     * сеттером, флажок согласия → «Войти». Успех — нет поля пароля и есть поле вопроса. null — вошли.
     */
    suspend fun login(context: Context, email: String, password: String): String? = withContext(Dispatchers.Main) {
        val w = web ?: create(context.applicationContext)
        loaded = false
        w.loadUrl(LOGIN_URL)
        val until = SystemClock.elapsedRealtime() + LOAD_WAIT_MS
        while (!loaded && SystemClock.elapsedRealtime() < until) delay(300)
        delay(2_500)
        val filled = eval(w, LOGIN_JS.replace("__EMAIL__", JSONObject.quote(email)).replace("__PASSWORD__", JSONObject.quote(password)))
        log("DeepSeek: вход — ${filled ?: "нет ответа"}")
        if (filled == null || !filled.contains("sent")) return@withContext "Не нашлась форма входа на сайте DeepSeek."
        val deadline = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < deadline) {
            delay(1_000)
            val o = eval(w, LOGIN_CHECK)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: continue
            if (o.optBoolean("input") && !o.optBoolean("form")) { loaded = false; w.loadUrl(URL); return@withContext null }
            val err = o.optString("err")
            if (err.isNotBlank()) return@withContext "DeepSeek не пустил: ${err.take(160)}"
        }
        "Вход в DeepSeek не завершился за 25 с. Если сайт прислал код на почту — войдите на странице DeepSeek."
    }

    /** Вход сделан на видимой странице: невидимая открывается заново, уже с cookies входа. */
    fun reset() {
        main.post { web?.destroy(); web = null; loaded = false }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(context: Context): WebView {
        script = runCatching { context.assets.open("deepseek_chat.js").bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull()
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
                if (!url.contains("sign_in")) script?.let { view.evaluateJavascript(it, null) }
                CookieManager.getInstance().flush()
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                if (m.message().startsWith("[DEEPSEEK]")) log("DeepSeek: " + m.message().removePrefix("[DEEPSEEK] ").take(400))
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

    private fun send(w: WebView, q: String, until: Long, cancelled: () -> Boolean, finish: (QwenWeb.Result) -> Unit) {
        if (cancelled()) return
        if (!loaded) {
            if (SystemClock.elapsedRealtime() > until) finish(QwenWeb.Result.Failed("страница DeepSeek не загрузилась"))
            else main.postDelayed({ send(w, q, until, cancelled, finish) }, 500)
            return
        }
        script?.let { w.evaluateJavascript(it, null) }
        w.evaluateJavascript("window.__jds ? __jds.send(${JSONObject.quote(q)}, ${want()}) : null") { r ->
            if (cancelled()) return@evaluateJavascript
            val o = parse(r)
            when {
                o == null ->
                    if (SystemClock.elapsedRealtime() > until) finish(QwenWeb.Result.Failed("страница DeepSeek не отвечает"))
                    else main.postDelayed({ send(w, q, until, cancelled, finish) }, 500)
                !o.optBoolean("ok") ->
                    if (o.optBoolean("login")) { log("DeepSeek: нет поля вопроса, нужен вход"); finish(QwenWeb.Result.NeedLogin) }
                    else if (SystemClock.elapsedRealtime() > until) finish(QwenWeb.Result.Failed("нет поля для вопроса"))
                    else main.postDelayed({ send(w, q, until, cancelled, finish) }, 1000)
                else -> main.postDelayed({ poll(w, SystemClock.elapsedRealtime() + REPLY_WAIT_MS, null, cancelled, finish) }, POLL_MS)
            }
        }
    }

    private fun poll(w: WebView, deadline: Long, last: String?, cancelled: () -> Boolean, finish: (QwenWeb.Result) -> Unit, logins: Int = 0) {
        if (cancelled()) return
        w.evaluateJavascript("window.__jds ? __jds.poll() : null") { r ->
            if (cancelled()) return@evaluateJavascript
            val o = parse(r)
            val state = o?.optString("state").orEmpty()
            val text = o?.optString("text").orEmpty()
            val have = text.ifEmpty { last }
            when {
                state == "login" && logins + 1 >= LOGIN_POLLS -> { log("DeepSeek: нужен вход"); finish(QwenWeb.Result.NeedLogin) }
                state == "login" -> main.postDelayed({ poll(w, deadline, have, cancelled, finish, logins + 1) }, POLL_MS)
                state == "done" -> {
                    log("DeepSeek: ответ ${text.length} зн., ${o?.optString("how")}")
                    finish(QwenWeb.Result.Answer(text))
                }
                SystemClock.elapsedRealtime() > deadline -> {
                    log("DeepSeek: нет ответа за ${REPLY_WAIT_MS / 1000} с — " + (r ?: "").take(300))
                    if (!have.isNullOrEmpty()) finish(QwenWeb.Result.Answer(have)) else finish(QwenWeb.Result.Failed("DeepSeek не ответил за ${REPLY_WAIT_MS / 1000} с"))
                }
                else -> main.postDelayed({ poll(w, deadline, have, cancelled, finish) }, POLL_MS)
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

    /** Вошли ли: есть поле вопроса и нет поля пароля; err — ошибка со страницы, «я не робот» — тоже ошибка. */
    private const val LOGIN_CHECK = """(function(){
function vis(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0;}
var ta=[].slice.call(document.querySelectorAll('textarea')).filter(vis)[0];
var pw=[].slice.call(document.querySelectorAll('input[type=password]')).filter(vis)[0];
var body=(document.body&&document.body.innerText)||'';
var robot=/confirm you are human|Human Verification|я не робот|captcha/i.test(body+document.title);
var err=[].slice.call(document.querySelectorAll('[class*=error],[class*=Error],[role=alert]')).filter(vis).map(function(e){return (e.innerText||'').trim();}).filter(function(x){return x&&x.length<200;}).join(' ');
if(robot)err='сайт просит подтвердить, что вы не робот';
return JSON.stringify({input:!!ta,form:!!pw,err:err});})()"""

    /** Заполнить и отправить форму входа DeepSeek (как в JARVIS: поля под React, флажки согласия, кнопка по подписи). */
    private const val LOGIN_JS = """(function(){
function vis(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0;}
function byText(re){return [].slice.call(document.querySelectorAll('button,[role=button],a,div,span')).filter(function(b){return vis(b)&&re.test((b.innerText||'').trim());}).sort(function(a,b){return (a.innerText||'').length-(b.innerText||'').length;})[0];}
function setv(el,v){var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');d.set.call(el,v);el.dispatchEvent(new Event('input',{bubbles:true}));el.dispatchEvent(new Event('change',{bubbles:true}));}
var pw=[].slice.call(document.querySelectorAll('input[type=password]')).filter(vis)[0];
if(!pw){var sw=byText(/^(Пароль|Вход по паролю|Password|Password login|密码登录)$/i);if(sw)sw.click();}
var tries=0;(function step(){pw=[].slice.call(document.querySelectorAll('input[type=password]')).filter(vis)[0];
var em=[].slice.call(document.querySelectorAll('input')).filter(function(i){return vis(i)&&i.type!=='password'&&i.type!=='file'&&i.type!=='hidden'&&i.type!=='checkbox'&&i.type!=='radio';})[0];
if((!pw||!em)&&tries++<20){setTimeout(step,250);return;}
if(!pw||!em)return;setv(em,__EMAIL__);setv(pw,__PASSWORD__);
[].slice.call(document.querySelectorAll('input[type=checkbox]')).forEach(function(c){if(!c.checked)c.click();});
[].slice.call(document.querySelectorAll('[role=checkbox],[class*=checkbox],[class*=Checkbox]')).filter(vis).forEach(function(c){if(c.getAttribute('aria-checked')!=='true'&&!/checked/.test(c.className||''))c.click();});
setTimeout(function(){var go=byText(/^(Войти|Вход|Log in|Login|Sign in|登录)$/i);if(go)go.click();},400);})();
return (document.querySelector('input[type=password]')||document.querySelector('input'))?'sent':'no form';})()"""
}
