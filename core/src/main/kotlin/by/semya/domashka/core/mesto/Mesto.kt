package by.semya.domashka.core.mesto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Где ребёнок (задача 2026-10-29-domashka-transport-i-geolokaciya, сборка 34): телефон ребёнка кладёт эту запись
 * файлом `deti/<имя>.json` в закрытый репозиторий семьи, телефон родителя читает. [at] — когда определено место,
 * [sentAt] — когда телефон последний раз вышел на связь (по нему — «нет связи»). [acc] — точность, м.
 */
@Serializable
data class Mesto(
    val name: String,
    val lat: Double,
    val lon: Double,
    val acc: Float = 0f,
    val at: Long,
    val sentAt: Long = at,
    val battery: Int? = null,
    val charging: Boolean = false,
    /**
     * Конец последнего занятия на день [lessonsDay] «ЧЧ:ММ» — по дневнику и своим урокам телефона ребёнка
     * (факультатив, дописанный на его телефоне, телефон родителя иначе не узнал бы). null — уроков нет.
     */
    val lessonsEnd: String? = null,
    val lessonsDay: String? = null,
    /**
     * Телефон ребёнка выключил место, чтобы не садить батарею (сборка 38): [ChildWindow.HOME] — пришёл домой,
     * [ChildWindow.BEFORE] — уроки ещё идут, [ChildWindow.NO_LESSONS] — сегодня уроков нет. null — следит.
     * Пока выключено, «нет связи» родителю не приходит.
     */
    val paused: String? = null,
    /**
     * На телефоне ребёнка выключено «Местоположение» (ни GPS, ни сеть не включены) — сборка 78: телефон на связи,
     * а место не определяется (16.11.2026 пересылалась точка 09:50 до 13:21).
     */
    val locOff: Boolean = false,
)

/** Точка на карте. */
data class Point(val lat: Double, val lon: Double)

object MestoJson {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(m: Mesto): String = json.encodeToString(Mesto.serializer(), m)

    fun decode(text: String?): Mesto? = runCatching { json.decodeFromString(Mesto.serializer(), text ?: return null) }.getOrNull()

    /** Путь файла ребёнка: `deti/Иван.json`. Имя без «/» и пробелов по краям. */
    fun path(name: String): String = "deti/" + name.trim().replace('/', ' ').ifEmpty { "rebenok" } + ".json"

    /** «53.700000,27.400000» → точка; не разобралось — null. */
    fun parsePoint(text: String): Point? {
        val p = text.split(',').map { it.trim().toDoubleOrNull() }
        val lat = p.getOrNull(0) ?: return null
        val lon = p.getOrNull(1) ?: return null
        return if (lat in -90.0..90.0 && lon in -180.0..180.0) Point(lat, lon) else null
    }

    fun formatPoint(p: Point): String = String.format(java.util.Locale.ROOT, "%.6f,%.6f", p.lat, p.lon)
}

/**
 * Когда телефону ребёнка следить (пожелание пользователя 29.10.2026): включаться после уроков и выключаться, когда
 * пришёл домой. Следит от [LEAD_MIN] минут до конца последнего урока до прихода домой (ближе [HOME_M] к точке дома);
 * дом не задан — до [STOP_AT]. Уроков сегодня нет — не следит.
 */
object ChildWindow {
    const val HOME = "home"
    const val BEFORE = "before"
    const val NO_LESSONS = "no-lessons"
    const val LATE = "late"
    const val LEAD_MIN = 10L
    const val HOME_M = 150.0
    val STOP_AT: java.time.LocalTime = java.time.LocalTime.of(21, 0)

    sealed interface Mode {
        data object Track : Mode
        /** Не следить; [reason] — для записи родителю, [until] — когда включится (если сегодня). */
        data class Sleep(val reason: String, val until: java.time.LocalTime? = null) : Mode
    }

    fun decide(now: java.time.LocalTime, today: String, lessonsEnd: java.time.LocalTime?, arrivedDay: String?): Mode = when {
        arrivedDay == today -> Mode.Sleep(HOME)
        lessonsEnd == null -> Mode.Sleep(NO_LESSONS)
        now.isBefore(lessonsEnd.minusMinutes(LEAD_MIN)) -> Mode.Sleep(BEFORE, lessonsEnd.minusMinutes(LEAD_MIN))
        !now.isBefore(STOP_AT) -> Mode.Sleep(LATE)
        else -> Mode.Track
    }

    /** Пришёл домой: точка дома задана, место точное (до 100 м) и ближе [HOME_M]. */
    fun atHome(home: Point?, here: Point, accM: Float): Boolean =
        home != null && accM <= 100f && Geo.distanceM(home, here) <= HOME_M

    /** Утро, к которому телефон ребёнка обязан прислать запись нового дня, если вчера выключил место. */
    val MORNING: java.time.LocalTime = java.time.LocalTime.of(8, 0)

    /**
     * До какого момента (мс) молчание выключенного телефона ребёнка — не «нет связи» (сборка 66; 13.11.2026 место
     * Ивана пришло в 07:19 с [BEFORE] и уроками до 12:55, а в 12:45 телефон не включил место — родитель ничего не узнал,
     * потому что выключенное считалось молчащим законно навсегда). [BEFORE] — до конца уроков минус [LEAD_MIN] в день
     * [Mesto.lessonsDay]; остальные причины и [BEFORE] без конца уроков — до [MORNING] следующего за отправкой дня.
     * Не выключено — null.
     */
    fun pauseEndsAt(m: Mesto, zone: java.time.ZoneId): Long? {
        if (m.paused == null) return null
        val sentDay = java.time.Instant.ofEpochMilli(m.sentAt).atZone(zone).toLocalDate()
        val nextMorning = sentDay.plusDays(1).atTime(MORNING).atZone(zone).toInstant().toEpochMilli()
        if (m.paused != BEFORE) return nextMorning
        val day = m.lessonsDay?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
        val end = m.lessonsEnd?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() }
        if (day == null || end == null) return nextMorning
        return day.atTime(end.minusMinutes(LEAD_MIN)).atZone(zone).toInstant().toEpochMilli()
    }

    /**
     * Точка старше — телефон ребёнка сам просит свежую (сборка 91; было 10 мин в сборке 78). 18.11.2026 подписка у
     * Ивана молчала 40 мин, уходила точка 15:40 у остановки, пока он ехал домой.
     */
    const val ASK_FRESH_MS = 90_000L

    /** Просить свежую точку: её нет или последняя старше [ASK_FRESH_MS]. */
    fun needFresh(nowMs: Long, lastFixMs: Long?): Boolean = lastFixMs == null || nowMs - lastFixMs > ASK_FRESH_MS

    /**
     * Подпись времени точки на карте родителя (сборка 91): «15:40» — сегодня, «20.11 15:40» — другой день.
     */
    fun fixTime(atMs: Long, nowMs: Long, zone: java.time.ZoneId): String {
        val t = java.time.Instant.ofEpochMilli(atMs).atZone(zone)
        val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val hm = String.format(java.util.Locale.ROOT, "%02d:%02d", t.hour, t.minute)
        return if (t.toLocalDate() == today) hm else String.format(java.util.Locale.ROOT, "%02d.%02d %s", t.dayOfMonth, t.monthValue, hm)
    }

    /** Самое долгое ожидание телефона ребёнка между проверками, пока место выключено. */
    const val SLEEP_CHECK_MS = 15 * 60_000L

    /**
     * Через сколько мс телефону ребёнка проснуться и проверить снова (сборка 66): следит — через минуту; место
     * выключено до конца уроков — ровно к [Mode.Sleep.until], но не позже [SLEEP_CHECK_MS]; иначе — [SLEEP_CHECK_MS].
     * Время берётся будильником системы: обычная пауза в спящем телефоне не идёт, и место не включалось.
     */
    fun nextWakeMs(mode: Mode, now: java.time.LocalTime): Long = when (mode) {
        Mode.Track -> 60_000L
        is Mode.Sleep -> {
            val until = mode.until
            if (until == null || !until.isAfter(now)) SLEEP_CHECK_MS
            else java.time.Duration.between(now, until).toMillis().coerceIn(60_000L, SLEEP_CHECK_MS)
        }
    }

    /** Выключенное место ещё в силе: телефон ребёнка вправе молчать. */
    fun pauseHolds(m: Mesto, nowMs: Long, zone: java.time.ZoneId): Boolean =
        pauseEndsAt(m, zone)?.let { nowMs < it } ?: false

    /** Что показать родителю у выключенного. */
    fun describe(reason: String?): String? = when (reason) {
        HOME -> "дома — место выключено до завтра"
        BEFORE -> "на уроках — место включится после уроков"
        NO_LESSONS -> "уроков сегодня нет — место выключено"
        LATE -> "вечер — место выключено до завтра"
        else -> null
    }
}

object LessonsEnd {
    /**
     * Конец занятий для тревоги «не дома после уроков»: позднее из своего расписания родителя [own] и присланного
     * телефоном ребёнка на сегодня [today] (ISO). Присланное за другой день не считается.
     */
    fun pick(own: java.time.LocalTime?, m: Mesto, today: String): java.time.LocalTime? {
        val sent = if (m.lessonsDay == today) m.lessonsEnd?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() } else null
        return listOfNotNull(own, sent).maxOrNull()
    }
}

object Geo {
    /** Расстояние по поверхности Земли, м (гаверсинус). */
    fun distanceM(a: Point, b: Point): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(a.lat)) * Math.cos(Math.toRadians(b.lat)) * Math.sin(dLon / 2).let { it * it }
        return 2 * r * Math.asin(Math.min(1.0, Math.sqrt(h)))
    }

    /** «150 м», «2,3 км». */
    fun describe(m: Double): String =
        if (m < 1000) "${(m / 10).toInt() * 10} м" else String.format(java.util.Locale("ru"), "%.1f км", m / 1000)
}
