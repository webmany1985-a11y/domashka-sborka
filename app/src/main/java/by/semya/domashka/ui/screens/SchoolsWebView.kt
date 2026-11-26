package by.semya.domashka.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import by.semya.domashka.R
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.viewmodel.UiIOException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import org.json.JSONException
import org.json.JSONTokener
import kotlin.coroutines.resume

/** Адрес электронного дневника: вход ребёнка или родителя — на самом сайте. */
const val SCHOOLS_URL = "https://diary.e-schools.by/"

/** Ссылка на созданное окно сайта: «Выгрузить задания» читает страницу через неё. */
class SchoolsWebHolder {
    @Volatile
    var view: WebView? = null

    /** Выполнить скрипт на открытой странице и вернуть строку-результат; нет окна или страницы — null. */
    suspend fun evaluate(script: String): String? {
        val web = view ?: return null
        return awaitWithTimeout(JS_TIMEOUT_MS) { done -> web.evaluateJavascript(script) { raw -> done(decodeJsString(raw)) } }
    }
}

/** Сколько ждать ответа страницы, прежде чем сдаться: окно могли закрыть посреди выгрузки. */
internal const val JS_TIMEOUT_MS = 15_000L

/**
 * Ждёт обратного вызова не дольше [timeoutMs]; не дождались — [UiIOException] с понятным текстом
 * (а не молчаливое зависание «Читаю…»).
 */
internal suspend fun <T> awaitWithTimeout(timeoutMs: Long, start: (done: (T) -> Unit) -> Unit): T =
    try {
        withTimeout(timeoutMs) {
            suspendCancellableCoroutine { cont -> start { value -> if (cont.isActive) cont.resume(value) } }
        }
    } catch (e: TimeoutCancellationException) {
        throw UiIOException(UiText.Res(R.string.diary_schools_timeout), "Окно сайта не ответило за ${timeoutMs / 1000} с")
    }

/**
 * evaluateJavascript отдаёт результат JSON-строкой в кавычках с экранированием («"<html>…"»);
 * «null» — скрипт ничего не вернул.
 */
fun decodeJsString(raw: String?): String? {
    if (raw == null || raw == "null") return null
    return try {
        JSONTokener(raw).nextValue() as? String
    } catch (e: JSONException) {
        null
    }
}

/**
 * Параметры окна сайта. Только https и только schools.by; JavaScript включён — без него сайт не покажет дневник;
 * доступа к файлам и содержимому телефона нет; мостов из страницы в приложение
 * (addJavascriptInterface) нет — страница не может позвать код приложения. Пароль приложение
 * не видит: его вводят на сайте, сеанс хранят куки окна, которыми управляет система.
 */
@SuppressLint("SetJavaScriptEnabled")
internal fun configureSchoolsWebView(web: WebView, onState: (Bundle) -> Unit) {
    web.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        allowFileAccess = false
        allowContentAccess = false
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        setGeolocationEnabled(false)
    }
    web.webViewClient = object : WebViewClient() {
        // true — переход остановлен: открываются только https-адреса schools.by и его поддоменов
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            !isAllowedUrl(request.url.toString())

        override fun onPageFinished(view: WebView, url: String?) {
            onState(Bundle().also { view.saveState(it) })
        }
    }
}

/** Только https и хосты `schools.by` и `*.schools.by` (у каждой школы свой поддомен). */
internal fun isAllowedUrl(url: String): Boolean {
    val uri = try {
        java.net.URI(url.trim())
    } catch (e: java.net.URISyntaxException) {
        return false
    }
    if (!"https".equals(uri.scheme, ignoreCase = true)) return false
    val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
    // Дневник schools.by переехал на diary.e-schools.by, вход ученика — через РИОС
    return host == "schools.by" || host.endsWith(".schools.by") ||
        host == "e-schools.by" || host.endsWith(".e-schools.by") || host == "oauth.rios.unibel.by"
}

/** Окно с сайтом электронного дневника. Страница и история переживают поворот экрана. */
@Composable
fun SchoolsWebView(holder: SchoolsWebHolder, modifier: Modifier = Modifier) {
    var saved by rememberSaveable { mutableStateOf<Bundle?>(null) }
    val context = LocalContext.current
    val web = remember { createWeb(context, saved) { saved = it } }
    if (web == null) {
        Text(stringResource(R.string.diary_schools_unavailable), style = MaterialTheme.typography.bodyLarge, modifier = modifier.padding(16.dp))
        return
    }
    AndroidView(
        modifier = modifier,
        factory = { web },
        onRelease = { view ->
            holder.view = null
            view.stopLoading()
            view.destroy()
        },
        update = { view -> holder.view = view },
    )
}

private fun createWeb(context: Context, saved: Bundle?, onState: (Bundle) -> Unit): WebView? {
    val web = try {
        WebView(context)
    } catch (e: Exception) {
        // На телефоне нет работающего системного просмотра сайтов
        return null
    }
    configureSchoolsWebView(web, onState)
    if (saved != null) web.restoreState(saved) else web.loadUrl(SCHOOLS_URL)
    return web
}
