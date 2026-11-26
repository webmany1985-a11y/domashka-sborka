package by.semya.domashka.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.sphere.SphereTalk
import by.semya.domashka.sphere.SphereState
import by.semya.domashka.sphere.SphereViewModel
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.HomeViewModel
import by.semya.domashka.ui.visual.Glass
import by.semya.domashka.ui.visual.LiveSphere
import by.semya.domashka.ui.visual.Orbit
import by.semya.domashka.ui.visual.SphereLook
import by.semya.domashka.ui.visual.StarField
import by.semya.domashka.ui.visual.rememberTilt
import kotlinx.coroutines.delay

/**
 * Главная «Орбита» (задача 2026-10-29-domashka-novyj-vid): звёздное небо, живая говорящая сфера (нажать — спросить
 * голосом), под ней стеклянные плитки: Дневник · Расписание / Домой / Оценки · Задания / Спросить · Учебники;
 * значки оживают по очереди. Телефон наклоняют — сфера и звёзды чуть смещаются. Родитель и «О приложении» — внизу.
 */
@Composable
fun HomeScreen(
    onRead: () -> Unit,
    onAsk: () -> Unit,
    onHomework: () -> Unit,
    onDiary: () -> Unit,
    onParent: () -> Unit,
    onAbout: () -> Unit,
    onSchedule: () -> Unit = {},
    onGrades: () -> Unit = {},
    onGoHome: () -> Unit = {},
    onKids: () -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: HomeViewModel = viewModel { HomeViewModel(container.pupilStore) }
    val state by vm.state.collectAsStateWithLifecycle()
    val sphere: SphereViewModel = viewModel {
        SphereViewModel(
            assistant = container.assistant,
            speechInput = container.speechInput,
            speechOutput = container.speechOutput,
            childName = { container.pupilStore.selected.value.name },
            language = { container.settingsStore.settings.value.defaultLanguage },
        )
    }
    val talk by sphere.state.collectAsStateWithLifecycle()
    val level by sphere.micLevel.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { sphere.pause() }
    val mic = rememberMicAction(onDenied = sphere::micDenied, onGranted = sphere::tap)
    // Слушает или говорит — нажатие решает сфера; в покое — сначала разрешение на микрофон
    val onSphere = { if (talk.phase == SphereTalk.Phase.IDLE) mic() else sphere.tap() }
    HomeContent(
        state.childName, onRead, onAsk, onHomework, onDiary, onParent, onAbout, state.pupils, state.selectedId, vm::selectPupil,
        // «Где дети» — на главной всегда (указание пользователя 29.10.2026); слежение включается ползунком внутри
        onSchedule, onGrades, onGoHome = onGoHome, onKids = onKids,
        talk = talk, micLevel = level, onSphere = onSphere,
    )
}

private enum class Live { DIARY, SCHEDULE, BUS, GRADES, TASKS, ASK, BOOKS, KIDS }

@Composable
fun HomeContent(
    childName: String,
    onRead: () -> Unit,
    onAsk: () -> Unit,
    onHomework: () -> Unit,
    onDiary: () -> Unit,
    onParent: () -> Unit,
    onAbout: () -> Unit,
    pupils: List<Pupil> = emptyList(),
    selectedId: String? = null,
    onSelectPupil: (String) -> Unit = {},
    onSchedule: () -> Unit = {},
    onGrades: () -> Unit = {},
    onGoHome: (() -> Unit)? = null,
    onKids: (() -> Unit)? = null,
    talk: SphereState = SphereState(),
    micLevel: Float = 0f,
    onSphere: () -> Unit = {},
) {
    // Лёгкий вид (сборка 50): без наклона, линий и оживающих значков
    val light = by.semya.domashka.ui.visual.rememberLowEnd()
    val tilt by rememberTilt(enabled = !light)
    // Значки оживают по очереди
    val order = remember(onKids != null) { Live.entries.filter { it != Live.KIDS || onKids != null } }
    var active by remember { mutableIntStateOf(if (light) -1 else 0) }
    LaunchedEffect(order, light) {
        if (light) { active = -1; return@LaunchedEffect }
        while (true) { delay(2_400); active = (active + 1) % order.size }
    }
    val centers = remember { mutableStateMapOf<Live, Offset>() }
    var sphereCenter by remember { mutableStateOf<Offset?>(null) }
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }

    Box(Modifier.fillMaxSize().onGloballyPositioned { rootOrigin = it.boundsInRoot().topLeft }) {
        StarField(Modifier.fillMaxSize(), tilt)
        // Линии-подсказки: от сферы к плиткам (в лёгком виде их нет)
        if (!light) Canvas(Modifier.fillMaxSize()) {
            val c = sphereCenter ?: return@Canvas
            centers.forEach { (k, p) ->
                val lit = order.getOrNull(active) == k
                drawLine(
                    Orbit.Turquoise.copy(alpha = if (lit) 0.35f else 0.10f),
                    c - rootOrigin, p - rootOrigin,
                    strokeWidth = (if (lit) 1.6f else 1f) * density,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f * density, 6f * density)),
                )
            }
        }
        Column(
            Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.home_greeting, childName),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = Orbit.Text,
                modifier = Modifier.padding(top = 8.dp),
            )
            if (pupils.size > 1) PupilChips(pupils, selectedId, onSelectPupil)
            SphereBlock(talk, micLevel, tilt, onSphere, Modifier.onGloballyPositioned { sphereCenter = it.boundsInRoot().center })
            val pos: (Live) -> Modifier = { k -> Modifier.onGloballyPositioned { centers[k] = it.boundsInRoot().center } }
            val on: (Live) -> Boolean = { k -> order.getOrNull(active) == k }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("📖", stringResource(R.string.home_diary), "задания и уроки", Live.DIARY, on(Live.DIARY), onDiary, Modifier.weight(1f).then(pos(Live.DIARY)))
                Tile("📅", stringResource(R.string.home_schedule), "уроки и звонки", Live.SCHEDULE, on(Live.SCHEDULE), onSchedule, Modifier.weight(1f).then(pos(Live.SCHEDULE)))
            }
            onGoHome?.let {
                Tile("🚌", "Домой", "маршрут и автобус", Live.BUS, on(Live.BUS), it, Modifier.fillMaxWidth().then(pos(Live.BUS)), wide = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("⭐", stringResource(R.string.home_grades), "по четвертям", Live.GRADES, on(Live.GRADES), onGrades, Modifier.weight(1f).then(pos(Live.GRADES)))
                Tile("✏️", "Задания", "проверить домашку", Live.TASKS, on(Live.TASKS), onHomework, Modifier.weight(1f).then(pos(Live.TASKS)))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Tile("💬", stringResource(R.string.home_ask), "письменно и голосом", Live.ASK, on(Live.ASK), onAsk, Modifier.weight(1f).then(pos(Live.ASK)))
                Tile("📚", "Учебники", "все книги", Live.BOOKS, on(Live.BOOKS), onRead, Modifier.weight(1f).then(pos(Live.BOOKS)))
            }
            onKids?.let {
                Tile("📍", "Где дети", "на карте", Live.KIDS, on(Live.KIDS), it, Modifier.fillMaxWidth().then(pos(Live.KIDS)), wide = true)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onParent, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.home_parent), style = MaterialTheme.typography.bodyMedium, color = Orbit.Muted)
                }
                TextButton(onClick = onAbout, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.home_about), style = MaterialTheme.typography.bodyMedium, color = Orbit.Muted)
                }
            }
        }
    }
}

@Composable
private fun SphereBlock(talk: SphereState, level: Float, tilt: Offset, onTap: () -> Unit, modifier: Modifier) {
    val look = when (talk.phase) {
        SphereTalk.Phase.IDLE -> SphereLook.IDLE
        SphereTalk.Phase.LISTEN -> SphereLook.LISTEN
        SphereTalk.Phase.THINK -> SphereLook.THINK
        SphereTalk.Phase.SPEAK -> SphereLook.SPEAK
    }
    val hint = when (talk.phase) {
        SphereTalk.Phase.IDLE -> "Нажми на шар и спроси"
        SphereTalk.Phase.LISTEN -> "🎙 Слушаю! Говори"
        SphereTalk.Phase.THINK -> "Думаю…"
        SphereTalk.Phase.SPEAK -> "Отвечаю. Нажми — замолчу"
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        LiveSphere(
            modifier
                .size(230.dp)
                .graphicsLayer { translationX = tilt.x * 10f * density; translationY = tilt.y * 8f * density }
                .semantics { contentDescription = "Говорящий шар. $hint" }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap),
            look = look, level = level, tilt = tilt,
        )
        Text(
            hint,
            style = if (talk.phase == SphereTalk.Phase.LISTEN) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
            fontWeight = if (talk.phase == SphereTalk.Phase.LISTEN) FontWeight.ExtraBold else null,
            color = Orbit.Turquoise, textAlign = TextAlign.Center,
        )
        val line = talk.error ?: talk.subtitle
        if (talk.asked.isNotBlank() && talk.phase != SphereTalk.Phase.LISTEN) {
            Text("— ${talk.asked}", style = MaterialTheme.typography.bodyMedium, color = Orbit.Muted, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        if (line.isNotBlank()) {
            Glass(Modifier.fillMaxWidth().padding(top = 6.dp), corner = 18.dp) {
                Text(
                    line, style = MaterialTheme.typography.bodyLarge, color = if (talk.error != null) MaterialTheme.colorScheme.error else Orbit.Text,
                    maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(12.dp),
                )
            }
        }
    }
}

@Composable
private fun PupilChips(pupils: List<Pupil>, selectedId: String?, onSelect: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        pupils.forEach { p ->
            FilterChip(
                selected = p.id == selectedId,
                onClick = { onSelect(p.id) },
                label = { Text(p.name, fontSize = 18.sp, fontWeight = FontWeight.Bold) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

@Composable
private fun Tile(emoji: String, title: String, sub: String, kind: Live, active: Boolean, onClick: () -> Unit, modifier: Modifier, wide: Boolean = false) {
    Glass(modifier.heightIn(min = if (wide) 76.dp else 104.dp), onClick = onClick, glow = if (active) Orbit.Turquoise else null) {
        if (wide) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                LiveEmoji(emoji, kind, active)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(title, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Orbit.Text, maxLines = 1)
                    Text(sub, fontSize = 13.sp, color = Color(0xFFD2F3FF), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            // Значок над названием — название целиком и на узком экране
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                LiveEmoji(emoji, kind, active)
                Text(title, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = Orbit.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sub, fontSize = 12.sp, color = Color(0xFFD2F3FF), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Значок оживает, когда до плитки дошла очередь: автобус едет, дневник листается, календарь перекидывается… */
@Composable
private fun LiveEmoji(emoji: String, kind: Live, active: Boolean) {
    val t = if (active) {
        rememberInfiniteTransition(label = "emoji").animateFloat(
            0f, 1f, infiniteRepeatable(tween(if (kind == Live.BUS) 1400 else 1100, easing = LinearEasing), RepeatMode.Restart), label = "p",
        ).value
    } else 0f
    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Text(
            emoji, fontSize = 30.sp,
            modifier = Modifier.graphicsLayer {
                if (!active) return@graphicsLayer
                cameraDistance = 12f * density
                val wave = kotlin.math.sin(t * 2 * Math.PI).toFloat()
                when (kind) {
                    Live.BUS -> { translationX = (12f - t * 24f) * density; translationY = -kotlin.math.abs(wave) * 1.5f * density }
                    Live.DIARY -> rotationY = -180f * FastOutSlowInEasing.transform((t * 1.6f).coerceAtMost(1f))
                    Live.SCHEDULE -> { rotationX = -170f * FastOutSlowInEasing.transform((t * 1.5f).coerceAtMost(1f)); transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f) }
                    Live.GRADES -> { val s = if (t < 0.35f) t / 0.35f * 1.25f else 1.25f - (t - 0.35f) * 0.4f; scaleX = s; scaleY = s; rotationZ = (1 - t) * -90f }
                    Live.TASKS -> { translationX = -wave * 5f * density; rotationZ = wave * 12f }
                    Live.ASK -> { translationY = -kotlin.math.abs(wave) * 6f * density; val s = 1f + kotlin.math.abs(wave) * 0.12f; scaleX = s; scaleY = s }
                    Live.BOOKS -> rotationZ = wave * 14f
                    Live.KIDS -> translationY = -kotlin.math.abs(wave) * 8f * density
                }
            },
        )
    }
}

@Preview(name = "Главная «Орбита»", showBackground = true, widthDp = 360, heightDp = 800)
@Composable
private fun HomePreview() = DomashkaTheme {
    HomeContent("Иван", {}, {}, {}, {}, {}, {}, listOf(Pupil("1", "Иван"), Pupil("2", "Анна")), "1", onGoHome = {})
}
