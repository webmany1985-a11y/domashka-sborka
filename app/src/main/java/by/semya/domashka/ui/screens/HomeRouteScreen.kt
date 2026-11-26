package by.semya.domashka.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.R
import by.semya.domashka.core.route.WalkToStop
import by.semya.domashka.core.route.WalkWatch
import by.semya.domashka.core.route.Arrival
import by.semya.domashka.core.route.Departure
import by.semya.domashka.core.route.BusLocator
import by.semya.domashka.core.route.RouteShape
import by.semya.domashka.core.route.RouteBoarding
import by.semya.domashka.core.route.BusOnMap
import by.semya.domashka.core.route.RouteChoice
import by.semya.domashka.core.route.RouteSummary
import by.semya.domashka.core.route.StopArrivals
import by.semya.domashka.core.route.StopSearch
import by.semya.domashka.core.route.StopTimetable
import by.semya.domashka.core.route.YandexRoute
import by.semya.domashka.core.settings.HomeRoute
import by.semya.domashka.location.PhoneLocation
import by.semya.domashka.ui.visual.rememberLowEnd
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

/**
 * «Домой» (задача 2026-10-29-domashka-transport-i-geolokaciya): маршрут общественным транспортом до дома — внутри
 * «Домашки», Яндекс Карты не открываются (указание пользователя 29.10.2026: ребёнок не должен уходить из приложения).
 * Откуда — крупный выбор: остановки, заданные родителем («У школы», «У бабушки»), или «Где я сейчас». Маршрут
 * рисуется сам при открытии; карта нажимается полностью (сборка 31: запрет нажатий подвешивал карту), «Мой маршрут»
 * возвращает и обновляет маршрут, «Где 323» открывает линию автобуса — где едут машины. Сверху — что делать и живое
 * прибытие на каждую посадку, пересадка тоже (номер её остановки — из поиска Яндекса). Прибытие — раз в минуту.
 * Автобус, заданный родителем (сборка 32), в приоритете: берётся вариант маршрута с ним ([RouteChoice]).
 * Лёгкий вид (сборка 53, телефон ученика): карта не показывается — окно Яндекса высотой 1 точка (маршрут из него
 * читается так же, сверено в Chromium 11.11.2026), после разбора страница закрывается; на экране только карточки.
 * Кнопка «🗺 Карта» (сборка 56) включает карту и в лёгком виде — до выхода с экрана; «Без карты» снова убирает её.
 * Сборка 58: в лёгком виде под карточкой — «Ещё сегодня: …», рейсы автобуса на день с вкладки «Расписание» карточки
 * остановки ([StopTimetable]); загружается один раз на посадку, ушедшие рейсы убираются по часам.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HomeRouteScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val settings = container.settingsStore.settings.value
    // Лёгкий вид — без карты: на слабом телефоне она съедает память и тормозит экран. Кнопкой карту можно включить
    // (сборка 56); при следующем открытии экрана — снова без карты, чтобы не тратить память без нужды
    val lowEnd = rememberLowEnd()
    // Сборка 84 (пожелание пользователя 16.11.2026: «Яндекс-карту убрать вообще, она тяжёлая, пользоваться только
    // новой»): карта Яндекса не показывается на обоих телефонах — страница маршрута после разбора закрывается, сведения
    // (маршрут, остановки, время) берутся из неё, карта — своя ([RouteMap])
    val noMap = true
    val stops = remember(settings.startStop) { HomeRoute.parseStops(settings.startStop) }
    // Откуда: номер остановки в списке, -1 — от места, где телефон
    var choice by rememberSaveable { mutableIntStateOf(if (stops.isEmpty()) -1 else 0) }
    if (choice >= stops.size) choice = if (stops.isEmpty()) -1 else 0
    val stop = stops.getOrNull(choice)
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> granted = r.values.any { it } }
    var summary by remember { mutableStateOf<RouteSummary?>(null) }
    var arrivals by remember { mutableStateOf<Map<Int, Arrival>>(emptyMap()) }
    // Расписание на день по каждой посадке (лёгкий вид)
    var timetables by remember { mutableStateOf<Map<Int, List<Departure>>>(emptyMap()) }
    var updated by remember { mutableStateOf<String?>(null) }
    // Сколько идти до остановки посадки от того места, где телефон сейчас (сборка 66); null — свежей точки нет
    var walk by remember { mutableStateOf<WalkToStop.Walk?>(null) }
    var status by remember { mutableStateOf<Int?>(R.string.route_locating) }
    var refresh by remember { mutableIntStateOf(0) }
    // Автобус родителя есть в маршруте — null; нет ни в одном варианте — его номер (показать, что маршрут обычный)
    var busMissing by remember { mutableStateOf<String?>(null) }
    val wanted = remember(settings.preferredBuses) { RouteChoice.parseWanted(settings.preferredBuses) }
    // Номера остановок посадки по названию — поиск пересадки делается один раз
    val stopIds = remember { mutableMapOf<String, String>() }
    // Точка остановки посадки по каждой поездке — «Где 311?» открывает карту приближенной к ней (сборка 67)
    var legPoints by remember { mutableStateOf<Map<Int, Pair<Double, Double>>>(emptyMap()) }
    // Автобус первой поездки, который едет к остановке посадки (сборка 68); null — ещё не найден или нет рядом
    var bus by remember { mutableStateOf<BusLocator.Bus?>(null) }
    var busSearched by remember { mutableStateOf(false) }
    // Поиск по всему маршруту (сборка 80): выполнен ли, и какой участок просматривается сейчас (0 — не ищет)
    var busFull by remember { mutableStateOf(false) }
    // Все автобусы линии первой поездки, что сейчас видны (сборка 85: «чтобы Иван видел, где автобус едет, пусть даже назад»)
    var lineBuses by remember { mutableStateOf<List<BusLocator.Bus>>(emptyList()) }
    // Путь маршрута для своей карты (сборка 83) и откуда он начинается
    var shape by remember { mutableStateOf<List<RouteShape.Leg>>(emptyList()) }
    var fromPoint by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var scanStep by remember { mutableIntStateOf(0) }
    var scanTotal by remember { mutableIntStateOf(0) }
    // Карта открыта кнопкой «Где 311?» (в лёгком виде карта иначе скрыта)
    var busView by remember { mutableStateOf(false) }
    // Слабый телефон (сборка 69): поиск автобуса — только по кнопке и разово; окно поиска (карта 2000×2000)
    // держать всё время на бюджетный телефон ученика рискованно по памяти. Номер нажатого поиска — перезапуск эффекта
    var busAsk by remember { mutableIntStateOf(0) }
    val web = remember {
        WebView(context).apply {
            this.settings.javaScriptEnabled = true
            this.settings.domStorageEnabled = true
            this.settings.setGeolocationEnabled(false)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !isYandex(request.url)

                override fun onPageFinished(view: WebView, url: String?) {
                    view.evaluateJavascript(NO_APP_BANNER_JS, null)
                    view.evaluateJavascript(BusLocator.HOOK_JS, null)
                }

                // Ребёнок открыл на карте что-то своё (остановку, место) — панели Яндекса снова видны;
                // на маршруте и на линии автобуса они спрятаны, чтобы видеть карту
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    val u = url.orEmpty()
                    if (!u.contains("rtext=") && !u.contains("/routes/")) view.evaluateJavascript(SHOW_PANELS_JS, null)
                }
            }
            // Ведение автобуса (сборка 81): видимая карта линии сама запрашивает автобусы в своей части — ответ читается
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                runCatching { WebViewCompat.addDocumentStartJavaScript(this, BusLocator.HOOK_JS, setOf("https://yandex.by")) }
            }
        }
    }
    // Карточки остановок и поиск — для живого прибытия; на экране не показываются
    val stopWeb = remember {
        WebView(context).apply {
            this.settings.javaScriptEnabled = true
            this.settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !isYandex(request.url)

                // Запасной путь перехвата расписания: вкладка сама обновляет его раз в 30 с
                override fun onPageFinished(view: WebView, url: String?) { view.evaluateJavascript(TIMETABLE_HOOK_JS, null) }
            }
            // Ответ вкладки «Расписание» перехватывается до скриптов страницы
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                runCatching { WebViewCompat.addDocumentStartJavaScript(this, TIMETABLE_HOOK_JS, setOf("https://yandex.by")) }
            }
        }
    }
    // Невидимое большое окно поиска автобуса (сборка 68): страница линии в нём сама запрашивает автобусы на
    // ≈11×11 км вокруг остановки, приложение только читает ответ ([BusLocator])
    val busWeb = remember {
        WebView(context).apply {
            this.settings.javaScriptEnabled = true
            this.settings.domStorageEnabled = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = !isYandex(request.url)
                override fun onPageFinished(view: WebView, url: String?) { view.evaluateJavascript(BusLocator.HOOK_JS, null) }
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                runCatching { WebViewCompat.addDocumentStartJavaScript(this, BusLocator.HOOK_JS, setOf("https://yandex.by")) }
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose { web.stopLoading(); web.destroy(); stopWeb.stopLoading(); stopWeb.destroy(); busWeb.stopLoading(); busWeb.destroy() }
    }

    // Маршрут: место → страница Яндекса → подробности → разбор → карта. Затем раз в минуту — прибытие на каждую
    // посадку; сама карта при этом не перезагружается (ребёнок может в ней смотреть своё).
    // noMap в ключах: включили карту — маршрут грузится заново уже с картой (страница маршрута после разбора закрыта)
    LaunchedEffect(granted, refresh, choice, noMap) {
        if (settings.homeAddress.isBlank()) { status = R.string.home_go_home_no_address; return@LaunchedEffect }
        arrivals = emptyMap()
        timetables = emptyMap()
        walk = null
        val from: Pair<Double, Double>? = if (stop != null) stopPoint(stopWeb, stop.stopId) ?: (stop.lat to stop.lon) else {
            if (!granted) { status = R.string.route_need_permission; return@LaunchedEffect }
            if (!PhoneLocation.enabled(context)) { status = R.string.route_location_off; return@LaunchedEffect }
            if (summary == null) status = R.string.route_locating
            PhoneLocation.current(context)?.let { it.latitude to it.longitude }
        }
        if (from == null) { status = R.string.route_no_location; return@LaunchedEffect }
        fromPoint = from
        status = R.string.route_loading
        // l=masstransit — слой транспорта: автобусы на карте
        val routeUrl = HomeRoute.yandexUrl(settings.homeAddress, from)!! + "&l=masstransit"
        web.loadUrl(routeUrl)
        busMissing = null
        var variant = 0
        if (wanted.isNotEmpty()) {
            // Автобус родителя: вариант маршрута, где он есть, открывается своим адресом (&rtn=N)
            var variants = emptyList<List<String>>()
            for (attempt in 0 until 5) {
                delay(3_000)
                web.evaluateJavascript(YANDEX_STEP_JS_NO_DETAILS, null)
                variants = RouteChoice.parseVariants(evaluate(web, VARIANTS_JS))
                if (variants.isNotEmpty()) break
            }
            val best = RouteChoice.best(variants, wanted)
            if (best == null) busMissing = wanted.joinToString(", ")
            else if (best > 0) { variant = best; web.loadUrl(RouteChoice.withVariant(routeUrl, best)) }
        }
        var parsed: RouteSummary? = null
        for (attempt in 0 until 6) {
            delay(4_000)
            web.evaluateJavascript(YANDEX_STEP_JS, null)
            delay(2_000)
            parsed = evaluate(web, "document.body.innerText")?.let(YandexRoute::parse)
            if (parsed != null) break
        }
        if (parsed == null) {
            status = if (summary == null) R.string.route_yandex_failed else R.string.route_yandex_stale
            return@LaunchedEffect
        }
        summary = parsed
        updated = now()
        status = null
        // Остановка первой посадки — из данных маршрута в странице, выбранного варианта (сборка 71: первый stop__N
        // страницы принадлежит варианту №0 — расписание бралось у чужой остановки, 17:44 против 17:55); не нашлось —
        // первый stop__N, как раньше; иначе выбранная родителем на карте
        val leg0 = parsed.legs.firstOrNull()
        val pageData = evaluate(web, RouteBoarding.PAGE_JS)
        val boarding = RouteBoarding.pick(RouteBoarding.variants(pageData), variant, leg0?.stop, leg0?.number)
        // Путь для своей карты (сборка 83) — остановки поездок того же варианта
        shape = RouteShape.legs(pageData, boarding?.stopId, variant)
        // Сборка 72: остановка, выбранная родителем, — раньше первого stop__ страницы (тот может быть чужим)
        val firstId = boarding?.stopId ?: stop?.stopId
            ?: evaluate(web, "(document.documentElement.innerHTML.match(/stop__\\d+/)||[''])[0]").orEmpty()
        Log.w(TAG, "посадка: вариант $variant, ${leg0?.stop} → $firstId" + (boarding?.let { " «${it.name}» ${it.departure} ${it.lines}" } ?: " (не из данных маршрута)"))
        parsed.legs.firstOrNull()?.let { if (firstId.isNotEmpty()) stopIds[it.stop] = firstId }
        if (noMap) {
            // Карта не нужна — страница маршрута закрывается, память освобождается; прибытие — из второго окна
            web.stopLoading()
            web.loadUrl("about:blank")
        } else {
            web.evaluateJavascript(SHOW_MAP_JS, null)
            delay(1_500)
            web.evaluateJavascript(HIDE_PANELS_JS, null)
        }
        // Точка остановки посадки — для «сколько идти» от места телефона; посадка — та, что выбрал родитель, —
        // её точка уже есть (from)
        val firstPoint = when {
            stop != null && firstId == stop.stopId -> from
            boarding != null && boarding.stopId == firstId -> boarding.lat to boarding.lon
            else -> stopPoint(stopWeb, firstId.ifEmpty { null })
        }
        legPoints = mapOf(0 to (firstPoint ?: from))
        while (true) {
            // Время пешком — от свежей точки телефона (не старше 2 мин); нет её — строка без времени
            walk = if (granted && PhoneLocation.enabled(context)) {
                WalkToStop.estimate(PhoneLocation.fix(context), firstPoint?.first, firstPoint?.second)
            } else null
            val next = HashMap<Int, Arrival>()
            parsed.legs.forEachIndexed { i, leg ->
                val known = stopIds[leg.stop]
                val a = if (known != null) arrivalAt(stopWeb, known, leg.number, leg.direction, strict = false)
                else findTransfer(stopWeb, leg.stop, from, leg.number, leg.direction)?.let { (id, a) -> stopIds[leg.stop] = id; a }
                if (a != null) next[i] = a
                arrivals = HashMap(arrivals).apply { if (a != null) put(i, a) }
            }
            arrivals = next
            // Точки остановок пересадки — один раз, когда номер остановки стал известен
            parsed.legs.forEachIndexed { i, leg ->
                val id = stopIds[leg.stop]
                if (i > 0 && id != null && i !in legPoints) stopPoint(stopWeb, id)?.let { p -> legPoints = legPoints + (i to p) }
            }
            // Расписание на день — один раз на посадку и только в лёгком виде (в полном виде экран не меняется)
            // Сборка 73: и в полном виде — «Следующие» карточки остановки бывают пусты (у «Поселок Юбилейный» в данных
            // карточки один ближайший рейс 311), а пользователь хочет видеть, какие автобусы будут позже
            parsed.legs.forEachIndexed { i, leg ->
                val id = stopIds[leg.stop]
                if (id != null && i !in timetables) timetables = HashMap(timetables).apply { put(i, timetableAt(stopWeb, id, leg.number, leg.direction)) }
            }
            updated = now()
            delay(60_000)
        }
    }
    // Поиск автобуса первой поездки — как только известны линия и остановка посадки; дальше раз в 15 с.
    // Открытая кнопкой карта переводится к автобусу, когда он уехал от центра дальше 400 м
    val line0 = arrivals[0]?.line.orEmpty()
    val point0 = legPoints[0]
    val number0 = summary?.legs?.firstOrNull()?.number
    // Сборка 88 (пожелание пользователя 16.11.2026): школа на карте; ребёнок видит себя живьём (GPS раз в 3 с) и след
    // пути; ушёл от остановки посадки больше чем на 100 м за минуту — «Ты идёшь не туда». На телефоне родителя —
    // дети из отслеживания (их телефон присылает место раз в минуту в дороге)
    val parent = settings.mestoRole == by.semya.domashka.core.settings.Settings.MESTO_PARENT
    val school = remember(settings.startStop) {
        stops.firstOrNull { it.name.contains("школ", ignoreCase = true) }?.let { by.semya.domashka.core.mesto.Point(it.lat, it.lon) }
    }
    var live by remember { mutableStateOf<by.semya.domashka.core.mesto.Point?>(null) }
    var trail by remember { mutableStateOf<List<by.semya.domashka.core.mesto.Point>>(emptyList()) }
    var walkState by remember { mutableStateOf<WalkWatch.State?>(null) }
    LaunchedEffect(granted, point0, parent) {
        live = null; trail = emptyList(); walkState = null
        if (!granted || parent) return@LaunchedEffect
        val watch = point0?.let { WalkWatch(by.semya.domashka.core.mesto.Point(it.first, it.second)) }
        PhoneLocation.updates(context).collect { fix ->
            val p = by.semya.domashka.core.mesto.Point(fix.lat, fix.lon)
            val acc = fix.accuracyM
            if (acc == null || acc <= WalkWatch.MAX_ACC_M) live = p
            if (watch != null) {
                watch.add(android.os.SystemClock.elapsedRealtime() - fix.ageMs, p, fix.accuracyM)?.let { walkState = it }
                trail = watch.trail
            }
        }
    }
    var kidsOnMap by remember { mutableStateOf<List<KidOnMap>>(emptyList()) }
    LaunchedEffect(parent) {
        if (!parent) { kidsOnMap = emptyList(); return@LaunchedEffect }
        fun show(list: List<by.semya.domashka.core.mesto.Mesto>) {
            kidsOnMap = list.filter { it.lat.isFinite() && it.lon.isFinite() && !(it.lat == 0.0 && it.lon == 0.0) }
                .map {
                    val now = System.currentTimeMillis()
                    KidOnMap(it.name, by.semya.domashka.core.mesto.Point(it.lat, it.lon),
                        by.semya.domashka.core.mesto.ChildWindow.fixTime(it.at, now, java.time.ZoneId.systemDefault()))
                }
        }
        show(by.semya.domashka.mesto.MestoHub.kids.value)
        val repo = by.semya.domashka.mesto.MestoHub.repo(context, settings) ?: return@LaunchedEffect
        while (true) {
            runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repo.readAll() } }
                .onSuccess { by.semya.domashka.mesto.MestoHub.setKids(it); show(it) }
                .onFailure { Log.w(TAG, "места детей не прочитаны: ${it.message}") }
            delay(30_000)
        }
    }
    LaunchedEffect(line0, point0, busAsk) {
        bus = null
        lineBuses = emptyList()
        busSearched = false
        busFull = false
        scanStep = 0
        // Слабый телефон: пока не нажали «Где 311?» — не искать
        if (lowEnd && busAsk == 0) { busWeb.stopLoading(); busWeb.loadUrl("about:blank"); return@LaunchedEffect }
        val url = BusOnMap.url(line0, point0?.first, point0?.second) ?: return@LaunchedEffect
        val stopP = point0?.let { by.semya.domashka.core.mesto.Point(it.first, it.second) } ?: return@LaunchedEffect
        // По кнопке (сборка 80, «где движется автобус по своему маршруту») — 9 участков ≈33×33 км вокруг остановки;
        // фоном на сильном телефоне — один участок у остановки. Подъезжающий нашёлся — дальше не искать
        // Сборка 86: и вдоль линии за выходом и за посадкой — до конечных (автобус на конечной тоже виден)
        val exitP = shape.firstOrNull()?.stops?.lastOrNull()?.let { by.semya.domashka.core.mesto.Point(it.lat, it.lon) }
        val centers = if (busAsk > 0) BusLocator.lineCenters(stopP, exitP) else listOf(stopP)
        val parts = ArrayList<List<BusLocator.Bus>>()
        var answered = 0
        // Сборка 85: просматриваются все участки — показать все автобусы линии, в какую бы сторону они ни ехали
        for ((k, c) in centers.withIndex()) {
            scanStep = k + 1; scanTotal = centers.size
            val list = windowBuses(busWeb, line0, c) ?: continue
            answered++
            parts += list
        }
        scanStep = 0
        val all = BusLocator.merge(parts)
        val found = BusLocator.pick(all, stopP, number0)
        Log.w(
            TAG, "поиск $number0 у ${stopP.lat},${stopP.lon}: участков ${parts.size}/${centers.size}, ответили $answered, " +
                "автобусов ${all.size}" +
                (if (all.isNotEmpty()) " [" + all.groupingBy { it.number }.eachCount().entries.joinToString { "${it.key}×${it.value}" } + "]" else "") +
                ", выбран — " + (found?.let {
                    "${it.number} в ${by.semya.domashka.core.mesto.Geo.describe(by.semya.domashka.core.mesto.Geo.distanceM(it.now, stopP))}, " +
                        BusLocator.heading(it, stopP)
                } ?: "нет"),
        )
        bus = found
        lineBuses = all.filter { number0 == null || it.number.isEmpty() || it.number.equals(number0, ignoreCase = true) }
        busFull = busAsk > 0
        busSearched = true
        if (lowEnd && busAsk == 0) {
            // Разово: окно поиска закрывается, память освобождается
            busWeb.stopLoading()
            busWeb.loadUrl("about:blank")
            return@LaunchedEffect
        }
        // Слежение (сборка 85, «обновление раз в 3 секунды»): окно поиска открывается у автобуса (нет — у остановки) и
        // остаётся открытым — страница Яндекса сама повторяет запрос автобусов, приложение читает её ответ раз в 3 с.
        // Страница перезагружается, только когда автобус ушёл от центра окна дальше [RECENTER_M] или долго не виден
        var center = found?.now ?: stopP
        windowBuses(busWeb, line0, center)
        var misses = 0
        while (true) {
            delay(3_000)
            val list = BusLocator.parse(evaluate(busWeb, "window.__dmVeh||''"))
                .filter { number0 == null || it.number.isEmpty() || it.number.equals(number0, ignoreCase = true) }
            val b0 = bus
            // Подъезжающий важнее; нет — тот же автобус; нет — любой автобус линии
            val next = BusLocator.approaching(list, stopP, number0)
                ?: b0?.let { b -> list.firstOrNull { it.id == b.id } } ?: BusLocator.pick(list, stopP, number0)
            if (next == null) {
                misses++
                if (misses % 10 == 0) { center = stopP; windowBuses(busWeb, line0, center) } // 30 с не видно — к остановке
                if (misses >= 20) { bus = null; lineBuses = emptyList() }
                continue
            }
            misses = 0
            bus = next
            lineBuses = list
            if (by.semya.domashka.core.mesto.Geo.distanceM(center, next.now) > RECENTER_M) {
                center = next.now
                windowBuses(busWeb, line0, center)
            }
        }
    }
    // Разрешение нужно и при выборе остановки родителя: «сколько идти до остановки» — от места телефона (сборка 66)
    LaunchedEffect(choice) {
        if (!granted) ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    ScreenFrame(title = stringResource(R.string.route_title), onBack = onBack, scrollable = false) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (stops.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    stops.forEachIndexed { i, s ->
                        FromChip("🚏 " + s.name.ifBlank { stringResource(R.string.route_stop_default) }, choice == i) { choice = i; summary = null }
                    }
                    FromChip(stringResource(R.string.route_from_here_short), choice == -1) { choice = -1; summary = null }
                }
            } else {
                Text(stringResource(R.string.route_from_here), style = MaterialTheme.typography.titleMedium)
            }
            status?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error) }
            walkState?.takeIf { it.wrong }?.let { w ->
                Text(
                    WalkWatch.warning(summary?.legs?.firstOrNull()?.stop.orEmpty(), w.distM),
                    Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xFFE03C31), androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).padding(10.dp),
                    color = androidx.compose.ui.graphics.Color.White, fontSize = 20.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                )
            }
            // Сведения — сверху, прокручиваются; под ними своя карта: путь, остановки, дом, автобус (сборка 84)
            Column(Modifier.fillMaxWidth().weight(1.1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (summary != null) busMissing?.let { Text(stringResource(R.string.route_bus_missing, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                summary?.let { RouteCards(it, arrivals, walk, bus, busSearched, point0, busFull) }
                summary?.let { DayTimetable(it, timetables) }
                updated?.let { Text(stringResource(R.string.route_updated, it), style = MaterialTheme.typography.bodySmall) }
            }
            RouteMap(
                shape, fromPoint, by.semya.domashka.core.mesto.MestoJson.parsePoint(settings.homePoint),
                point0?.let { by.semya.domashka.core.mesto.Point(it.first, it.second) }, bus, lineBuses, busAsk,
                Modifier.fillMaxWidth().weight(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                school = school, live = live, trail = trail, wrong = walkState?.wrong == true, kids = kidsOnMap,
            )
            // Окна Яндекса — только источник сведений, на экране по 1 px.
            // zIndex(-1): окна Яндекса рисуются ПЕРВЫМИ, остальное — поверх. Сборка 56 на телефоне Ивана: пусто всё,
            // что нарисовано до окна — окно WebView на этом телефоне затирает уже нарисованное
            AndroidView({ web }, Modifier.fillMaxWidth().height(1.dp).zIndex(-1f).clipToBounds())
            AndroidView({ stopWeb }, Modifier.fillMaxWidth().height(1.dp).zIndex(-1f).clipToBounds())
            // Окно поиска автобуса: по размеру — большое (видимая область карты ≈11×11 км), на экране — 1 px
            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().height(1.dp).zIndex(-1f).clipToBounds()) {
                val px = BusOnMap.FINDER_PX
                AndroidView({ busWeb }, Modifier.wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(with(androidx.compose.ui.platform.LocalDensity.current) { px.toDp() }))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ busView = false; busAsk = 0; refresh++ }, Modifier.weight(1f).heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.route_refresh), fontSize = 17.sp)
                }
                // «Где 311?» (сборка 84): поиск автобуса первой поездки по всему маршруту и слежение; карта — к автобусу
                summary?.legs?.firstOrNull()?.let { l ->
                    if (point0 != null && line0.isNotEmpty()) Button({ busAsk++ }, Modifier.weight(1f).heightIn(min = 56.dp)) {
                        val looking = busAsk > 0 && scanStep > 0
                        Text(
                            if (looking) stringResource(R.string.route_looking_bus_step, l.number, scanStep, scanTotal)
                            else stringResource(R.string.route_where_bus, l.number),
                            fontSize = 17.sp,
                        )
                    }
                }
            }
            if (stop == null && !granted) {
                OutlinedButton({ ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) },
                    Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                    Text(stringResource(R.string.route_allow_location), fontSize = 18.sp)
                }
            }
        }
        }
    }
}

@Composable
private fun FromChip(text: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(text, fontSize = 18.sp) }, modifier = Modifier.heightIn(min = 48.dp))
}

private fun now(): String = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

/** Точки остановок по номеру Яндекса — на время работы приложения (карточка грузится один раз). */
private val stopPoints = HashMap<String, Pair<Double, Double>>()

/**
 * Начало маршрута — точка самой остановки из её карточки (сборка 60): точка, поставленная родителем на карте, может
 * лежать в стороне, и Яндекс ведёт пешком в обход. Нет номера или карточка не ответила — null (берётся точка родителя).
 */
private suspend fun stopPoint(web: WebView, stopId: String?): Pair<Double, Double>? {
    val id = stopId ?: return null
    stopPoints[id]?.let { return it }
    web.loadUrl(StopArrivals.cardUrl(id))
    for (attempt in 0 until 6) {
        delay(3_000)
        val p = StopArrivals.coordinates(evaluate(web, STOP_POINT_JS))
        if (p != null) { stopPoints[id] = p; Log.i(TAG, "точка остановки $id из карточки"); return p }
    }
    Log.i(TAG, "точка остановки $id не найдена: " + evaluate(web, STOP_POINT_DIAG_JS).orEmpty().take(400))
    return null
}

/** Прибытие маршрута [number] на остановку [stopId] по её карточке; null — карточка не ответила или маршрута нет. */
private suspend fun arrivalAt(web: WebView, stopId: String, number: String, direction: String?, strict: Boolean): Arrival? {
    web.loadUrl(StopArrivals.cardUrl(stopId))
    for (attempt in 0 until 4) {
        delay(4_000)
        val all = StopArrivals.parse(evaluate(web, ARRIVALS_JS))
        if (all.isNotEmpty()) {
            val a = StopArrivals.pick(all, number, direction, strict)
            // Сборка 73: в журнал предупреждением (прошивка не пропускает Log.i выпускной сборки)
            Log.w(TAG, "прибытие $number на $stopId: " + (a?.let { "«${it.first}» live=${it.live} next=«${it.next}» → ${it.direction}" }
                ?: "нет среди ${all.joinToString { it.number + "→" + it.direction }}".take(300)))
            return a
        }
    }
    Log.w(TAG, "прибытие $number на $stopId: карточка пуста")
    return null
}

/**
 * Рейсы маршрута [number] на остановке [stopId] на сегодня — вкладка «Расписание» карточки остановки. Данные — из
 * перехваченного ответа вкладки, иначе — из её вёрстки; пусто — Яндекс не дал (строки под карточкой не будет).
 */
private suspend fun timetableAt(web: WebView, stopId: String, number: String, direction: String?): List<Departure> {
    web.loadUrl(StopTimetable.url(stopId))
    var rows = emptyList<Departure>()
    for (attempt in 0 until 10) {
        delay(4_000)
        // Сборка 59: в окне карточка открывается свёрнутой и вкладка не строится (13.11.2026 на телефоне: 0 рейсов) —
        // нажать «Расписание», как сделал бы человек; страница сама запросит расписание (проверено: 5 рейсов 311)
        if (attempt < 3) web.evaluateJavascript(TIMETABLE_OPEN_JS, null)
        val data = StopTimetable.parseData(evaluate(web, "window.__dmTt||''"), number, direction)
        if (data.isNotEmpty()) { Log.w(TAG, "расписание $number на $stopId: ${data.size} рейсов (данные вкладки)"); return data }
        rows = StopTimetable.parseRows(evaluate(web, TIMETABLE_ROWS_JS), number, direction)
        // Вёрстка — только если перехват не сработал за отведённое время: в ней может быть не весь день
        if (rows.isNotEmpty() && attempt >= 8) break
    }
    Log.w(TAG, "расписание $number на $stopId: ${rows.size} рейсов (вёрстка вкладки)")
    if (rows.isEmpty()) Log.i(TAG, "расписание $number, страница: " + evaluate(web, TIMETABLE_DIAG_JS).orEmpty().take(1500))
    return rows
}

/** «Ещё сегодня: 13:49, 14:35, …» под карточкой; ближайший рейс выделен. Ушедшие не показываются; нет рейсов — нет строки. */
@Composable
private fun DayTimetable(r: RouteSummary, timetables: Map<Int, List<Departure>>, max: Int = Int.MAX_VALUE) {
    val nowSec = System.currentTimeMillis() / 1000
    val clock = LocalTime.now()
    r.legs.forEachIndexed { i, l ->
        val left = StopTimetable.upcoming(timetables[i].orEmpty(), nowSec, clock).take(max)
        if (left.isEmpty()) return@forEachIndexed
        val head = (if (r.legs.size > 1) "🚌 ${l.number}. " else "") + stringResource(R.string.route_today_more) + " "
        Text(
            buildAnnotatedString {
                append(head)
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)) { append(left.first().time) }
                if (left.size > 1) append(", " + left.drop(1).joinToString(", ") { it.time })
            },
            fontSize = 18.sp,
        )
    }
}

/**
 * Остановка пересадки: на странице маршрута её номера нет, поэтому — поиск «остановка <название>» у начала пути.
 * Одноимённых остановок обычно две (по разные стороны дороги): берётся та, где маршрут идёт в нужную сторону.
 */
private suspend fun findTransfer(web: WebView, name: String, near: Pair<Double, Double>, number: String, direction: String?): Pair<String, Arrival>? {
    web.loadUrl(StopSearch.url(name, near))
    var found = emptyList<by.semya.domashka.core.route.FoundStop>()
    for (attempt in 0 until 4) {
        delay(4_000)
        found = StopSearch.named(StopSearch.parse(evaluate(web, STOP_SEARCH_JS)), name, near)
        if (found.isNotEmpty()) break
    }
    var loose: Pair<String, Arrival>? = null
    for (c in found.take(3)) {
        arrivalAt(web, c.id, number, direction, strict = true)?.let { return c.id to it }
        if (loose == null) arrivalAt(web, c.id, number, direction, strict = false)?.let { loose = c.id to it }
    }
    return loose
}

/** Что делать — коротко: куда идти, какой автобус, через сколько подойдёт (живое прибытие), где выходить, когда дома. */
@Composable
private fun RouteCards(
    r: RouteSummary,
    arrivals: Map<Int, Arrival>,
    walk: WalkToStop.Walk?,
    bus: BusLocator.Bus? = null,
    busSearched: Boolean = false,
    stopPoint: Pair<Double, Double>? = null,
    busFull: Boolean = false,
) {
    // Не найден: после поиска по всему маршруту — «на линии не видно», после поиска у остановки — «нажмите кнопку»
    val notFound = if (busFull) R.string.route_bus_none_line else R.string.route_bus_not_near
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            r.legs.firstOrNull()?.let { first ->
                // Сборка 66: время — от места, где телефон сейчас (не из маршрута Яндекса: он мог начинаться у остановки
                // родителя или у старой точки); нет свежей точки — без времени
                Text(
                    stringResource(R.string.route_walk, first.stop) + (walk?.let { " — " + WalkToStop.describe(it) } ?: ""),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (walk != null) FontWeight.Bold else FontWeight.Normal,
                )
            }
            r.legs.forEachIndexed { i, l ->
                if (i > 0) Text(stringResource(R.string.route_transfer, l.stop), style = MaterialTheme.typography.bodyLarge)
                Text("🚌 ${l.number}" + (l.direction?.let { " → $it" } ?: ""), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                // Сборка 71: расписание остановки, в котором нет времени посадки по маршруту, — о другой остановке; не
                // показывать его, остаётся одно время — из маршрута (снимок 13.11.2026: «Подойдёт в 17:44» и «в 17:55»)
                val a = arrivals[i]?.takeUnless { !it.live && !RouteBoarding.agree(it.first, it.next, l.departure) }
                // Сборка 70 (путаница с расписанием, 13.11.2026): найден сам автобус — он главная строка
                // («🚌 311 едет к тебе: 890 м, ≈ 2 мин»), прибытие Яндекса и расписание — мелко ниже
                val b = if (i == 0 && stopPoint != null) bus else null
                if (b != null) {
                    Text(
                        BusLocator.describe(l.number, b, by.semya.domashka.core.mesto.Point(stopPoint!!.first, stopPoint.second)),
                        fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    )
                    if (a != null) {
                        val small = if (a.live) stringResource(R.string.route_live, a.first)
                        else stringResource(R.string.route_sched_list, listOf(a.first, a.next).filter { it.isNotBlank() }.joinToString(", "))
                        Text(small, style = MaterialTheme.typography.bodyMedium)
                        if (a.live && a.next.isNotEmpty()) Text(stringResource(R.string.route_next, a.next), style = MaterialTheme.typography.bodyMedium)
                    }
                } else if (a != null) {
                    val head = when {
                        a.live -> stringResource(R.string.route_live, a.first)
                        CLOCK.matches(a.first) -> stringResource(R.string.route_sched_at, a.first)
                        else -> stringResource(R.string.route_sched_in, a.first)
                    }
                    Text(head, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    // Где автобус сейчас (сборка 68) — первая поездка; не найден, а время по расписанию — сказать прямо
                    if (i == 0 && stopPoint != null && busSearched) Text(
                        stringResource(if (a.live || busFull) notFound else R.string.route_bus_not_seen_sched, l.number),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (a.next.isNotEmpty()) Text(stringResource(R.string.route_next, a.next), style = MaterialTheme.typography.bodyMedium)
                } else if (i == 0 && stopPoint != null && busSearched) {
                    Text(stringResource(notFound, l.number), style = MaterialTheme.typography.bodyMedium)
                }
                val sched = listOfNotNull(
                    l.departure?.let { stringResource(R.string.route_at, it) },
                    l.wait?.let { stringResource(R.string.route_in, it) },
                ).joinToString(" · ")
                if (sched.isNotEmpty()) {
                    val minor = a != null || b != null
                    Text(
                        (if (minor) stringResource(R.string.route_by_schedule) + " " else "") + sched,
                        style = if (minor) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                        fontWeight = if (minor) FontWeight.Normal else FontWeight.Bold,
                        color = if (minor) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                    )
                }
                l.runsFrom?.let { Text(stringResource(R.string.route_runs_from, it), style = MaterialTheme.typography.bodyMedium) }
                l.exitStop?.let { e ->
                    Text(
                        stringResource(R.string.route_exit, e) + (l.stops?.let { " " + stringResource(R.string.route_stops, it) } ?: ""),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            r.arrival?.let { Text(stringResource(R.string.route_home_at, it), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/** «13:38» — прибытие по часам, а не «через N мин» (снимок 29.10.2026: было «Подойдёт через 13:38»). */
private val CLOCK = Regex("\\d{1,2}:\\d{2}")

/** Значение выражения JS строкой; null — нет. */
/**
 * Автобусы линии [line] в окне поиска у точки [c] (сборка 80): страница линии открывается приближенной к точке, ответ
 * Яндекса с автобусами ждётся до 8 с. null — ответа не было (страница не загрузилась, нет сети).
 */
private suspend fun windowBuses(w: WebView, line: String, c: by.semya.domashka.core.mesto.Point): List<BusLocator.Bus>? {
    val u = BusOnMap.url(line, c.lat, c.lon) ?: return null
    evaluate(w, "window.__dmVeh=''")
    w.loadUrl(u)
    repeat(8) {
        delay(1_000)
        val raw = evaluate(w, "window.__dmVeh||''").orEmpty()
        if (raw.isNotEmpty()) return BusLocator.parse(raw)
    }
    return null
}

private suspend fun evaluate(web: WebView, js: String): String? = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
    web.evaluateJavascript(js) { raw -> if (cont.isActive) cont.resume(decodeJsString(raw)) { } }
}

/** Убрать предложения открыть приложение и про куки, раскрыть «Подробности» первого маршрута. */
private const val YANDEX_STEP_JS = """(function(){
function clickText(t){var all=document.querySelectorAll('button,a,div,span');for(var i=0;i<all.length;i++){var e=all[i];
if(e.children.length<=2&&(e.innerText||'').trim()===t){e.click();return true;}}return false;}
clickText('Остаться в браузере');clickText('Allow essential cookies');clickText('Разрешить необходимые');
if((document.body.innerText||'').indexOf('Подробный маршрут')<0)clickText('Подробности');})()"""

/** Убрать предложения открыть приложение и про куки — без «Подробностей»: сначала выбирается вариант маршрута. */
private const val YANDEX_STEP_JS_NO_DETAILS = """(function(){
function clickText(t){var all=document.querySelectorAll('button,a,div,span');for(var i=0;i<all.length;i++){var e=all[i];
if(e.children.length<=2&&(e.innerText||'').trim()===t){e.click();return true;}}return false;}
clickText('Остаться в браузере');clickText('Allow essential cookies');clickText('Разрешить необходимые');})()"""

/** Варианты маршрута: строки каждой карточки (время, «На автобусе 323», «323», «413»…), по порядку — это номер rtn. */
private const val VARIANTS_JS = """(function(){return JSON.stringify([].slice.call(document.querySelectorAll('.route-snippet-view')).map(function(v){
return (v.innerText||'').split('\n').map(function(x){return x.trim();}).filter(function(x){return x;});}));})()"""

/** После разбора — показать карту маршрута. */
private const val SHOW_MAP_JS = """(function(){var all=document.querySelectorAll('button,a,div,span');
for(var i=0;i<all.length;i++){var e=all[i];if(e.children.length<=2&&(e.innerText||'').trim()==='Показать карту'){e.click();return;}}})()"""

/** Вернуть панели Яндекса (ребёнок открыл на карте остановку или место). */
private const val SHOW_PANELS_JS = """(function(){var st=document.getElementById('domashka-hide');if(st)st.remove();})()"""

/** После разбора — убрать панель маршрутов и строку поиска Яндекса: на экране остаётся карта с маршрутом. */
private const val HIDE_PANELS_JS = """(function(){var st=document.getElementById('domashka-hide');if(!st){st=document.createElement('style');st.id='domashka-hide';
st.textContent='.sidebar-container,.sidebar-view,.header-view,.header-view__search{display:none!important}';document.head.appendChild(st);}})()"""

/** Карточка остановки: по каждому маршруту номер, направление, первое прибытие, живое ли оно, следующие. */
private const val ARRIVALS_JS = """(function(){var rows=[];document.querySelectorAll('.masstransit-vehicle-snippet-view').forEach(function(li){
var n=li.querySelector('.masstransit-vehicle-snippet-view__main-text'),d=li.querySelector('.masstransit-vehicle-snippet-view__vehicle-bottom-info'),
t=li.querySelector('.masstransit-prognoses-view__title'),tt=li.querySelector('.masstransit-prognoses-view__title-text'),nx=li.querySelector('.masstransit-prognoses-view__time'),a=li.querySelector('a.masstransit-vehicle-snippet-view__name');
rows.push({n:n?n.innerText.trim():'',d:d?d.innerText.trim():'',t:tt?tt.innerText.trim():(t?t.innerText.trim():''),live:!!(t&&String(t.className).indexOf('_live')>=0),next:nx?nx.innerText.trim():'',h:a?a.getAttribute('href'):''});});
return JSON.stringify(rows);})()"""

/**
 * Перехват ответа вкладки «Расписание» (адрес с «imetable», в ответе «transports») — в window.__dmTt.
 * Страница его не замечает: ответ отдаётся ей как обычно.
 */
private const val TIMETABLE_HOOK_JS = """(function(){if(window.__dmTtHook)return;window.__dmTtHook=1;
window.__dmUrls=[];
function keep(u,t){try{if(window.__dmUrls.length<40&&String(u||'').indexOf('/maps/api/')>=0)window.__dmUrls.push(String(u).slice(0,90));if(String(u||'').indexOf('imetable')>=0&&typeof t==='string'&&t.indexOf('transports')>=0)window.__dmTt=t;}catch(e){}}
var f=window.fetch;if(f)window.fetch=function(i,o){var u=typeof i==='string'?i:(i&&i.url);keep(u,'');var p=f.apply(this,arguments);
try{if(String(u||'').indexOf('imetable')>=0)p.then(function(r){r.clone().text().then(function(t){keep(u,t);});}).catch(function(){});}catch(e){}return p;};
var X=window.XMLHttpRequest&&XMLHttpRequest.prototype;if(X){var op=X.open,sd=X.send;X.open=function(m,u){this.__dmU=u;return op.apply(this,arguments);};
X.send=function(){var x=this;try{x.addEventListener('load',function(){try{keep(x.__dmU,(x.responseType===''||x.responseType==='text')?x.responseText:JSON.stringify(x.response));}catch(e){}});}catch(e){}
return sd.apply(this,arguments);};}})()"""

/** Вёрстка вкладки «Расписание»: номер, направление, время (`masstransit-timetable-view__time`) каждого рейса. */
private const val TIMETABLE_ROWS_JS = """(function(){var rows=[];document.querySelectorAll('.masstransit-timetable-view__transports .masstransit-vehicle-snippet-view').forEach(function(li){
var n=li.querySelector('.masstransit-vehicle-snippet-view__main-text'),d=li.querySelector('.masstransit-vehicle-snippet-view__vehicle-bottom-info'),t=li.querySelector('.masstransit-timetable-view__time');
rows.push({n:n?n.innerText.trim():'',d:d?d.innerText.trim():'',t:t?t.innerText.trim():''});});return JSON.stringify(rows);})()"""

/** Нажать «Расписание» на карточке остановки (кнопка действий или вкладка). */
private const val TIMETABLE_OPEN_JS = """(function(){if(document.querySelector('.masstransit-timetable-view'))return 'есть';
var b=document.querySelector('.action-button-view._type_timetable button');if(b){b.click();return 'кнопка';}
var all=document.querySelectorAll('button,div,span,a');for(var i=0;i<all.length;i++){var e=all[i];
if(e.children.length<=2&&(e.innerText||'').trim()==='Расписание'){e.click();return 'текст';}}return 'нет';})()"""

/** Что на странице, если расписания нет: перехват, запросы, блоки вкладки, начало текста. */
private const val TIMETABLE_DIAG_JS = """(function(){return JSON.stringify({hook:!!window.__dmTtHook,tt:(window.__dmTt||'').length,
urls:window.__dmUrls||[],view:document.querySelectorAll('.masstransit-timetable-view').length,
snip:document.querySelectorAll('.masstransit-vehicle-snippet-view').length,url:location.href.slice(0,120),
text:(document.body.innerText||'').replace(/\s+/g,' ').slice(0,500)});})()"""

/** Почему точки нет: адрес, размер страницы, где в ней «masstransitStop». */
private const val STOP_POINT_DIAG_JS = """(function(){var h=document.documentElement.innerHTML,i=h.indexOf('masstransitStop');
return location.href.slice(0,100)+' | '+h.length+' | '+(i<0?'нет':h.substr(i,160));})()"""

/** Кусок состояния карточки остановки с её точкой. */
private const val STOP_POINT_JS = """(function(){var m=document.documentElement.innerHTML.match(/"masstransitStop":\{"id":"[^"]*","coordinates":\[[-0-9.]+,[-0-9.]+\]/);return m?m[0]:'';})()"""

private const val TAG = "DomashkaRoute"

/** Автобус ушёл от центра окна поиска дальше этого (м) — окно открывается заново у него (окно ≈11 км). */
private const val RECENTER_M = 3_500.0

/** Выдача поиска остановки: номер (ссылка «masstransit[stopId]=N»), название, точка «долгота,широта» (сверено 29.10.2026). */
private const val STOP_SEARCH_JS = """(function(){var out=[];document.querySelectorAll('.search-snippet-view').forEach(function(s){var a=s.querySelector('a[href*="stopId"]');
var h=a?decodeURIComponent(a.getAttribute('href')):'';var m=/stopId\]=(\d+)/.exec(h);var t=s.querySelector('.search-business-snippet-view__title');
var c=s.querySelector('[data-coordinates]');if(m)out.push({id:m[1],name:t?t.textContent.trim():'',ll:c?c.getAttribute('data-coordinates'):''});});
return JSON.stringify(out);})()"""
