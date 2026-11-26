package by.semya.domashka.mesto

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import by.semya.domashka.DomashkaApp
import by.semya.domashka.core.diary.DayLessons
import by.semya.domashka.core.mesto.Mesto
import by.semya.domashka.core.mesto.ChildWindow
import by.semya.domashka.core.mesto.MestoJson
import by.semya.domashka.core.mesto.Watch
import by.semya.domashka.core.mesto.WatchRules
import by.semya.domashka.core.settings.HomeRoute
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.ui.MainActivity
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Служба отслеживания (сборка 34). На телефоне ребёнка — место раз в минуту, если сдвинулся больше чем на 30 м,
 * иначе раз в 5 минут (родитель видит, что телефон на связи); с сборки 38 — только после уроков и до прихода домой
 * ([ChildWindow]), остальное время GPS выключен и родителю отправлено, почему молчит. На телефоне родителя — раз в 2 минуты читает места детей и присылает события: дома, не дома,
 * не в школе, не дома после уроков, нет связи.
 */
class MestoService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false
    @Volatile private var best: Location? = null
    private val listener = LocationListener { l -> if (better(l, best)) best = l }
    /** Будильник ([MestoAlarm]) — проверить сейчас, не дожидаясь паузы. */
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val s = (application as DomashkaApp).container.settingsStore.settings.value
        MestoHub.channels(this)
        val child = s.mestoRole == Settings.MESTO_CHILD
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (child) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else 0
        val text = if (child) "Родители видят, где ты" else "Слежу, где дети"
        try {
            ServiceCompat.startForeground(this, NOTE_ID, note(text), type)
        } catch (e: Exception) {
            // Нет разрешения на место — служба места запускаться не вправе
            MestoHub.setStatus("Не запустилось: нет разрешения на место")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            if (child) runChild(s) else if (s.mestoRole == Settings.MESTO_PARENT) runParent() else stopSelf()
        } else if (intent?.action == MestoAlarm.ACTION_TICK) { holdCpu(); wake.trySend(Unit) }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        runCatching { getSystemService(LocationManager::class.java).removeUpdates(listener) }
        super.onDestroy()
    }

    /**
     * Пауза между проверками, которая идёт и в спящем телефоне (сборка 66): будильник системы через [ms] мс, до него —
     * ожидание без удержания процессора; будильник или истёкшая пауза — дальше с удержанием процессора на проверку
     * (не дольше 2 мин), чтобы запрос места и отправка успели до засыпания.
     */
    private suspend fun pause(ms: Long) {
        MestoAlarm.schedule(this, ms)
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        withTimeoutOrNull(ms) { wake.receive() }
        holdCpu()
    }

    /** Не дать телефону уснуть посреди проверки — не дольше 2 мин. */
    private fun holdCpu() {
        runCatching {
            val lock = wakeLock ?: getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "domashka:mesto").also { it.setReferenceCounted(false); wakeLock = it }
            lock.acquire(2 * 60_000L)
        }
    }

    private fun note(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, MestoHub.CHANNEL_SERVICE)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Домашка")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun update(text: String) {
        MestoHub.setStatus(text)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ||
            Build.VERSION.SDK_INT < 33
        ) runCatching { NotificationManagerCompat.from(this).notify(NOTE_ID, note(text)) }
    }

    @SuppressLint("MissingPermission")
    private fun runChild(s: Settings) {
        val lm = getSystemService(LocationManager::class.java)
        val ok = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!ok) { MestoHub.setStatus("Нет разрешения на место"); stopSelf(); return }
        val prefs = getSharedPreferences("mesto_child", MODE_PRIVATE)
        var listening = false
        fun listen(on: Boolean) {
            if (on == listening) return
            listening = on
            if (on) {
                for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                    runCatching {
                        if (lm.isProviderEnabled(p)) lm.requestLocationUpdates(p, 60_000L, 25f, listener, Looper.getMainLooper())
                        lm.getLastKnownLocation(p)?.let { if (better(it, best)) best = it }
                    }
                }
            } else runCatching { lm.removeUpdates(listener) }
        }
        val name = s.mestoChild.trim().ifEmpty { s.childName }
        scope.launch {
            val repo = MestoHub.repo(this@MestoService, s) ?: run { MestoHub.setStatus("Нет ключа"); stopSelf(); return@launch }
            var sentLoc: Location? = null
            var sentAt = 0L
            var pausedSent: String? = null
            while (isActive) {
                // Место — только после уроков и до дома (сборка 38): GPS выключен, пока не нужен
                val st = (application as DomashkaApp).container.settingsStore.settings.value
                val today = LocalDate.now().toString()
                val end = lessonsEnd(name)
                val mode = ChildWindow.decide(LocalTime.now(), today, end, prefs.getString("arrived", null))
                val now = System.currentTimeMillis()
                if (mode is ChildWindow.Mode.Sleep) {
                    listen(false)
                    val key = "$today:${mode.reason}"
                    if (pausedSent != key) {
                        // Родителю — последнее место и почему молчит, чтобы не было «нет связи»
                        val l = best ?: runCatching { lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) }.getOrNull()
                        if (l != null) {
                            val m = Mesto(name, l.latitude, l.longitude, l.accuracy, l.time, now, battery(), charging(),
                                lessonsEnd = end?.toString(), lessonsDay = end?.let { today }, paused = mode.reason)
                            val done = try { repo.put(m) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
                            if (done) pausedSent = key
                        }
                    }
                    update(
                        when (mode.reason) {
                            ChildWindow.HOME -> "Ты дома — место выключено до завтра"
                            ChildWindow.BEFORE -> "Место включится после уроков, в ${mode.until?.let { hhmm(it) } ?: "конце уроков"}"
                            ChildWindow.NO_LESSONS -> "Сегодня уроков нет — место выключено"
                            else -> "Вечер — место выключено до завтра"
                        },
                    )
                    pause(ChildWindow.nextWakeMs(mode, LocalTime.now()))
                    continue
                }
                pausedSent = null
                listen(true)
                // Подписка молчит (16.11.2026 у Ивана с 11:40 ни одной точки) — точка старше 90 с (сборка 91, было 10 мин):
                // спросить место самим, GPS, затем сеть, по 15 с (сборка 78)
                val locOff = !enabledAny(lm)
                if (!locOff && ChildWindow.needFresh(now, best?.time)) {
                    freshFix(lm)?.let { if (better(it, best)) best = it }
                }
                val l = best
                val moved = l != null && (sentLoc == null || l.distanceTo(sentLoc) > 30f)
                if (l != null && ((moved && now - sentAt >= 55_000) || now - sentAt >= 5 * 60_000)) {
                    val home = ChildWindow.atHome(MestoJson.parsePoint(st.homePoint), by.semya.domashka.core.mesto.Point(l.latitude, l.longitude), l.accuracy)
                    if (home) prefs.edit().putString("arrived", today).apply()
                    val m = Mesto(name, l.latitude, l.longitude, l.accuracy, l.time, now, battery(), charging(),
                        lessonsEnd = end?.toString(), lessonsDay = end?.let { today }, paused = if (home) ChildWindow.HOME else null,
                        locOff = locOff)
                    val done = try { repo.put(m) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
                    if (done) {
                        sentLoc = l; sentAt = now
                        if (home) { pausedSent = "$today:${ChildWindow.HOME}"; listen(false) }
                        update(if (home) "Ты дома — место выключено до завтра" else "Родители видят, где ты · ${hhmm()}")
                        if (!home && now - l.time > FRESH_MS) update(
                            if (locOff) "Включи «Местоположение» — родители не видят, где ты" else "Не получается определить место · ${hhmm()}",
                        )
                    } else MestoHub.setStatus("Не отправилось в ${hhmm()} — нет сети или ключ не подходит")
                } else if (l == null) MestoHub.setStatus(if (locOff) "Включи «Местоположение»" else "Жду, пока телефон определит место")
                pause(ChildWindow.nextWakeMs(ChildWindow.Mode.Track, LocalTime.now()))
            }
        }
    }

    private fun enabledAny(lm: LocationManager): Boolean =
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).any { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }

    /**
     * Одна свежая точка: GPS, затем сеть, на каждый — до [FIX_WAIT_MS]. Android 11+ — getCurrentLocation, раньше
     * (у Ивана бюджетный телефон) — requestSingleUpdate. null — ни один не ответил.
     */
    @SuppressLint("MissingPermission")
    private suspend fun freshFix(lm: LocationManager): Location? {
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (!runCatching { lm.isProviderEnabled(p) }.getOrDefault(false)) continue
            val loc = withTimeoutOrNull(FIX_WAIT_MS) {
                kotlinx.coroutines.suspendCancellableCoroutine<Location?> { cont ->
                    val done: (Location?) -> Unit = { l -> if (cont.isActive) cont.resumeWith(Result.success(l)) }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        val signal = android.os.CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        runCatching { lm.getCurrentLocation(p, signal, mainExecutor) { l -> done(l) } }.onFailure { done(null) }
                    } else {
                        val one = LocationListener { l -> done(l) }
                        cont.invokeOnCancellation { runCatching { lm.removeUpdates(one) } }
                        @Suppress("DEPRECATION")
                        runCatching { lm.requestSingleUpdate(p, one, Looper.getMainLooper()) }.onFailure { done(null) }
                    }
                }
            }
            if (loc != null) return loc
        }
        return null
    }

    private fun runParent() {
        val prefs = getSharedPreferences("mesto_watch", MODE_PRIVATE)
        scope.launch {
            while (isActive) {
                val s = (application as DomashkaApp).container.settingsStore.settings.value
                val repo = MestoHub.repo(this@MestoService, s)
                if (repo == null) { MestoHub.setStatus("Нет ключа"); stopSelf(); return@launch }
                try {
                    val kids = repo.readAll()
                    MestoHub.setKids(kids)
                    val rules = rules(s)
                    val state = Watch.decodeState(prefs.getString("state", null)).toMutableMap()
                    for (m in kids) {
                        val (next, events) = Watch.step(
                            state[m.name] ?: by.semya.domashka.core.mesto.WatchState(), m, rules,
                            System.currentTimeMillis(), LocalDate.now(), LocalTime.now(),
                            by.semya.domashka.core.mesto.LessonsEnd.pick(lessonsEnd(m.name), m, LocalDate.now().toString()),
                        )
                        state[m.name] = next
                        events.forEach { alert(Watch.text(it)) }
                    }
                    prefs.edit().putString("state", Watch.encodeState(state)).apply()
                    MestoHub.setStatus("Проверено в ${hhmm()} · детей: ${kids.size}")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    MestoHub.setStatus("Не проверилось в ${hhmm()} — нет сети или ключ не подходит")
                }
                pause(2 * 60_000L)
            }
        }
    }

    private fun rules(s: Settings) = WatchRules(
        home = MestoJson.parsePoint(s.homePoint),
        // Школа — остановка родителя, в подписи которой есть «школ» («У школы»)
        school = HomeRoute.parseStops(s.startStop).firstOrNull { it.name.contains("школ", ignoreCase = true) }
            ?.let { by.semya.domashka.core.mesto.Point(it.lat, it.lon) },
        afterLessonsMin = s.afterLessonsMin.toLong(),
    )

    /**
     * Конец последнего занятия сегодня у ученика с этим именем: уроки e-schools с правками времени и свои уроки
     * (факультативы), отменённые не считаются ([DayLessons]). Нет такого ученика или уроков — null.
     */
    private suspend fun lessonsEnd(name: String): LocalTime? = runCatching {
        val c = (application as DomashkaApp).container
        val pupil = c.pupilStore.pupils.value.firstOrNull { it.name.trim().equals(name.trim(), ignoreCase = true) } ?: return null
        val today = LocalDate.now().toString()
        DayLessons.lastEnd(DayLessons.build(today, c.pupilData.diary(pupil.id).load(), c.pupilData.plan(pupil.id).load()))
    }.getOrNull()

    private fun alert(text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(this, MestoHub.CHANNEL_EVENTS)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Где дети")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify((System.nanoTime() % 100_000).toInt() + 100, n) }
    }

    private fun battery(): Int? = runCatching {
        getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 }
    }.getOrNull()

    private fun charging(): Boolean = runCatching {
        val i = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }.getOrDefault(false)

    private fun hhmm(t: LocalTime = LocalTime.now()) = t.format(DateTimeFormatter.ofPattern("HH:mm"))

    companion object {
        private const val NOTE_ID = 7301

        /** Новое место лучше прежнего: свежее на минуту или точнее. */
        /** Точка старше — запросить свежую (сборка 78). */
        const val FRESH_MS = 10 * 60_000L
        const val FIX_WAIT_MS = 15_000L

        fun better(l: Location, old: Location?): Boolean =
            old == null || l.time - old.time > 60_000 || (l.accuracy <= old.accuracy && l.time >= old.time - 60_000)
    }
}
