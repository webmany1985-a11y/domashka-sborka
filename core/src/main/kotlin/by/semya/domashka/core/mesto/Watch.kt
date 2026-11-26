package by.semya.domashka.core.mesto

import java.time.LocalDate
import java.time.LocalTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** Событие для уведомления родителю. */
sealed interface WatchEvent {
    val name: String
    data class CameHome(override val name: String) : WatchEvent
    data class LeftHome(override val name: String) : WatchEvent
    data class LeftSchool(override val name: String) : WatchEvent
    data class NotHomeAfterLessons(override val name: String, val lessonsEnd: LocalTime, val distanceM: Double?) : WatchEvent
    data class NoSignal(override val name: String, val minutes: Long) : WatchEvent
    data class SignalBack(override val name: String) : WatchEvent
    /** Телефон на связи, но место не определяется [minutes] мин; [locOff] — выключено «Местоположение». */
    data class NoFix(override val name: String, val minutes: Long, val locOff: Boolean) : WatchEvent
    data class FixBack(override val name: String) : WatchEvent
}

/** Что родитель знает о ребёнке между проверками (хранится на телефоне родителя). */
@Serializable
data class WatchState(
    val atHome: Boolean? = null,
    val atSchool: Boolean? = null,
    /** День (ISO), за который уже предупредили «не дома после уроков». */
    val lateAlertDay: String? = null,
    val noSignal: Boolean = false,
    val noFix: Boolean = false,
)

/** Настройки наблюдения: где дом и школа, через сколько после уроков тревожиться, когда считать, что связи нет. */
data class WatchRules(
    val home: Point?,
    val school: Point?,
    val afterLessonsMin: Long = 60,
    val staleMin: Long = 20,
    /** Вход в зону — ближе [enterM], выход — дальше [leaveM]: точка «дрожит», без запаса были бы ложные «ушёл/пришёл». */
    val enterM: Double = 150.0,
    val leaveM: Double = 250.0,
    /** Место точнее этого (м) — иначе по нему зоны не меняются. */
    val maxAccM: Float = 300f,
    /** Телефон на связи, отслеживание идёт, а точке больше стольких минут — «место не определяется». */
    val noFixMin: Long = 15,
)

/**
 * Правила событий (сборка 34). Чистая функция: прошлое состояние и новая запись → новое состояние и события.
 * «Не дома после уроков» — один раз в день, когда прошло [WatchRules.afterLessonsMin] после конца последнего урока
 * (конец урока — из расписания e-schools в дневнике), а ребёнок не дома. «Нет связи» — запись старше
 * [WatchRules.staleMin] минут; «снова на связи» — когда пришла свежая.
 */
object Watch {
    private val json = Json { ignoreUnknownKeys = true }

    private val stateSer = kotlinx.serialization.builtins.MapSerializer(String.serializer(), WatchState.serializer())

    fun encodeState(s: Map<String, WatchState>): String = json.encodeToString(stateSer, s)

    fun decodeState(text: String?): Map<String, WatchState> =
        runCatching { json.decodeFromString(stateSer, text ?: return emptyMap()) }.getOrDefault(emptyMap())

    fun step(
        prev: WatchState,
        m: Mesto,
        rules: WatchRules,
        nowMs: Long,
        today: LocalDate,
        nowTime: LocalTime,
        lessonsEnd: LocalTime?,
        zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    ): Pair<WatchState, List<WatchEvent>> {
        val events = ArrayList<WatchEvent>()
        var s = prev
        val ageMin = (nowMs - m.sentAt) / 60_000
        val stale = isStale(m, nowMs, rules.staleMin, zone)
        if (stale && !s.noSignal) { events += WatchEvent.NoSignal(m.name, ageMin); s = s.copy(noSignal = true) }
        if (!stale && s.noSignal) { events += WatchEvent.SignalBack(m.name); s = s.copy(noSignal = false) }
        // Связь есть, а место старое (сборка 78). Пока связи нет — об этом уже «нет связи», здесь молчим
        if (!stale) {
            val noFix = noFix(m, rules.noFixMin)
            if (noFix && !s.noFix) { events += WatchEvent.NoFix(m.name, (m.sentAt - m.at) / 60_000, m.locOff); s = s.copy(noFix = true) }
            if (!noFix && s.noFix) { events += WatchEvent.FixBack(m.name); s = s.copy(noFix = false) }
        }

        val here = Point(m.lat, m.lon)
        val precise = m.acc <= rules.maxAccM
        val homeDist = rules.home?.let { Geo.distanceM(it, here) }
        if (homeDist != null && precise) {
            val atHome = zone(s.atHome, homeDist, rules)
            if (s.atHome != null && atHome != s.atHome) events += if (atHome) WatchEvent.CameHome(m.name) else WatchEvent.LeftHome(m.name)
            s = s.copy(atHome = atHome)
        }
        val schoolDist = rules.school?.let { Geo.distanceM(it, here) }
        if (schoolDist != null && precise) {
            val atSchool = zone(s.atSchool, schoolDist, rules)
            if (s.atSchool == true && !atSchool) events += WatchEvent.LeftSchool(m.name)
            s = s.copy(atSchool = atSchool)
        }
        if (lessonsEnd != null && s.atHome == false && s.lateAlertDay != today.toString() &&
            !nowTime.isBefore(lessonsEnd.plusMinutes(rules.afterLessonsMin))
        ) {
            events += WatchEvent.NotHomeAfterLessons(m.name, lessonsEnd, homeDist)
            s = s.copy(lateAlertDay = today.toString())
        }
        return s to events
    }

    /**
     * Телефон ребёнка молчит дольше [staleMin] минут. Пока место выключено законно ([ChildWindow.pauseHolds]) — не
     * молчит; когда срок выключения прошёл, а новой записи нет, — отсчёт [staleMin] идёт от конца выключения.
     */
    fun isStale(m: Mesto, nowMs: Long, staleMin: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): Boolean {
        val pauseEnd = ChildWindow.pauseEndsAt(m, zone)
        if (pauseEnd != null && nowMs < pauseEnd) return false
        val from = maxOf(m.sentAt, pauseEnd ?: m.sentAt)
        return (nowMs - from) / 60_000 >= staleMin
    }

    /** Отслеживание идёт ([Mesto.paused] null), а место определено больше [minutes] мин до выхода на связь. */
    fun noFix(m: Mesto, minutes: Long = 15): Boolean = m.paused == null && (m.sentAt - m.at) / 60_000 >= minutes

    private fun zone(was: Boolean?, dist: Double, r: WatchRules): Boolean = when (was) {
        true -> dist <= r.leaveM
        false -> dist < r.enterM
        null -> dist < (r.enterM + r.leaveM) / 2
    }

    /** Текст уведомления. */
    fun text(e: WatchEvent): String = when (e) {
        is WatchEvent.CameHome -> "🏠 ${e.name} дома"
        is WatchEvent.LeftHome -> "🚶 ${e.name} — уже не дома"
        is WatchEvent.LeftSchool -> "🏫 ${e.name} — уже не в школе"
        is WatchEvent.NotHomeAfterLessons -> "⚠️ ${e.name} не дома: уроки кончились в ${e.lessonsEnd}" +
            (e.distanceM?.let { ", до дома ${Geo.describe(it)}" } ?: "")
        is WatchEvent.NoSignal -> "📵 Телефон ${e.name} не выходит на связь ${e.minutes} мин"
        is WatchEvent.SignalBack -> "📶 Телефон ${e.name} снова на связи"
        is WatchEvent.NoFix -> "📍 ${e.name}: место не определяется ${e.minutes} мин — " +
            if (e.locOff) "на его телефоне выключено «Местоположение»" else "проверьте «Местоположение» и ограничения батареи на его телефоне"
        is WatchEvent.FixBack -> "📍 Место ${e.name} снова определяется"
    }
}
