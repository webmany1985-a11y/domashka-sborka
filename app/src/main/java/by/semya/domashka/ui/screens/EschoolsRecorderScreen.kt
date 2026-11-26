package by.semya.domashka.ui.screens

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.cloud.EschoolsHttpTransport
import by.semya.domashka.core.eschools.EschoolsProbe
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.viewmodel.EschoolsRecorderViewModel

/** Адрес сайта дневника e-schools. */
const val ESCHOOLS_URL = "https://diary.e-schools.by/"

/** Ширина страницы как у компьютера: метка viewport сайта заменяется (создаётся, если её нет). */
private const val WIDE_VIEWPORT_JS =
    "(function(){var m=document.querySelector('meta[name=viewport]');" +
        "if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}" +
        "m.setAttribute('content','width=1280');window.dispatchEvent(new Event('resize'));})()"

/**
 * Что страница на самом деле нарисовала: размеры окна, боковое меню и навигация (тег, класс, размер, видимость,
 * текст), все ссылки страницы, имена ключей хранилища (без значений). Боковое синее поле в окне приложения
 * пустое, а в браузере телефона в меню есть «Дневник», «Расписание», «Питание»… (снимки 22 и 28.10.2026) —
 * без этого снимка причину не установить.
 */
private const val DOM_DIAG_JS = """(function(){try{
var r={url:location.pathname,w:innerWidth,h:innerHeight,dpr:devicePixelRatio,ua:navigator.userAgent,title:document.title,
bodyText:(document.body&&document.body.innerText||'').length,boxes:[],links:[],storage:[]};
var els=document.querySelectorAll('aside,nav,[class*=sidebar],[class*=Sidebar],[class*=menu],[class*=Menu],[class*=drawer],[class*=Drawer]');
for(var i=0;i<els.length&&i<12;i++){var e=els[i],b=e.getBoundingClientRect(),c=getComputedStyle(e);
r.boxes.push({tag:e.tagName,cls:String(e.className).slice(0,120),kids:e.children.length,w:Math.round(b.width),h:Math.round(b.height),
x:Math.round(b.left),disp:c.display,vis:c.visibility,op:c.opacity,color:c.color,text:(e.innerText||'').replace(/\s+/g,' ').slice(0,300),
html:e.innerHTML.length});}
var a=document.querySelectorAll('a,[role=menuitem],[role=link]');
for(var j=0;j<a.length&&j<60;j++){r.links.push(((a[j].innerText||a[j].getAttribute('aria-label')||'').trim().slice(0,40))+' -> '+(a[j].getAttribute('href')||''));}
r.items=[];var it=document.querySelectorAll('a[href^="#/"]');
for(var q=0;q<it.length&&q<8;q++){var el=it[q],bb=el.getBoundingClientRect(),cs=getComputedStyle(el),hid='';
for(var p=el;p&&p!==document.body;p=p.parentElement){var pc=getComputedStyle(p),pb=p.getBoundingClientRect();
if(pc.display==='none'||pc.visibility==='hidden'||pc.opacity==='0'||((pb.height<1||pb.width<1)&&pc.overflow!=='visible')||(pc.transform&&pc.transform!=='none')||pc.clipPath!=='none'){
hid=p.tagName+'.'+String(p.className).slice(0,60)+' d='+pc.display+' v='+pc.visibility+' o='+pc.opacity+' w='+Math.round(pb.width)+' h='+Math.round(pb.height)+' ov='+pc.overflow+' tr='+pc.transform+' clip='+pc.clipPath;break;}}
r.items.push({t:(el.innerText||'').trim().slice(0,30),href:el.getAttribute('href'),w:Math.round(bb.width),h:Math.round(bb.height),x:Math.round(bb.left),y:Math.round(bb.top),
color:cs.color,bg:cs.backgroundColor,op:cs.opacity,vis:cs.visibility,fs:cs.fontSize,disp:cs.display,hid:hid});}
try{for(var k=0;k<localStorage.length;k++)r.storage.push('local:'+localStorage.key(k));}catch(x){r.storage.push('local:'+x);}
try{for(var k2=0;k2<sessionStorage.length;k2++)r.storage.push('session:'+sessionStorage.key(k2));}catch(x){}
return JSON.stringify(r);}catch(e){return 'ошибка снимка: '+e;}})()"""

/**
 * Меню сайта в окне: пункты нарисованы, но лежат в блоке нулевой высоты с обрезкой (`overflow: hidden auto`,
 * снимок страницы 28.10.2026, 23:52) — синее поле пустое. Такие блоки внутри боковой панели раскрываются;
 * наблюдатель повторяет это, когда сайт перерисовывает меню.
 */
private const val MENU_FIX_JS = """(function(){
function fix(){var ps=document.querySelectorAll('.MuiDrawer-paper');
for(var i=0;i<ps.length;i++){var all=ps[i].querySelectorAll('*');
for(var j=0;j<all.length;j++){var e=all[j],c=getComputedStyle(e);
if(e.getBoundingClientRect().height<1&&c.overflowY!=='visible'&&e.querySelector('a')){e.style.height='auto';e.style.minHeight='0';e.style.flex='1 1 auto';e.style.overflowY='auto';}}}}
fix();if(!window.__domashkaMenuFix){window.__domashkaMenuFix=new MutationObserver(function(){fix();});
window.__domashkaMenuFix.observe(document.body,{childList:true,subtree:true});}
})()"""

/** Разделы кабинета родителя: адрес в сайте и подпись вкладки (ссылки меню сайта, снимок 28.10.2026). */
private val SECTIONS = listOf(
    "#/diary" to R.string.recorder_tab_diary,
    "#/schedule" to R.string.recorder_tab_schedule,
    "#/supplementary" to R.string.recorder_tab_supplementary,
    "#/meals" to R.string.recorder_tab_meals,
    "#/payments" to R.string.recorder_tab_payments,
)

/** Обозначение браузера компьютера: сайт отдаёт полную вёрстку с боковым меню разделов. */
private const val DESKTOP_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36"

/** «Записать обмен с e-schools»: окно сайта сверху, внизу — сколько запросов поймано и «Записать в журнал». */
@Composable
fun EschoolsRecorderScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: EschoolsRecorderViewModel = viewModel {
        EschoolsRecorderViewModel(
            container.pupilStore, container.pupilSecrets, container.schoolsSync,
            EschoolsProbe(EschoolsHttpTransport(container::vpnActive)), container.journal,
            webInfo = { webViewInfo() },
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    ScreenFrame(title = stringResource(R.string.recorder_title), onBack = onBack, scrollable = false) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.recorder_hint, state.pupilName.orEmpty()),
                style = MaterialTheme.typography.bodySmall,
            )
            var desktop by rememberSaveable { mutableStateOf(true) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.recorder_desktop), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = desktop, onCheckedChange = { desktop = it })
            }
            // Свои вкладки разделов над окном: меню сайта в окне есть, но блок меню нулевой высоты и пункты не видны
            // (снимок страницы 28.10.2026); адреса разделов — из ссылок этого меню
            var section by remember { mutableStateOf<Pair<String, Int>?>(null) }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((hash, label) in SECTIONS) {
                    FilterChip(
                        selected = section?.first == hash,
                        onClick = { section = hash to ((section?.second ?: 0) + 1) },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
            RecorderWeb(
                desktop = desktop, section = section, onRequest = vm::onRequest, onError = vm::onPageError, onDom = vm::onDom,
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            Text(stringResource(R.string.recorder_count, state.urls.size), style = MaterialTheme.typography.titleMedium)
            state.message?.let { Text(it.asString(), color = MaterialTheme.colorScheme.primary) }
            state.error?.let { ErrorCard(it, vm::save) }
            BigButton(
                stringResource(if (state.saving) R.string.recorder_saving else R.string.recorder_save),
                vm::save,
                enabled = !state.saving,
            )
        }
    }
}

/** Только https и сайты дневника и входа: e-schools.by, РИОС, schools.by. */
internal fun isRecorderAllowed(url: String): Boolean {
    val uri = try {
        java.net.URI(url.trim())
    } catch (e: java.net.URISyntaxException) {
        return false
    }
    if (!"https".equals(uri.scheme, ignoreCase = true)) return false
    val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
    return host == "e-schools.by" || host.endsWith(".e-schools.by") ||
        host == "oauth.rios.unibel.by" || host == "schools.by" || host.endsWith(".schools.by")
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun RecorderWeb(
    desktop: Boolean,
    section: Pair<String, Int>?,
    onRequest: (String) -> Unit,
    onError: (String) -> Unit,
    onDom: (String) -> Unit,
    modifier: Modifier,
) {
    val context = LocalContext.current
    val web = remember {
        try {
            WebView(context).apply {
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setGeolocationEnabled(false)
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        !isRecorderAllowed(request.url.toString())

                    // Обозначение браузера компьютера при узкой ширине окна сбивало сайт: скрипты строили меню
                    // для компьютера, а вёрстка показывала мобильную шторку — пустую (снимок 22.10.2026).
                    // В полной версии ширина страницы задаётся как у компьютера, и вёрстка совпадает со скриптами
                    override fun onPageFinished(view: WebView, url: String?) {
                        if (view.settings.userAgentString == DESKTOP_UA) view.evaluateJavascript(WIDE_VIEWPORT_JS, null)
                        view.evaluateJavascript(MENU_FIX_JS, null)
                        // Сайт дорисовывает меню после загрузки — снимок через 6 и 20 с, в журнал идёт последний
                        for (delay in listOf(6_000L, 20_000L)) view.postDelayed({
                            runCatching { view.evaluateJavascript(DOM_DIAG_JS) { r -> decodeJsString(r)?.let(onDom) } }
                        }, delay)
                    }

                    // Незагрузившиеся файлы и ответы с ошибкой — в журнал: меню разделов осталось пустым (снимок 22.10.2026)
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        onError("Не загрузилось: ${request.url} — ${error.errorCode} ${error.description}")
                    }

                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                        onError("HTTP ${errorResponse.statusCode}: ${request.method} ${request.url}")
                    }

                    // Только запоминаем адрес запроса; сам запрос идёт как обычно (null)
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        if (request.method.equals("GET", ignoreCase = true)) onRequest(request.url.toString())
                        return null
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                        if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR || m.messageLevel() == ConsoleMessage.MessageLevel.WARNING) {
                            onError("Консоль ${m.messageLevel()}: ${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                        }
                        return true
                    }
                }
                // Вход идёт через РИОС (oauth.rios.unibel.by) — куки другого сайта; WebView по умолчанию их
                // отклоняет, браузер телефона — принимает
                runCatching { android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true) }
                settings.userAgentString = DESKTOP_UA
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                loadUrl(ESCHOOLS_URL)
            }
        } catch (e: Exception) {
            null
        }
    }
    if (web == null) {
        Text(stringResource(R.string.diary_schools_unavailable), modifier = modifier.padding(16.dp))
        return
    }
    // Раздел, выбранный кнопкой над окном: сайт — одностраничное приложение с адресами «#/раздел»
    LaunchedEffect(section) {
        val hash = section?.first ?: return@LaunchedEffect
        web.evaluateJavascript("location.hash='$hash'", null)
    }
    // Мобильная вёрстка сайта в узком окне прятала меню разделов (журнал 22.10.2026): полная версия —
    // как на компьютере, с боковым меню; страница умещается по ширине, масштаб — двумя пальцами
    LaunchedEffect(desktop) {
        val ua = web.settings.userAgentString.orEmpty()
        val wanted = if (desktop) DESKTOP_UA else WebSettings.getDefaultUserAgent(context)
        web.settings.useWideViewPort = desktop
        web.settings.loadWithOverviewMode = desktop
        web.settings.builtInZoomControls = true
        web.settings.displayZoomControls = false
        web.settings.setSupportZoom(true)
        if (ua != wanted) {
            web.settings.userAgentString = wanted
            web.reload()
        }
    }
    AndroidView(modifier = modifier, factory = { web }, onRelease = { it.stopLoading(); it.destroy() })
}

/** Пакет и версия встроенного браузера (WebView) телефона. */
private fun webViewInfo(): String = try {
    WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" } ?: "WebView неизвестен"
} catch (e: Exception) {
    "WebView неизвестен"
}
