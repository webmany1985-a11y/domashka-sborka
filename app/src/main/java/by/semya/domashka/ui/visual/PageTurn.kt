package by.semya.domashka.ui.visual

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/**
 * Перелистывание (задача 2026-10-29-domashka-novyj-vid, макет одобрен 29.10.2026): дневник — страница книги
 * загибается от правого края, изгибается цилиндром, обратная сторона просвечивает зеркально; расписание — лист
 * перекидного календаря уходит вверх ([vertical]). Палец ведёт сгиб; отпущено больше трети — лист перелистнут,
 * меньше — ложится обратно. Свайп вправо — назад: прошлый лист возвращается тем же сгибом.
 * На слабом телефоне — простой сдвиг без сгиба.
 */
@Stable
class PageTurnState {
    /** 0 — покой, 1 — вперёд (к [next]), −1 — назад (к [prev]). */
    var dir by mutableIntStateOf(0)
    val progress = Animatable(0f)

    /** Перелистнуть кнопкой (стрелки, день недели): [finish] — сменить день, когда лист лёг. */
    suspend fun turn(forward: Boolean, finish: () -> Unit) {
        if (dir != 0) return
        progress.snapTo(if (forward) 0f else 1f)
        dir = if (forward) 1 else -1
        progress.animateTo(if (forward) 1f else 0f, tween(420))
        finish()
        dir = 0
        progress.snapTo(0f)
    }
}

@Composable
fun <T : Any> PageTurn(
    current: T,
    prev: T?,
    next: T?,
    onTurned: (T) -> Unit,
    modifier: Modifier = Modifier,
    vertical: Boolean = false,
    state: PageTurnState = remember { PageTurnState() },
    page: @Composable (T) -> Unit,
) {
    val low = rememberLowEnd()
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val dir = state.dir
        val turning: T? = when (dir) { 1 -> current; -1 -> prev; else -> null }
        val under: T? = when (dir) { 1 -> next; -1 -> current; else -> null }
        val gesture = Modifier.pointerInput(prev, next, current) {
            var total = 0f
            detectHorizontalDragGestures(
                onDragStart = { total = 0f },
                onHorizontalDrag = { change, dx ->
                    total += dx
                    if (state.dir == 0) {
                        if (total < -8f && next != null) state.dir = 1
                        else if (total > 8f && prev != null) { state.dir = -1; scope.launch { state.progress.snapTo(1f) } }
                    }
                    if (state.dir != 0) {
                        change.consume()
                        val p = if (state.dir == 1) -total / (widthPx * 0.9f) else 1f + (-total) / (widthPx * 0.9f)
                        scope.launch { state.progress.snapTo(p.coerceIn(0f, 1f)) }
                    }
                },
                onDragEnd = {
                    val d = state.dir
                    if (d == 0) return@detectHorizontalDragGestures
                    scope.launch {
                        val done = if (d == 1) state.progress.value > 1f / 3 else state.progress.value < 2f / 3
                        val target = if (d == 1) (if (done) 1f else 0f) else (if (done) 0f else 1f)
                        state.progress.animateTo(target, tween(if (low) 180 else 320))
                        if (done) onTurned(if (d == 1) next!! else prev!!)
                        state.dir = 0
                        state.progress.snapTo(0f)
                    }
                },
                onDragCancel = {
                    scope.launch { state.dir = 0; state.progress.snapTo(0f) }
                },
            )
        }
        Box(Modifier.fillMaxSize().then(gesture)) {
            if (turning == null || under == null) {
                Box(Modifier.fillMaxSize()) { page(current) }
            } else if (low) {
                // простой сдвиг: уходящий лист уезжает, приходящий — под ним
                Box(Modifier.fillMaxSize()) { page(under) }
                Box(
                    Modifier.fillMaxSize().drawWithContent {
                        val p = state.progress.value
                        withTransform({ translate(if (vertical) 0f else -p * size.width, if (vertical) -p * size.height else 0f) }) {
                            this@drawWithContent.drawContent()
                        }
                    },
                ) { page(turning) }
            } else {
                Box(Modifier.fillMaxSize()) { page(under) }
                val layer = rememberGraphicsLayer()
                Box(
                    Modifier.fillMaxSize().drawWithContent {
                        layer.record { this@drawWithContent.drawContent() }
                        drawCurl(layer, state.progress.value, vertical)
                    },
                ) { page(turning) }
            }
        }
    }
}

private const val STRIPS = 14

/**
 * Сгиб цилиндром радиуса R: часть листа до сгиба лежит, участок длиной πR огибает цилиндр (проекция x' = f + R·sinθ),
 * остаток лежит поверх, перевёрнутым. Полосы рисуются записанным слоем с растяжением по оси листа.
 */
private fun DrawScope.drawCurl(layer: GraphicsLayer, p: Float, vertical: Boolean) {
    val len = if (vertical) size.height else size.width
    val cross = if (vertical) size.width else size.height
    if (p <= 0.001f) { drawLayer(layer); return }
    val r = len * 0.11f
    val arc = (PI * r).toFloat()
    val fold = len - p * (len + arc)
    // 1. лежащая часть
    if (fold > 0f) clipAlong(0f, fold.coerceAtMost(len), vertical, cross) { drawLayer(layer) }
    // 2. полосы на цилиндре: лицевые, затем обратные (они выше)
    val seg = arc / STRIPS
    val front = ArrayList<FloatArray>()
    val back = ArrayList<FloatArray>()
    for (k in 0 until STRIPS) {
        val a = fold + k * seg
        if (a >= len) break
        val b = minOf(a + seg, len)
        if (b <= 0f) continue
        val ta = (a - fold) / r
        val tb = (b - fold) / r
        val xa = fold + r * sin(ta)
        val xb = fold + r * sin(tb)
        val mid = (ta + tb) / 2
        (if (mid < PI / 2) front else back).add(floatArrayOf(a, b, xa, xb, mid))
    }
    for (s in front) strip(layer, s, vertical, cross, false)
    // тень на нижнем листе за сгибом
    val edge = fold + r
    if (edge < len) {
        val w = r * 1.4f
        val brush = if (vertical) Brush.verticalGradient(listOf(Color(0x66000000), Color.Transparent), startY = edge, endY = edge + w)
        else Brush.horizontalGradient(listOf(Color(0x66000000), Color.Transparent), startX = edge, endX = edge + w)
        drawRect(brush, topLeft = along(edge, vertical), size = sizeAlong(w, cross, vertical))
    }
    for (s in back.asReversed()) strip(layer, s, vertical, cross, true)
    // 3. перевёрнутый остаток: x' = fold − (x − fold − arc)
    val restFrom = maxOf(fold + arc, 0f)
    if (restFrom < len) {
        withTransform({
            if (vertical) { translate(0f, 2 * fold + arc); scale(1f, -1f, Offset.Zero) }
            else { translate(2 * fold + arc, 0f); scale(-1f, 1f, Offset.Zero) }
        }) {
            clipAlong(restFrom, len, vertical, cross) {
                drawLayer(layer)
                // бумага с обратной стороны: текст просвечивает бледно
                drawRect(Orbit.Paper.copy(alpha = 0.86f), topLeft = along(restFrom, vertical), size = sizeAlong(len - restFrom, cross, vertical))
            }
        }
    }
}

private fun DrawScope.strip(layer: GraphicsLayer, s: FloatArray, vertical: Boolean, cross: Float, backSide: Boolean) {
    val (a, b, xa, xb, mid) = listOf(s[0], s[1], s[2], s[3], s[4])
    val k = (xb - xa) / (b - a)
    if (kotlin.math.abs(k) < 0.01f) return
    withTransform({
        if (vertical) { translate(0f, xa); scale(1f, k, Offset.Zero); translate(0f, -a) }
        else { translate(xa, 0f); scale(k, 1f, Offset.Zero); translate(-a, 0f) }
    }) {
        // полоса с запасом в полпикселя — без щелей между полосами
        clipAlong(a - 0.5f, b + 0.5f, vertical, cross) {
            drawLayer(layer)
            val shade = if (backSide) Orbit.Paper.copy(alpha = 0.86f) else Color.Black.copy(alpha = (mid / (PI / 2)).toFloat().coerceIn(0f, 1f) * 0.28f)
            drawRect(shade, topLeft = along(a - 0.5f, vertical), size = sizeAlong(b - a + 1f, cross, vertical))
            if (!backSide) {
                // блик на гребне сгиба
                val glint = (sin(mid.toDouble() * 2).toFloat()).coerceAtLeast(0f) * 0.10f
                drawRect(Color.White.copy(alpha = glint), topLeft = along(a - 0.5f, vertical), size = sizeAlong(b - a + 1f, cross, vertical))
            }
        }
    }
}

private inline fun DrawScope.clipAlong(from: Float, to: Float, vertical: Boolean, cross: Float, block: DrawScope.() -> Unit) {
    if (vertical) clipRect(0f, from, cross, to, block = block) else clipRect(from, 0f, to, cross, block = block)
}

private fun along(v: Float, vertical: Boolean) = if (vertical) Offset(0f, v) else Offset(v, 0f)
private fun sizeAlong(len: Float, cross: Float, vertical: Boolean) = if (vertical) Size(cross, len) else Size(len, cross)
