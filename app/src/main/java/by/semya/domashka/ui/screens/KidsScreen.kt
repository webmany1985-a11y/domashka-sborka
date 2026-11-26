package by.semya.domashka.ui.screens

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import by.semya.domashka.core.mesto.Geo
import by.semya.domashka.core.mesto.Mesto
import by.semya.domashka.core.mesto.MestoJson
import by.semya.domashka.core.mesto.Point
import by.semya.domashka.core.settings.HomeRoute
import by.semya.domashka.mesto.MestoHub
import by.semya.domashka.ui.navigation.LocalAppContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * «Где дети» (сборка 34, телефон родителя): по каждому ребёнку — дома ли, далеко ли от дома, когда было место и когда
 * телефон выходил на связь, заряд; ниже карта Яндекса с точками детей. Нажатие на карточку — карта к этому ребёнку.
 * Обновление раз в минуту и кнопкой.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun KidsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val s by container.settingsStore.settings.collectAsState()
    val kids by MestoHub.kids.collectAsState()
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var focus by remember { mutableStateOf<String?>(null) }
    val home = MestoJson.parsePoint(s.homePoint)
    val school = HomeRoute.parseStops(s.startStop).firstOrNull { it.name.contains("школ", ignoreCase = true) }?.let { Point(it.lat, it.lon) }
    val web = remember {
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.setGeolocationEnabled(false)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !isYandex(request.url)
                override fun onPageFinished(view: WebView, url: String?) { view.evaluateJavascript(NO_APP_BANNER_JS, null) }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { web.stopLoading(); web.destroy() } }

    LaunchedEffect(refresh) {
        while (true) {
            val repo = MestoHub.repo(context, s)
            if (repo == null) { error = "Отслеживание не настроено: «Для родителя» → «Отслеживание»."; return@LaunchedEffect }
            error = try {
                MestoHub.setKids(withContext(Dispatchers.IO) { repo.readAll() })
                null
            } catch (e: Exception) {
                "Не получилось обновить — нет сети или ключ не подходит."
            }
            delay(60_000)
        }
    }
    // Карта — когда пришли места (и по нажатию на ребёнка)
    LaunchedEffect(kids, focus) {
        if (kids.isEmpty()) return@LaunchedEffect
        val center = kids.firstOrNull { it.name == focus } ?: kids.first()
        val pts = kids.mapIndexed { i, k -> String.format(java.util.Locale.ROOT, "%.6f,%.6f,pm2%sm%d", k.lon, k.lat, if (i == 0) "rd" else "bl", i + 1) }
        web.loadUrl(String.format(java.util.Locale.ROOT, "https://yandex.by/maps/?ll=%.6f%%2C%.6f&z=15&l=masstransit&pt=", center.lon, center.lat) + pts.joinToString("~"))
    }

    // Прокрутка и карта отдельным блоком (сборка 44): пустое окно карты растягивалось на весь экран и закрывало
    // ползунок слежения (снимок пользователя 29.10.2026)
    ScreenFrame(title = "Где дети", onBack = onBack, scrollable = true) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Выключатель слежения прямо здесь (сборка 38): не ходить в настройки
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val on = s.mestoRole.isNotEmpty() && !s.mestoPaused
                val childPhone = s.mestoRole == by.semya.domashka.core.settings.Settings.MESTO_CHILD
                Column(Modifier.weight(1f)) {
                    Text(if (on) "Слежение включено" else "Слежение выключено", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        when {
                            childPhone && on -> "Этот телефон ребёнка: место — после уроков и до дома"
                            childPhone -> "Этот телефон ребёнка: место не отправляется"
                            on -> "Уведомления: дома, не дома, нет связи"
                            else -> "Уведомлений о детях не будет"
                        },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                androidx.compose.material3.Switch(on, { want ->
                    // Включить: телефон, где роль не выбрана, становится телефоном родителя; ребёнка — остаётся ребёнка
                    container.settingsStore.update {
                        if (want) it.copy(mestoRole = it.mestoRole.ifEmpty { by.semya.domashka.core.settings.Settings.MESTO_PARENT }, mestoPaused = false)
                        else it.copy(mestoPaused = true)
                    }
                    MestoHub.apply(context, container.settingsStore.settings.value)
                })
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (kids.isEmpty() && error == null) Text("Пока нет ни одного места. На телефоне ребёнка включите «Отслеживание» → «Ребёнка».")
            kids.forEach { k -> KidCard(k, home, school, k.name == focus) { focus = k.name } }
            // Карта — только когда есть места; фиксированной высоты, со скруглением
            if (kids.isNotEmpty()) {
                AndroidView({ web }, Modifier.fillMaxWidth().height(380.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp)))
            }
            OutlinedButton({ refresh++ }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Обновить", fontSize = 18.sp) }
        }
    }
}

@Composable
private fun KidCard(k: Mesto, home: Point?, school: Point?, selected: Boolean, onClick: () -> Unit) {
    val now = System.currentTimeMillis()
    val here = Point(k.lat, k.lon)
    val homeDist = home?.let { Geo.distanceM(it, here) }
    val where = when {
        homeDist != null && homeDist < 150 -> "🏠 Дома"
        school != null && Geo.distanceM(school, here) < 300 -> "🏫 В школе"
        homeDist != null -> "📍 До дома ${Geo.describe(homeDist)}"
        else -> "📍 На карте"
    }
    val stale = by.semya.domashka.core.mesto.Watch.isStale(k, now, 20)
    val pauseHolds = by.semya.domashka.core.mesto.ChildWindow.pauseHolds(k, now, java.time.ZoneId.systemDefault())
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (stale || by.semya.domashka.core.mesto.Watch.noFix(k)) MaterialTheme.colorScheme.errorContainer
            else if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer,
        ),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text("${k.name}: $where", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(
                "Место ${ago(now - k.at)} (±${k.acc.toInt()} м) · на связи ${ago(now - k.sentAt)}" +
                    (k.battery?.let { " · 🔋 $it %" + if (k.charging) " ⚡" else "" } ?: ""),
                style = MaterialTheme.typography.bodyMedium,
            )
            val sleep = if (pauseHolds) by.semya.domashka.core.mesto.ChildWindow.describe(k.paused) else null
            if (sleep != null) Text("💤 ${k.name} $sleep", style = MaterialTheme.typography.bodyMedium)
            else if (stale) Text(
                if (k.paused == by.semya.domashka.core.mesto.ChildWindow.BEFORE) "📵 Место не включилось после уроков — телефон не выходит на связь"
                else "📵 Телефон давно не выходил на связь",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            )
            else if (by.semya.domashka.core.mesto.Watch.noFix(k)) Text(
                if (k.locOff) "📍 На телефоне ${k.name} выключено «Местоположение» — точка старая"
                else "📍 Место не определяется — точка старая. Проверьте «Местоположение» и ограничения батареи на телефоне ${k.name}",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

private fun ago(ms: Long): String {
    val m = ms / 60_000
    return when {
        m < 1 -> "только что"
        m < 60 -> "$m мин назад"
        else -> "${m / 60} ч ${m % 60} мин назад"
    }
}
