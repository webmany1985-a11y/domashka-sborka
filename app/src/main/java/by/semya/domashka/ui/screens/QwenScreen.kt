package by.semya.domashka.ui.screens

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.ChatTurn
import by.semya.domashka.core.ai.TaskContext
import by.semya.domashka.qwen.QwenWeb
import by.semya.domashka.qwen.DeepSeekWeb
import by.semya.domashka.qwen.withoutAppHeader
import by.semya.domashka.core.settings.ChatSites
import by.semya.domashka.ui.navigation.LocalAppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * «Помощник» в разделе родителя: вход в Qwen (chat.qwen.ai). Два способа (сборка 38, пожелание пользователя):
 * - **пароль** — «Домашка» входит сама и перевходит, если вход «слетел»; почта и пароль — в шифрованном хранилище;
 * - **код на почту** — открывается страница входа Qwen с подставленной почтой: «Продолжить», код из письма, при
 *   необходимости проверка «я не робот»; после входа страница закрывается сама. Перевойти сам по коду
 *   приложение не может — когда вход истечёт, «Домашка» скажет войти снова.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun QwenScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val secure = container.secureStore
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf(secure.qwenEmail.orEmpty()) }
    var password by rememberSaveable { mutableStateOf("") }
    var byCode by rememberSaveable { mutableStateOf(secure.qwenPassword.isNullOrBlank() && !secure.qwenEmail.isNullOrBlank()) }
    var saved by remember { mutableStateOf(!secure.qwenPassword.isNullOrBlank()) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf(false) }
    var choose by rememberSaveable { mutableStateOf(false) }
    var models by remember { mutableStateOf(emptyList<String>()) }
    // DeepSeek (сборка 50)
    var dsEmail by rememberSaveable { mutableStateOf(secure.deepseekEmail.orEmpty()) }
    var dsPassword by rememberSaveable { mutableStateOf("") }
    var dsSaved by remember { mutableStateOf(!secure.deepseekPassword.isNullOrBlank()) }
    var dsNote by remember { mutableStateOf<String?>(null) }
    var dsPage by rememberSaveable { mutableStateOf(false) }
    var dsChoose by rememberSaveable { mutableStateOf(false) }
    var loadingModels by remember { mutableStateOf(false) }
    val settings by container.settingsStore.settings.collectAsState()

    suspend fun check() {
        note = "Вход выполнен. Проверяю ответ…"
        note = try {
            val r = withContext(Dispatchers.IO) {
                container.assistant.chat(listOf(ChatTurn(ChatTurn.Role.CHILD, "Скажи одним словом: привет")), TaskContext(), "Иван", Language.RU)
            }
            "✅ Помощник отвечает: «${r.take(80)}»"
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            "Вход есть, но ответа нет: ${e.message}"
        }
    }

    if (choose) {
        QwenLoginPage(email, choose = true, onDone = { _ -> choose = false; note = "Выбор сохранён — ставится перед каждым вопросом." },
            onSettings = { o ->
                container.settingsStore.update {
                    it.copy(
                        qwenModel = o.optString("model").trim().ifEmpty { it.qwenModel },
                        qwenThinking = (if (o.isNull("thinking")) "" else o.optString("thinking").trim()).ifEmpty { it.qwenThinking },
                        qwenSearch = if (o.has("search") && !o.isNull("search")) o.optBoolean("search") else it.qwenSearch,
                    )
                }
                QwenWeb.log("Qwen: выбрано — ${o}")
            })
        return
    }
    if (dsPage || dsChoose) {
        QwenLoginPage(dsEmail, choose = dsChoose, deepseek = true, onDone = { ok ->
            val wasChoose = dsChoose
            dsPage = false; dsChoose = false
            DeepSeekWeb.reset()
            dsNote = if (wasChoose) "Режим на сайте DeepSeek сохранён — сайт его помнит." else if (ok) "Вход в DeepSeek выполнен." else "Вход не завершён."
        })
        return
    }
    if (page) {
        QwenLoginPage(email, onDone = { ok ->
            page = false
            QwenWeb.reset()
            if (ok) scope.launch { busy = true; check(); busy = false } else note = "Вход не завершён."
        })
        return
    }

    ScreenFrame(title = "Помощник", onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Помощник «Домашки» — Qwen (chat.qwen.ai) или DeepSeek (chat.deepseek.com), бесплатно. Войдите семейной " +
                    "почтой — один раз на каждом телефоне. Вход через Google здесь не работает. Фото страницы разбирает Qwen.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Text("Кто отвечает", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ChatSites.QWEN, ChatSites.DEEPSEEK).forEach { site ->
                    FilterChip(settings.chatMain == site, { container.settingsStore.update { it.copy(chatMain = site) } },
                        { Text(ChatSites.title(site)) }, Modifier.heightIn(min = 48.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Вторая — запасная (если первая не ответила)", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                androidx.compose.material3.Switch(settings.chatFallback, { on -> container.settingsStore.update { it.copy(chatFallback = on) } })
            }
            androidx.compose.material3.HorizontalDivider()
            Text("Qwen", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!byCode, { byCode = false }, { Text("Пароль") }, Modifier.heightIn(min = 48.dp))
                FilterChip(byCode, { byCode = true }, { Text("Код на почту") }, Modifier.heightIn(min = 48.dp))
            }
            OutlinedTextField(email, { email = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Почта Qwen") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            if (byCode) {
                Text(
                    "Откроется страница входа Qwen с вашей почтой. Нажмите «Продолжить», впишите код из письма; если сайт " +
                        "попросит подтвердить, что вы не робот, — подтвердите. После входа страница закроется сама.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                BigButton("Получить код и войти", {
                    if (email.isBlank()) { note = "Впишите почту."; return@BigButton }
                    scope.launch {
                        // При входе по коду пароль не хранится: перевходить сам «Домашка» не будет
                        withContext(Dispatchers.IO) { secure.saveQwen(email, null) }
                        saved = false
                        page = true
                    }
                })
            } else {
                val eye3 = rememberSecret()
                OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(if (saved) "Пароль сохранён — вписать новый" else "Пароль Qwen") },
                    visualTransformation = eye3.transformation, trailingIcon = eye3.icon, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                BigButton(if (busy) "Вхожу…" else "Войти и проверить", {
                    if (busy) return@BigButton
                    val pass = password.ifEmpty { secure.qwenPassword.orEmpty() }
                    if (email.isBlank() || pass.isBlank()) { note = "Впишите почту и пароль."; return@BigButton }
                    busy = true
                    note = "Вхожу на сайт Qwen…"
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { secure.saveQwen(email, pass) }
                        if (!ok) { note = "Не сохранилось: шифрованное хранилище недоступно."; busy = false; return@launch }
                        saved = true
                        password = ""
                        val err = QwenWeb.login(context, email, pass)
                        if (err != null) note = "$err Можно войти на странице Qwen — кнопка ниже." else check()
                        busy = false
                    }
                }, enabled = !busy)
                OutlinedButton({ page = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Открыть страницу входа Qwen") }
            }
            note?.let { Text(it, color = MaterialTheme.colorScheme.primary) }

            androidx.compose.material3.HorizontalDivider()
            Text("Модель и режимы", style = MaterialTheme.typography.titleMedium)
            Text("Ставятся перед каждым вопросом. «Быстрый» отвечает за несколько секунд; «Мышление» и «Авто» думают дольше.",
                style = MaterialTheme.typography.bodySmall)
            Text("Мышление", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val cur = settings.qwenThinking.ifBlank { "Быстрый" }
                listOf("Быстрый", "Авто", "Мышление").forEach { m ->
                    FilterChip(cur == m, { container.settingsStore.update { it.copy(qwenThinking = m) } }, { Text(m) }, Modifier.heightIn(min = 48.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Поиск в интернете", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                androidx.compose.material3.Switch(settings.qwenSearch == true, { on -> container.settingsStore.update { it.copy(qwenSearch = on) } })
            }
            Text("Модель: " + settings.qwenModel.ifBlank { "как на сайте" }, style = MaterialTheme.typography.labelLarge)
            if (models.isNotEmpty()) {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    models.forEach { m ->
                        FilterChip(settings.qwenModel == m, { container.settingsStore.update { it.copy(qwenModel = m) } }, { Text(m) }, Modifier.heightIn(min = 48.dp))
                    }
                }
            }
            OutlinedButton({
                if (loadingModels) return@OutlinedButton
                loadingModels = true
                scope.launch { models = QwenWeb.models(context); loadingModels = false; if (models.isEmpty()) note = "Список моделей не загрузился — нужен вход в Qwen." }
            }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(if (loadingModels) "Загружаю список…" else "Показать модели Qwen") }
            if (settings.qwenModel.isNotBlank()) TextButton({ container.settingsStore.update { it.copy(qwenModel = "") } }) { Text("Модель — как на сайте") }

            androidx.compose.material3.HorizontalDivider()
            Text("DeepSeek", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(dsEmail, { dsEmail = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Почта DeepSeek") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            val eyeDs = rememberSecret()
            OutlinedTextField(dsPassword, { dsPassword = it }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text(if (dsSaved) "Пароль сохранён — вписать новый" else "Пароль DeepSeek") },
                visualTransformation = eyeDs.transformation, trailingIcon = eyeDs.icon, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            BigButton(if (busy) "Вхожу…" else "Войти в DeepSeek", {
                if (busy) return@BigButton
                val pass = dsPassword.ifEmpty { secure.deepseekPassword.orEmpty() }
                if (dsEmail.isBlank() || pass.isBlank()) { dsNote = "Впишите почту и пароль."; return@BigButton }
                busy = true
                dsNote = "Вхожу на сайт DeepSeek…"
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { secure.saveDeepseek(dsEmail, pass) }
                    if (!ok) { dsNote = "Не сохранилось: шифрованное хранилище недоступно."; busy = false; return@launch }
                    dsSaved = true
                    dsPassword = ""
                    dsNote = DeepSeekWeb.login(context, dsEmail, pass)?.let { "$it Можно войти на странице DeepSeek — кнопка ниже." }
                        ?: "Вход в DeepSeek выполнен."
                    busy = false
                }
            }, enabled = !busy)
            OutlinedButton({ dsPage = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Открыть страницу входа DeepSeek") }
            dsNote?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("DeepThink", style = MaterialTheme.typography.bodyLarge)
                    Text("С рассуждением: глубже, но дольше", style = MaterialTheme.typography.bodySmall)
                }
                androidx.compose.material3.Switch(settings.deepseekThink, { on -> container.settingsStore.update { it.copy(deepseekThink = on) } })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Поиск в интернете", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                androidx.compose.material3.Switch(settings.deepseekSearch, { on -> container.settingsStore.update { it.copy(deepseekSearch = on) } })
            }
            Text("Если режим не переключается сам, выберите его на сайте — сайт запомнит.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton({ dsChoose = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Выбрать режим на сайте DeepSeek") }
        }
    }
}

/**
 * Страница входа Qwen на весь экран (видимое окно — на нём можно ввести код и пройти проверку «не робот»).
 * Почта подставляется; ушли со страницы входа на чат — вход выполнен, [onDone] (true). «Назад» — [onDone] (false).
 */
@android.annotation.SuppressLint("SetJavaScriptEnabled")
@Composable
private fun QwenLoginPage(email: String, choose: Boolean = false, deepseek: Boolean = false, onSettings: (org.json.JSONObject) -> Unit = {}, onDone: (Boolean) -> Unit) {
    val home = if (deepseek) DeepSeekWeb.URL else QwenWeb.URL
    val auth = if (deepseek) "sign_in" else "/auth"
    var finished by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<android.webkit.WebView?>(null) }
    val script = LocalContext.current.let { c -> remember { runCatching { c.assets.open(if (deepseek) "deepseek_chat.js" else "qwen_chat.js").bufferedReader(Charsets.UTF_8).use { it.readText() } }.getOrNull() } }
    val done: (Boolean) -> Unit = done@{ ok ->
        if (finished) return@done
        val w = view
        if (choose && !deepseek && w != null) {
            // Что выбрано на странице — запомнить (как «Готово» в JARVIS)
            w.evaluateJavascript("window.__jq ? __jq.settings() : null") { r ->
                runCatching { (org.json.JSONTokener(r).nextValue() as? String)?.let { org.json.JSONObject(it) } }.getOrNull()?.let(onSettings)
                finished = true; android.webkit.CookieManager.getInstance().flush(); onDone(ok)
            }
            return@done
        }
        finished = true; android.webkit.CookieManager.getInstance().flush(); onDone(ok)
    }
    androidx.activity.compose.BackHandler { done(choose) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ done(false) }) { Text("← Назад") }
            Text(if (deepseek) (if (choose) "Режим DeepSeek" else "Вход в DeepSeek") else if (choose) "Модель и режимы Qwen" else "Вход в Qwen", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton({ done(true) }) { Text("Готово") }
        }
        androidx.compose.ui.viewinterop.AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                // Слабый телефон (бюджетный телефон ученика): невидимые страницы помощника закрыть, пока открыта страница входа
                QwenWeb.reset(); DeepSeekWeb.reset()
                val site = if (deepseek) "DeepSeek" else "Qwen"
                QwenWeb.log("$site: страница входа открыта")
                android.webkit.WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.withoutAppHeader()
                    android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                    android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : android.webkit.WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: android.webkit.WebView, request: android.webkit.WebResourceRequest): Boolean =
                            request.url.scheme != "https"

                        override fun onPageFinished(view: android.webkit.WebView, url: String) {
                            // Скрипт страницы запоминает выбранные мышление и поиск (их не прочитать со страницы потом)
                            if (!url.contains(auth)) script?.let { view.evaluateJavascript(it, null) }
                            if (url.contains(auth)) {
                                // Подставить почту в поле (поле под React — родной сеттер и событие input)
                                view.evaluateJavascript(
                                    "(function(){var e=document.querySelector('input[name=email]')||document.querySelector('input[type=email]')||document.querySelector('input[type=text]');" +
                                        "if(!e||e.value)return;var d=Object.getOwnPropertyDescriptor(HTMLInputElement.prototype,'value');" +
                                        "d.set.call(e,${org.json.JSONObject.quote(email)});e.dispatchEvent(new Event('input',{bubbles:true}));})()", null,
                                )
                            }
                        }

                        // Что мешает странице (сборка 52, вход DeepSeek на телефоне Ивана) — в журнал «Домашки»
                        override fun onReceivedError(view: android.webkit.WebView, request: android.webkit.WebResourceRequest, error: android.webkit.WebResourceError) {
                            QwenWeb.log("$site: вход — ошибка загрузки ${error.errorCode} ${error.description} — ${request.url.host}${request.url.path?.take(40).orEmpty()}")
                        }

                        override fun onReceivedHttpError(view: android.webkit.WebView, request: android.webkit.WebResourceRequest, response: android.webkit.WebResourceResponse) {
                            if (response.statusCode >= 400) QwenWeb.log("$site: вход — ответ ${response.statusCode} — ${request.url.host}${request.url.path?.take(40).orEmpty()}")
                        }

                        override fun onRenderProcessGone(view: android.webkit.WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                            // Страница упала (чаще от нехватки памяти) — не роняем «Домашку», выходим со страницы
                            QwenWeb.log("$site: вход — страница упала (${if (detail.didCrash()) "сбой" else "нехватка памяти"})")
                            done(false)
                            return true
                        }

                        override fun doUpdateVisitedHistory(view: android.webkit.WebView, url: String, isReload: Boolean) {
                            // Сайт — одностраничный: уход со страницы входа виден по адресу
                            if (!choose && !url.contains(auth) && url.startsWith(home)) done(true)
                        }
                    }
                    webChromeClient = object : android.webkit.WebChromeClient() {
                        override fun onConsoleMessage(m: android.webkit.ConsoleMessage): Boolean {
                            if (m.messageLevel() == android.webkit.ConsoleMessage.MessageLevel.ERROR) QwenWeb.log("$site: вход — ошибка страницы: ${m.message().take(200)}")
                            return true
                        }
                    }
                    // Через 5, 15 и 30 с — что на странице: адрес, поля, начало текста (без значений полей)
                    for (sec in listOf(5, 15, 30)) postDelayed({
                        if (!finished) evaluateJavascript(PAGE_STATE) { r -> QwenWeb.log("$site: вход через $sec с — ${(r ?: "").take(400)}") }
                    }, sec * 1000L)
                    view = this
                    loadUrl(if (choose) home else if (deepseek) DeepSeekWeb.LOGIN_URL else QwenWeb.LOGIN_URL)
                }
            },
            onRelease = { it.destroy() },
        )
    }
}

/** Состояние страницы входа для журнала: адрес, заголовок, поля (тип, без значений), кнопки, начало текста. */
private const val PAGE_STATE = "(function(){function vis(e){var r=e.getBoundingClientRect();return r.width>0&&r.height>0;}" +
    "return JSON.stringify({url:location.pathname,title:document.title,ready:document.readyState," +
    "inputs:[].slice.call(document.querySelectorAll('input')).map(function(i){return i.type+(vis(i)?'':'(скрыто)');})," +
    "buttons:[].slice.call(document.querySelectorAll('button')).filter(vis).map(function(b){return (b.innerText||'').trim().slice(0,20);}).slice(0,8)," +
    "canvas:document.querySelectorAll('canvas').length,frames:document.querySelectorAll('iframe').length," +
    "text:((document.body&&document.body.innerText)||'').replace(/\\s+/g,' ').slice(0,120)});})()"
