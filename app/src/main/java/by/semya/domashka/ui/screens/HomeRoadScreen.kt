package by.semya.domashka.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import by.semya.domashka.R
import by.semya.domashka.core.settings.HomeRoute
import by.semya.domashka.core.settings.SavedStop
import by.semya.domashka.location.PhoneLocation
import by.semya.domashka.ui.navigation.LocalAppContainer
import kotlinx.coroutines.launch

/**
 * «Дорога домой» в разделе родителя (сборка 31, задача 2026-10-29-domashka-transport-i-geolokaciya): адрес дома и
 * остановки, от которых ребёнок едет («У школы», «У бабушки»). Остановка выбирается на карте Яндекса — найти
 * поиском или нажать на неё, затем «Выбрать эту остановку» (запоминаются номер и точка: по номеру — живое прибытие),
 * либо стоя на ней — «Я на остановке — запомнить». Автобус для ребёнка (сборка 32): задан — маршрут с ним в приоритете,
 * пусто — какой предложит Яндекс. Сохраняется сразу, без «Сохранить».
 */
@Composable
fun HomeRoadScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val store = container.settingsStore
    val settings by store.settings.collectAsState()
    val stops = HomeRoute.parseStops(settings.startStop)
    var address by rememberSaveable { mutableStateOf(settings.homeAddress) }
    var buses by rememberSaveable { mutableStateOf(settings.preferredBuses) }
    var name by rememberSaveable { mutableStateOf("") }
    var picking by rememberSaveable { mutableStateOf(false) }
    var note by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun save(list: List<SavedStop>) = store.update { it.copy(startStop = HomeRoute.formatStops(list)) }
    fun newName(): String = name.trim().ifEmpty {
        context.getString(if (stops.isEmpty()) R.string.road_name_default_first else R.string.road_name_default_next, stops.size + 1)
    }

    if (picking) {
        StopPicker(
            onPicked = { id, lat, lon, title ->
                save(stops + SavedStop(lat, lon, name.trim().ifEmpty { title.ifBlank { newName() } }, id))
                name = ""
                picking = false
                note = R.string.road_stop_added
            },
            onCancel = { picking = false },
        )
        return
    }

    val capture = {
        busy = true
        note = null
        scope.launch {
            val loc = PhoneLocation.current(context)
            busy = false
            if (loc == null) note = R.string.settings_stop_failed
            else {
                save(stops + SavedStop(loc.latitude, loc.longitude, newName()))
                name = ""
                note = R.string.road_stop_added
            }
        }
        Unit
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) capture() else note = R.string.route_need_permission
    }

    ScreenFrame(title = stringResource(R.string.road_title), onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = address,
                onValueChange = { address = it; store.update { s -> s.copy(homeAddress = it.trim()) } },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.settings_home_address)) },
                supportingText = { Text(stringResource(R.string.road_address_hint)) },
            )
            OutlinedTextField(
                value = buses,
                onValueChange = { buses = it; store.update { s -> s.copy(preferredBuses = it.trim()) } },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.road_buses, settings.childName)) },
                supportingText = { Text(stringResource(R.string.road_buses_hint)) },
            )
            HorizontalDivider()
            Text(stringResource(R.string.road_stops), style = MaterialTheme.typography.titleLarge)
            if (stops.isEmpty()) Text(stringResource(R.string.settings_stop_none), style = MaterialTheme.typography.bodyLarge)
            stops.forEachIndexed { i, s ->
                Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                            Text("🚏 " + s.name.ifBlank { stringResource(R.string.route_stop_default) }, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(
                                stringResource(if (s.stopId != null) R.string.road_stop_from_map else R.string.road_stop_from_place),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        SmallTextButton(stringResource(R.string.road_stop_delete), { save(stops.filterIndexed { j, _ -> j != i }) })
                    }
                }
            }
            HorizontalDivider()
            Text(stringResource(R.string.road_add), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.road_stop_name)) },
            )
            BigButton(stringResource(R.string.road_pick_on_map), { note = null; picking = true })
            BigButton(
                stringResource(if (busy) R.string.route_locating else R.string.settings_stop_capture),
                {
                    val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (ok) capture() else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                },
                outlined = true,
                enabled = !busy,
            )
            note?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary) }
        }
    }
}

/**
 * Карта Яндекса на весь экран: родитель находит остановку поиском или нажимает на неё. Когда открыта карточка
 * остановки (адрес «…/stops/<номер>/?ll=…», сверено 29.10.2026), внизу — «Выбрать эту остановку».
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun StopPicker(onPicked: (id: String, lat: Double, lon: Double, title: String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    var found by remember { mutableStateOf<Triple<String, Double, Double>?>(null) }
    var title by remember { mutableStateOf("") }
    val web = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.setGeolocationEnabled(false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !isYandex(request.url)

                override fun onPageFinished(view: WebView, url: String?) { view.evaluateJavascript(NO_APP_BANNER_JS, null) }

                // Карточка остановки открывается без перезагрузки страницы — адрес меняется через историю
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    val stop = url?.let(HomeRoute::stopFromYandexUrl)
                    found = stop
                    if (stop != null) {
                        view.postDelayed({
                            view.evaluateJavascript(STOP_TITLE_JS) { raw -> if (found == stop) title = decodeJsString(raw).orEmpty() }
                        }, 1_500)
                    } else title = ""
                }
            }
            loadUrl(PICKER_URL)
        }
    }
    DisposableEffect(Unit) { onDispose { web.stopLoading(); web.destroy() } }
    BackHandler { if (web.canGoBack()) web.goBack() else onCancel() }

    ScreenFrame(title = stringResource(R.string.road_pick_title), onBack = onCancel, scrollable = false) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.road_pick_hint), style = MaterialTheme.typography.bodyMedium)
            // zIndex(-1): окно рисуется первым — на слабом телефоне WebView затирал нарисованное до него (сборка 57)
            AndroidView({ web }, Modifier.fillMaxWidth().weight(1f).zIndex(-1f).clipToBounds())
            val f = found
            if (f != null) {
                Button({ onPicked(f.first, f.second, f.third, title) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(
                        if (title.isNotBlank()) stringResource(R.string.road_pick_this_named, title) else stringResource(R.string.road_pick_this),
                        fontSize = 18.sp,
                    )
                }
            } else {
                OutlinedButton(onCancel, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.road_pick_cancel), fontSize = 18.sp) }
            }
        }
    }
}

/** Только сам Яндекс: переход в приложение Яндекс Карт (intent://) и чужие сайты не открываются. */
internal fun isYandex(u: android.net.Uri): Boolean {
    val host = u.host.orEmpty()
    return u.scheme == "https" && (host.endsWith("yandex.by") || host.endsWith("yandex.ru") || host.endsWith("yandex.com") || host.endsWith("yandex.net"))
}

/**
 * Убрать плашку Яндекса «Яндекс Карты — Продолжить в приложении — Скачать» (снимок с телефона 29.10.2026): по тексту
 * кнопки находится узкая полоса во всю ширину и прячется; следит за страницей — плашка появляется не сразу.
 */
internal const val NO_APP_BANNER_JS = """(function(){if(window.__dmNoApp)return;window.__dmNoApp=1;var t=0;
function hide(){var w=document.querySelectorAll('a,button,div,span');for(var i=0;i<w.length;i++){var e=w[i];if(e.children.length>3)continue;
var x=(e.innerText||'').trim();if(x!=='Продолжить в приложении'&&x!=='Открыть в приложении'&&x!=='Скачать'&&x!=='Открыть приложение')continue;
var c=e,top=null;while(c&&c!==document.body){var h=c.offsetHeight;if(h>=170)break;if(h>0&&c.offsetWidth>=window.innerWidth*0.8)top=c;c=c.parentElement;}
if(top)top.style.setProperty('display','none','important');}}
hide();new MutationObserver(function(){if(t)return;t=setTimeout(function(){t=0;hide();},400);}).observe(document.documentElement,{childList:true,subtree:true});})()"""

/** Минск со слоем транспорта — видны остановки. */
private const val PICKER_URL = "https://yandex.by/maps/157/minsk/?l=masstransit&z=13"

/** Название остановки из открытой карточки. */
private const val STOP_TITLE_JS = """(function(){var h=document.querySelector('.card-title-view__title,h1');
return h?h.innerText.replace(/^Остановка\s+/,'').trim():'';})()"""
