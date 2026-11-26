package by.semya.domashka.ui.visual

import android.app.ActivityManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * «Орбита» — оформление «Домашки» (задача 2026-10-29-domashka-novyj-vid, выбрано пользователем 29.10.2026):
 * тёмное звёздное небо, бирюзовая живая сфера, стеклянные карточки. Лёгкий вид (сборка 50, для телефона Ивана —
 * бюджетный телефон, мало памяти; [rememberLowEnd]): без 3D — небо без звёзд, плоская сфера без постоянной перерисовки,
 * значки не вращаются, листание — сдвигом.
 */
object Orbit {
    val Night = Color(0xFF060914)
    val Night2 = Color(0xFF0B1630)
    val Turquoise = Color(0xFF2EE6D6)
    val Cyan = Color(0xFF5EE7FF)
    val Violet = Color(0xFF8C8CFF)
    val Mint = Color(0xFF7DFFB0)
    val Text = Color(0xFFE8F6FF)
    val Muted = Color(0xFF93A8C4)
    val GlassTop = Color(0x2EC8F7FF)
    val GlassBottom = Color(0x0DFFFFFF)
    val GlassBorder = Color(0x4DBEF5FF)
    val Paper = Color(0xFF0E1B33)
}

/** Слабый телефон: ОС считает его «малопамятным» или памяти меньше 3 ГБ. */
fun isLowEnd(context: Context): Boolean {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
    if (am.isLowRamDevice) return true
    val mi = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
    return mi.totalMem in 1 until 3L * 1024 * 1024 * 1024
}

/**
 * Лёгкий вид, выбранный родителем ([by.semya.domashka.core.settings.Settings.lightView], сборка 50): true — без 3D,
 * false — полный вид, null — сам по телефону ([isLowEnd]). Ставит DomashkaNavHost.
 */
val LocalLightView = androidx.compose.runtime.compositionLocalOf<Boolean?> { null }

/** Лёгкий вид: выбран родителем либо (если не выбран) слабый телефон. */
@Composable
fun rememberLowEnd(): Boolean {
    val context = LocalContext.current
    val auto = remember { isLowEnd(context) }
    return LocalLightView.current ?: auto
}

/** Время кадра, мс — для живых рисунков; на слабом телефоне — ~20 кадров в секунду. */
@Composable
fun frameTime(low: Boolean = rememberLowEnd()): State<Long> {
    val t = remember { mutableLongStateOf(0L) }
    LaunchedEffect(low) {
        var last = 0L
        while (true) {
            withFrameMillis { now ->
                if (!low || now - last >= 50) { t.longValue = now; last = now }
            }
        }
    }
    return t
}

/** Звёздное небо: тёмный градиент, звёзды мерцают (на слабом телефоне — неподвижны). */
@Composable
fun StarField(modifier: Modifier = Modifier, tilt: Offset = Offset.Zero) {
    val low = rememberLowEnd()
    if (low) {
        // Лёгкий вид: одно неподвижное небо без звёзд — рисуется один раз
        Canvas(modifier) {
            drawRect(Brush.verticalGradient(listOf(Orbit.Night2, Orbit.Night, Color(0xFF03050C))))
            drawCircle(Brush.radialGradient(listOf(Color(0x332EE6D6), Color.Transparent), center = Offset(size.width * 0.5f, size.height * 0.22f), radius = size.width * 0.7f), radius = size.width * 0.7f, center = Offset(size.width * 0.5f, size.height * 0.22f))
        }
        return
    }
    val stars = remember {
        val r = java.util.Random(29_10_2026)
        List(if (low) 70 else 140) { Star(r.nextFloat(), r.nextFloat(), 0.6f + r.nextFloat() * 1.6f, r.nextFloat() * 6.28f, 0.4f + r.nextFloat()) }
    }
    val time by if (low) remember { mutableStateOf(0L) } else frameTime(low)
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(Orbit.Night2, Orbit.Night, Color(0xFF03050C))))
        // туманность за сферой
        drawCircle(Brush.radialGradient(listOf(Color(0x332EE6D6), Color.Transparent), center = Offset(size.width * 0.5f, size.height * 0.22f), radius = size.width * 0.7f), radius = size.width * 0.7f, center = Offset(size.width * 0.5f, size.height * 0.22f))
        val t = (time % 3_600_000L) / 1000f
        for (s in stars) {
            val a = if (low) 0.7f else (0.45f + 0.55f * (0.5f + 0.5f * sin(t * s.speed + s.phase)))
            val p = Offset(s.x * size.width + tilt.x * 6f * s.r, s.y * size.height + tilt.y * 6f * s.r)
            drawCircle(Color.White.copy(alpha = a * 0.85f), radius = s.r * density * 0.6f, center = p)
        }
    }
}

private class Star(val x: Float, val y: Float, val r: Float, val phase: Float, val speed: Float)

/** Состояние сферы: покой, слушает, думает, говорит. */
enum class SphereLook { IDLE, LISTEN, THINK, SPEAK }

/**
 * Живая сфера (как у JARVIS): облако точек по спирали Фибоначчи вращается, кольца, свечение. Слушает — пульсирует
 * от громкости голоса; думает — быстрее и фиолетовее; говорит — по ней бегут волны. [tilt] — наклон телефона.
 */
@Composable
fun LiveSphere(
    modifier: Modifier = Modifier,
    look: SphereLook = SphereLook.IDLE,
    level: Float = 0f,
    tilt: Offset = Offset.Zero,
    mini: Boolean = false,
) {
    val low = rememberLowEnd()
    if (low) { FlatSphere(modifier, look, level, mini); return }
    val n = when { mini -> 90; else -> 320 }
    val points = remember(n) { fibonacci(n) }
    val time by frameTime(low)
    // угол, прошлый кадр, сглаженная громкость — не состояние Compose: меняются при рисовании
    val acc = remember { FloatArray(3) }
    val last = remember { LongArray(1) }
    Canvas(modifier) {
        val t = time
        val dt = if (last[0] == 0L) 0f else ((t - last[0]).coerceIn(0, 100)) / 1000f
        last[0] = t
        val speed = when (look) { SphereLook.THINK -> 1.8f; SphereLook.LISTEN -> 0.7f; SphereLook.SPEAK -> 0.9f; SphereLook.IDLE -> 0.3f }
        acc[0] += dt * speed
        acc[2] += (level - acc[2]) * 0.25f
        drawSphere(points, acc[0], (t % 3_600_000L) / 1000f, look, acc[2], tilt, mini)
    }
}

/**
 * Плоская сфера для лёгкого вида: свечение и круг, без точек и вращения. Перерисовывается только когда меняется
 * состояние или громкость голоса — постоянного цикла кадров нет.
 */
@Composable
private fun FlatSphere(modifier: Modifier, look: SphereLook, level: Float, mini: Boolean) {
    Canvas(modifier) {
        val c = Offset(size.width / 2, size.height / 2)
        val base = minOf(size.width, size.height) * 0.36f
        val r = if (look == SphereLook.LISTEN) base * (1f + 0.16f * level.coerceIn(0f, 1f)) else base
        val tint = when (look) { SphereLook.THINK -> Orbit.Violet; SphereLook.LISTEN -> Orbit.Cyan; else -> Orbit.Turquoise }
        drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.42f), tint.copy(alpha = 0.10f), Color.Transparent), center = c, radius = r * 1.38f), radius = r * 1.38f, center = c)
        drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.55f), tint.copy(alpha = 0.18f)), center = Offset(c.x - r * 0.3f, c.y - r * 0.3f), radius = r * 1.4f), radius = r, center = c)
        drawCircle(tint.copy(alpha = 0.8f), radius = r, center = c, style = Stroke((if (mini) 1f else 1.5f) * density))
        if (!mini && look == SphereLook.SPEAK) drawCircle(tint.copy(alpha = 0.35f), radius = r * 1.15f, center = c, style = Stroke(1f * density))
    }
}

private fun fibonacci(n: Int): List<FloatArray> {
    val golden = PI * (3 - sqrt(5.0))
    return List(n) { i ->
        val y = 1 - (i / (n - 1f)) * 2
        val r = sqrt(1 - y * y)
        val th = golden * i
        floatArrayOf((cos(th) * r).toFloat(), y, (sin(th) * r).toFloat())
    }
}

private fun DrawScope.drawSphere(points: List<FloatArray>, angle: Float, t: Float, look: SphereLook, level: Float, tilt: Offset, mini: Boolean) {
    val c = Offset(size.width / 2, size.height / 2)
    // свечение не выходит за холст: радиус сферы — не больше 0,36 стороны
    val base = minOf(size.width, size.height) * 0.36f
    val pulse = when (look) {
        SphereLook.LISTEN -> 1f + 0.16f * level.coerceIn(0f, 1f)
        SphereLook.IDLE -> 1f + 0.02f * sin(t * 1.6f)
        SphereLook.THINK -> 1f + 0.03f * sin(t * 5f)
        SphereLook.SPEAK -> 1f + 0.04f * sin(t * 7f)
    }
    val r = base * pulse
    val tint = when (look) { SphereLook.THINK -> Orbit.Violet; SphereLook.LISTEN -> Orbit.Cyan; else -> Orbit.Turquoise }
    drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = 0.42f), tint.copy(alpha = 0.10f), Color.Transparent), center = c, radius = r * 1.38f), radius = r * 1.38f, center = c)
    val ax = 0.35f + tilt.y * 0.35f
    val ay = angle + tilt.x * 0.5f
    val cx = cos(ax); val sx = sin(ax); val cy = cos(ay); val sy = sin(ay)
    val dot = if (mini) 1.1f * density else 1.6f * density
    for (p in points) {
        var x = p[0]; var y = p[1]; var z = p[2]
        if (look == SphereLook.SPEAK) {
            val w = 1f + 0.07f * sin(y * 9f - t * 7f)
            x *= w; y *= w; z *= w
        }
        // вращение вокруг Y, затем наклон вокруг X
        val x1 = x * cy + z * sy
        val z1 = -x * sy + z * cy
        val y2 = y * cx - z1 * sx
        val z2 = y * sx + z1 * cx
        val depth = (z2 + 1f) / 2f
        val persp = 1f + z2 * 0.18f
        val a = 0.18f + 0.82f * depth
        drawCircle(tint.copy(alpha = a), radius = dot * (0.6f + depth * 0.8f), center = Offset(c.x + x1 * r * persp, c.y + y2 * r * persp))
    }
    if (!mini) {
        // кольца
        val ringA = 0.35f + 0.15f * sin(t)
        rotate(-18f + tilt.x * 8f, c) {
            drawOval(tint.copy(alpha = ringA), topLeft = Offset(c.x - r * 1.22f, c.y - r * 0.32f), size = Size(r * 2.44f, r * 0.64f), style = Stroke(1.2f * density))
        }
        rotate(24f + angle * 12f % 360f, c) {
            drawOval(Orbit.Cyan.copy(alpha = 0.22f), topLeft = Offset(c.x - r * 1.1f, c.y - r * 0.2f), size = Size(r * 2.2f, r * 0.4f), style = Stroke(0.8f * density))
        }
    }
}

/** Наклон телефона (датчик тяжести), сглаженный, в пределах −1…1; для параллакса. Выключен, пока экран не виден. */
@Composable
fun rememberTilt(enabled: Boolean = true): State<Offset> {
    val context = LocalContext.current
    val tilt = remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(enabled) {
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val nx = (-e.values[0] / 9.81f).coerceIn(-1f, 1f)
                val ny = ((e.values[1] - 6.5f) / 9.81f).coerceIn(-1f, 1f)
                val o = tilt.value
                val next = Offset(o.x + (nx - o.x) * 0.12f, o.y + (ny - o.y) * 0.12f)
                if (abs(next.x - o.x) > 0.002f || abs(next.y - o.y) > 0.002f) tilt.value = next
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        }
        if (enabled && sensor != null) sm?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm?.unregisterListener(listener) }
    }
    return tilt
}

/** Стеклянная карточка: полупрозрачный градиент, светлая кромка, скругление. */
@Composable
fun Glass(
    modifier: Modifier = Modifier,
    corner: Dp = 24.dp,
    onClick: (() -> Unit)? = null,
    glow: Color? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(Orbit.GlassTop, Orbit.GlassBottom)))
            .border(BorderStroke(1.dp, glow?.copy(alpha = 0.6f) ?: Orbit.GlassBorder), shape)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        content = content,
    )
}
