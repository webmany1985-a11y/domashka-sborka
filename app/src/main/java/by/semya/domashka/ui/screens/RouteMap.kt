package by.semya.domashka.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.drawable.BitmapDrawable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import by.semya.domashka.core.mesto.Geo
import by.semya.domashka.core.mesto.Point
import by.semya.domashka.core.route.Arrival
import by.semya.domashka.core.route.BusLocator
import by.semya.domashka.core.route.BusTrack
import by.semya.domashka.core.route.RouteShape
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polyline

/**
 * Своя карта экрана «Домой» (сборки 83–84, пожелание пользователя 16.11.2026: «полностью свою карту местности… и
 * маршрут, и 311 — на одной карте»; «Яндекс-карту убрать вообще»). OpenStreetMap (osmdroid), без Яндекса в окне. На
 * ней: путь автобуса через все остановки поездок, пешие отрезки пунктиром, посадка 🚏, выход 🏁, дом 🏠, откуда идёт
 * ребёнок 🧒 и сам автобус 🚌 — где он сейчас, по ответу страницы Яндекса ([BusLocator]). [focus] вырос (нажали
 * «Где 311?») — карта показывает автобус и остановку вместе, как только автобус известен.
 */
private const val ROUTE_COLOR = 0xFF1FB5A8.toInt()
/** Цвет автобуса (сборка 87, пожелание пользователя): к дому — синий, к школе — красный, стоит — серый. */
private const val BUS_HOME = 0xFF2D6CDF.toInt()
private const val BUS_SCHOOL = 0xFFE03C31.toInt()
private const val BUS_GRAY = 0xFF7A808A.toInt()
/** С этого приближения видны подписи остановок. */
private const val LABEL_ZOOM = 14.0
private const val WALK_COLOR = 0xFF8A8F98.toInt()
/** След пройденного пути ребёнка и линия «не туда» (сборка 88). */
private const val TRAIL_COLOR = 0xAA7B4FD6.toInt()
private const val WRONG_COLOR = 0xFFE03C31.toInt()

@Composable
internal fun RouteMap(
    shape: List<RouteShape.Leg>, from: Pair<Double, Double>?, home: Point?, stop: Point?,
    bus: BusLocator.Bus?, others: List<BusLocator.Bus>, focus: Int, modifier: Modifier,
    school: Point? = null, live: Point? = null, trail: List<Point> = emptyList(), wrong: Boolean = false,
    kids: List<KidOnMap> = emptyList(),
) {
    val context = LocalContext.current
    val map = remember {
        Configuration.getInstance().apply {
            userAgentValue = context.packageName // правила OpenStreetMap: свой User-Agent
            // Сборка 86 (решение пользователя 16.11.2026): участки карты — в постоянной папке приложения, а не в
            // кэше, который Android чистит сам при нехватке памяти; предел 100 МБ, сверх — старые удаляются до 80 МБ
            osmdroidBasePath = java.io.File(context.filesDir, "osmdroid")
            osmdroidTileCache = java.io.File(osmdroidBasePath, "tiles")
            tileFileSystemCacheMaxBytes = 100L * 1024 * 1024
            tileFileSystemCacheTrimBytes = 80L * 1024 * 1024
        }
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 9.0
            maxZoomLevel = 19.0
            controller.setZoom(13.0)
        }
    }
    // Сборка 88: ребёнок — живой значок со следом пройденного пути; «не туда» — красная линия к остановке посадки;
    // на телефоне родителя — места детей из отслеживания. Объекты постоянные, переставляются без перерисовки пути
    val meMarker = remember { Marker(map).apply { icon = emoji(context, "🧒", 38); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM); title = "Ты здесь"; setVisible(false) } }
    val walkLine = remember {
        Polyline(map).apply {
            outlinePaint.color = WALK_COLOR; outlinePaint.strokeWidth = 8f
            outlinePaint.pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f)
        }
    }
    val trailLine = remember { Polyline(map).apply { outlinePaint.color = TRAIL_COLOR; outlinePaint.strokeWidth = 10f; outlinePaint.strokeCap = Paint.Cap.ROUND } }
    val wrongLine = remember { Polyline(map).apply { outlinePaint.color = WRONG_COLOR; outlinePaint.strokeWidth = 12f; outlinePaint.strokeCap = Paint.Cap.ROUND; isVisible = false } }
    val kidMarkers = remember { HashMap<String, Marker>() }
    val busMarker = remember { Marker(map).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); title = "Автобус"; setInfoWindow(null) } }
    // Остальные автобусы линии (сборка 85) — значки поменьше, по id
    val otherMarkers = remember { HashMap<String, Marker>() }
    // Подписи остановок (сборка 87) — видны при приближении, чтобы при общем виде не налезали
    val stopLabels = remember { ArrayList<Marker>() }
    DisposableEffect(map) {
        fun show() { val on = map.zoomLevelDouble >= LABEL_ZOOM; stopLabels.forEach { it.setVisible(on) } }
        val l = object : org.osmdroid.events.MapListener {
            override fun onScroll(e: org.osmdroid.events.ScrollEvent?) = false
            override fun onZoom(e: org.osmdroid.events.ZoomEvent?): Boolean { show(); return false }
        }
        map.addMapListener(l)
        onDispose { map.removeMapListener(l) }
    }
    // Посадка и выход — для цвета автобуса: по ходу маршрута — к дому, против — к школе
    val boardP = shape.firstOrNull()?.stops?.firstOrNull()?.let { Point(it.lat, it.lon) } ?: stop
    val exitP = shape.lastOrNull()?.stops?.lastOrNull()?.let { Point(it.lat, it.lon) }
    fun colorOf(b: BusLocator.Bus): Int =
        if (boardP == null || exitP == null) BUS_GRAY else when (BusLocator.way(b, boardP, exitP)) {
            BusLocator.Way.HOME -> BUS_HOME
            BusLocator.Way.SCHOOL -> BUS_SCHOOL
            BusLocator.Way.STANDING -> BUS_GRAY
        }
    DisposableEffect(Unit) {
        map.onResume()
        onDispose { map.onPause(); map.onDetach() }
    }
    val boardPoint = remember { arrayOfNulls<GeoPoint>(1) }
    fun placeMe(p: Point?) {
        val b = boardPoint[0]
        if (p == null) { meMarker.setVisible(false); walkLine.setPoints(emptyList()); wrongLine.isVisible = false; return }
        val g = GeoPoint(p.lat, p.lon)
        meMarker.position = g; meMarker.setVisible(true)
        walkLine.setPoints(if (b != null) listOf(g, b) else emptyList())
        wrongLine.setPoints(if (b != null) listOf(g, b) else emptyList())
        wrongLine.isVisible = wrong && b != null
        walkLine.isVisible = !wrongLine.isVisible
    }
    // Неподвижное: путь, остановки, дом, откуда идёт
    LaunchedEffect(shape, from, home, stop, school) {
        map.overlays.clear()
        stopLabels.clear()
        val pts = ArrayList<GeoPoint>()
        val legs = shape
        legs.forEach { leg ->
            val line = leg.stops.map { GeoPoint(it.lat, it.lon) }
            map.overlays += Polyline(map).apply { setPoints(line); outlinePaint.color = ROUTE_COLOR; outlinePaint.strokeWidth = 14f; outlinePaint.strokeCap = Paint.Cap.ROUND }
            leg.stops.drop(1).dropLast(1).forEach { s ->
                map.overlays += Marker(map).apply { position = GeoPoint(s.lat, s.lon); icon = dot(context); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); title = s.name }
            }
            leg.stops.forEach { s ->
                stopLabels += Marker(map).apply {
                    position = GeoPoint(s.lat, s.lon); icon = textLabel(context, s.name)
                    setAnchor(-0.04f, 0.5f); setInfoWindow(null); setVisible(map.zoomLevelDouble >= LABEL_ZOOM)
                }
            }
            pts += line
        }
        fun walk(a: GeoPoint, b: GeoPoint) {
            map.overlays += Polyline(map).apply {
                setPoints(listOf(a, b)); outlinePaint.color = WALK_COLOR; outlinePaint.strokeWidth = 8f
                outlinePaint.pathEffect = DashPathEffect(floatArrayOf(18f, 14f), 0f)
            }
        }
        val board = legs.firstOrNull()?.stops?.firstOrNull()?.let { GeoPoint(it.lat, it.lon) } ?: stop?.let { GeoPoint(it.lat, it.lon) }
        val exit = legs.lastOrNull()?.stops?.lastOrNull()
        val me = from?.let { GeoPoint(it.first, it.second) }
        val homeP = home?.let { GeoPoint(it.lat, it.lon) }
        if (exit != null && homeP != null) walk(GeoPoint(exit.lat, exit.lon), homeP)
        map.overlays += trailLine
        map.overlays += walkLine
        map.overlays += wrongLine
        school?.let { s -> map.overlays += Marker(map).apply { position = GeoPoint(s.lat, s.lon); icon = emoji(context, "🏫", 40); setAnchor(1.0f, 1.0f); title = "Школа" }; pts += GeoPoint(s.lat, s.lon) }
        board?.let { p -> map.overlays += Marker(map).apply { position = p; icon = emoji(context, "🚏", 40); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM); title = "Посадка: ${legs.firstOrNull()?.stops?.firstOrNull()?.name ?: ""}" }; pts += p }
        exit?.let { e -> map.overlays += Marker(map).apply { position = GeoPoint(e.lat, e.lon); icon = emoji(context, "🏁", 36); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM); title = "Выходи: ${e.name}" } }
        homeP?.let { p -> map.overlays += Marker(map).apply { position = p; icon = emoji(context, "🏠", 38); setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM); title = "Дом" }; pts += p }
        me?.let { pts += it }
        boardPoint[0] = board
        placeMe(live)
        map.overlays += meMarker
        map.overlays.addAll(stopLabels)
        kidMarkers.values.forEach { map.overlays += it }
        otherMarkers.values.forEach { map.overlays += it }
        map.overlays += busMarker
        if (pts.size >= 2) map.post { runCatching { map.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts), false, 90) } }
        else pts.firstOrNull()?.let { map.controller.setCenter(it) }
        map.invalidate()
    }
    // Живое: где ребёнок сейчас, след, «не туда». Сборка 90 (пользователь: «почему два изображения Ивана»): 🧒 — только
    // живая точка телефона ребёнка; точка, от которой строится маршрут (выбранная остановка), значком не рисуется
    LaunchedEffect(live, trail, wrong) {
        trailLine.setPoints(trail.map { GeoPoint(it.lat, it.lon) })
        placeMe(live)
        map.invalidate()
    }
    // Телефон родителя: дети из отслеживания
    LaunchedEffect(kids) {
        val names = kids.map { it.name }.toSet()
        kidMarkers.keys.filter { it !in names }.forEach { n -> kidMarkers.remove(n)?.let { map.overlays.remove(it) } }
        kids.forEach { k ->
            val m = kidMarkers.getOrPut(k.name) {
                Marker(map).apply { setAnchor(Marker.ANCHOR_CENTER, 0.6f); title = k.name }
                    .also { map.overlays.add(maxOf(0, map.overlays.indexOf(busMarker)), it) }
            }
            // Сборка 91: под значком — время точки («Иван · 15:40»), чтобы было видно, что место старое
            val label = listOfNotNull(k.name, k.time).joinToString(" · ")
            if (m.snippet != label) { m.icon = kidIcon(context, label); m.snippet = label }
            m.position = GeoPoint(k.point.lat, k.point.lon)
        }
        map.invalidate()
    }
    LaunchedEffect(others, bus?.id) {
        val keep = others.filter { it.id != bus?.id }
        val ids = keep.map { it.id }.toSet()
        otherMarkers.keys.filter { it !in ids }.forEach { id -> otherMarkers.remove(id)?.let { map.overlays.remove(it) } }
        keep.forEach { b ->
            val m = otherMarkers.getOrPut(b.id) {
                Marker(map).apply { setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER); title = "Автобус ${b.number}"; setInfoWindow(null) }
                    .also { map.overlays.add(maxOf(0, map.overlays.indexOf(busMarker)), it) }
            }
            m.position = GeoPoint(b.now.lat, b.now.lon)
            val ic = busIcon(context, colorOf(b), BusLocator.bearing(b), null, 40, b.number)
            m.icon = ic.first; m.setAnchor(0.5f, ic.second)
        }
        map.invalidate()
    }
    // Автобус: значок переставляется; ушёл за край карты или нажали «Где 311?» — карта показывает автобус и остановку
    val shown = remember { intArrayOf(0) }
    LaunchedEffect(bus, focus) {
        if (bus == null) { busMarker.setVisible(false); map.invalidate(); return@LaunchedEffect }
        val p = GeoPoint(bus.now.lat, bus.now.lon)
        busMarker.position = p
        // Подпись — через сколько у остановки, если едет к ней (сборка 87)
        val label = stop?.let { s ->
            when (val st = BusTrack.state(bus, s)) {
                is BusTrack.State.Coming -> "${st.etaMin} мин"
                BusTrack.State.AtStop -> "у остановки"
                else -> null
            }
        }
        val ic = busIcon(context, colorOf(bus), BusLocator.bearing(bus), label, 56, bus.number)
        busMarker.icon = ic.first
        busMarker.setAnchor(0.5f, ic.second)
        busMarker.setVisible(true)
        if (!map.overlays.contains(busMarker)) map.overlays += busMarker
        val box = map.boundingBox
        val asked = focus > 0 && shown[0] != focus
        if (map.width > 0 && (asked || !box.contains(p))) {
            shown[0] = focus
            val both = listOfNotNull(p, stop?.let { GeoPoint(it.lat, it.lon) })
            runCatching { if (both.size >= 2) map.zoomToBoundingBox(BoundingBox.fromGeoPoints(both), true, 120) else map.controller.animateTo(p) }
        }
        map.invalidate()
    }
    AndroidView({ map }, modifier)
}

/** Значок-эмодзи для карты, [dp] — размер. */
private fun emoji(context: Context, e: String, dp: Int): BitmapDrawable {
    val px = (dp * context.resources.displayMetrics.density).toInt()
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = px * 0.82f; textAlign = Paint.Align.CENTER }
    Canvas(bmp).drawText(e, px / 2f, px / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
    return BitmapDrawable(context.resources, bmp)
}

/** Ребёнок на карте родителя: имя и время точки «ЧЧ:ММ» (сборка 91). */
internal data class KidOnMap(val name: String, val point: Point, val time: String?)

/** Ребёнок на карте родителя (сборка 88): 🧒 и подпись под ним — имя, с 91 и время точки. */
internal fun kidIcon(context: Context, name: String): BitmapDrawable {
    val d = context.resources.displayMetrics.density
    val e = (38 * d).toInt()
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * d; isFakeBoldText = true; color = 0xFF1B2A33.toInt(); textAlign = Paint.Align.CENTER }
    val halo = Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = 4 * d; color = android.graphics.Color.WHITE }
    val w = maxOf(e, (p.measureText(name) + 8 * d).toInt())
    val lh = (p.textSize * 1.5f).toInt()
    val bmp = Bitmap.createBitmap(w, e + lh, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val ep = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = e * 0.82f; textAlign = Paint.Align.CENTER }
    c.drawText("🧒", w / 2f, e / 2f - (ep.ascent() + ep.descent()) / 2f, ep)
    val y = e + lh / 2f - (p.ascent() + p.descent()) / 2
    c.drawText(name, w / 2f, y, halo)
    c.drawText(name, w / 2f, y, p)
    return BitmapDrawable(context.resources, bmp)
}

/** Промежуточная остановка — кружок. */
private fun dot(context: Context): BitmapDrawable {
    val px = (12 * context.resources.displayMetrics.density).toInt()
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    c.drawCircle(px / 2f, px / 2f, px / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
    c.drawCircle(px / 2f, px / 2f, px / 2f - px / 5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ROUTE_COLOR })
    return BitmapDrawable(context.resources, bmp)
}


/**
 * Значок автобуса (сборка 89, пожелание пользователя 16.11.2026: «добавь номер 311 на корпус и сделай предыдущий эмодзи,
 * где автобус похож на автобус»): эмодзи 🚌 не поворачивается (повёрнутый — вверх ногами); под ним круг цвета [color]
 * (к дому синий, к школе красный, стоит серый); направление — стрелка по краю круга, повёрнутая на [bearing] (по часовой
 * от севера); номер линии [number] — белой плашкой на корпусе; под значком — подпись [label] («4 мин»). Возвращает
 * картинку и долю высоты, где центр автобуса (точка привязки к месту на карте).
 */
internal fun busIcon(context: Context, color: Int, bearing: Double, label: String?, dp: Int, number: String? = null): Pair<BitmapDrawable, Float> {
    val d = context.resources.displayMetrics.density
    val sz = (dp * d).toInt()
    val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 15 * d; isFakeBoldText = true; textAlign = Paint.Align.CENTER; this.color = android.graphics.Color.BLACK }
    val lh = if (label != null) (tp.textSize * 1.6f).toInt() else 0
    val lw = if (label != null) maxOf(sz, (tp.measureText(label) + 16 * d).toInt()) else sz
    val w = maxOf(sz, lw)
    val bmp = Bitmap.createBitmap(w, sz + lh, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val cx = w / 2f; val cy = sz / 2f
    val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.WHITE }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    val r = sz * 0.34f
    // стрелка направления по краю круга
    c.save()
    c.rotate(bearing.toFloat(), cx, cy)
    val arrow = android.graphics.Path().apply {
        moveTo(cx, cy - sz * 0.5f); lineTo(cx - r * 0.55f, cy - r * 0.8f); lineTo(cx + r * 0.55f, cy - r * 0.8f); close()
    }
    c.drawPath(arrow, fill)
    c.drawPath(arrow, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 1.5f * d })
    c.restore()
    c.drawCircle(cx, cy, r + 2.5f * d, white)
    c.drawCircle(cx, cy, r, fill)
    val ep = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = r * 1.45f; textAlign = Paint.Align.CENTER }
    val hasNum = !number.isNullOrBlank()
    c.drawText("🚌", cx, cy - (if (hasNum) r * 0.18f else 0f) - (ep.ascent() + ep.descent()) / 2f, ep)
    if (!number.isNullOrBlank()) {
        val np = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = maxOf(9f * d, r * 0.5f); isFakeBoldText = true; textAlign = Paint.Align.CENTER; this.color = android.graphics.Color.BLACK }
        val nw = np.measureText(number) + 6 * d
        val nh = np.textSize * 1.25f
        val ny = cy + r * 0.82f
        val nr = android.graphics.RectF(cx - nw / 2, ny - nh / 2, cx + nw / 2, ny + nh / 2)
        c.drawRoundRect(nr, 4 * d, 4 * d, white)
        c.drawRoundRect(nr, 4 * d, 4 * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = 1.5f * d })
        c.drawText(number, cx, nr.centerY() - (np.ascent() + np.descent()) / 2, np)
    }
    if (label != null) {
        val lr = android.graphics.RectF(cx - lw / 2f + 2 * d, sz.toFloat(), cx + lw / 2f - 2 * d, (sz + lh).toFloat() - 2 * d)
        c.drawRoundRect(lr, 8 * d, 8 * d, white)
        c.drawRoundRect(lr, 8 * d, 8 * d, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; style = Paint.Style.STROKE; strokeWidth = 2.5f * d })
        c.drawText(label, cx, lr.centerY() - (tp.ascent() + tp.descent()) / 2, tp)
    }
    return BitmapDrawable(context.resources, bmp) to (cy / (sz + lh))
}

/** Подпись остановки: тёмный текст с белой обводкой — читается на любой подложке. */
internal fun textLabel(context: Context, text: String): BitmapDrawable {
    val d = context.resources.displayMetrics.density
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * d; isFakeBoldText = true; color = 0xFF1B2A33.toInt() }
    val halo = Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = 4 * d; color = android.graphics.Color.WHITE }
    val w = (p.measureText(text) + 8 * d).toInt().coerceAtLeast(1)
    val h = (p.textSize * 1.5f).toInt()
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val y = h / 2f - (p.ascent() + p.descent()) / 2
    c.drawText(text, 4 * d, y, halo)
    c.drawText(text, 4 * d, y, p)
    return BitmapDrawable(context.resources, bmp)
}
