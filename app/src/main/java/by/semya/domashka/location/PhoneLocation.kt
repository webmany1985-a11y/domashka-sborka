package by.semya.domashka.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import by.semya.domashka.core.route.WalkToStop
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Где сейчас телефон — для маршрута домой. Без сервисов Google: LocationManager, текущее положение по сети или GPS
 * (Android 11+), иначе последнее известное не старше 10 минут. Разрешение проверяет экран. null — не удалось.
 */
object PhoneLocation {
    @SuppressLint("MissingPermission")
    suspend fun current(context: Context, timeoutMs: Long = 15_000): Location? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter {
            runCatching { lm.isProviderEnabled(it) }.getOrDefault(false)
        }
        val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && providers.isNotEmpty()) {
            val fresh = withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<Location?> { cont ->
                    val signal = android.os.CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    runCatching {
                        lm.getCurrentLocation(providers.first(), signal, context.mainExecutor) { loc -> if (cont.isActive) cont.resume(loc) }
                    }.onFailure { if (cont.isActive) cont.resume(null) }
                }
            }
            if (fresh != null) return fresh
        }
        return last?.takeIf { System.currentTimeMillis() - it.time < 10 * 60_000 }
    }

    /**
     * Свежая точка телефона для «сколько идти до остановки» (сборка 66): текущее положение (Android 11+), иначе
     * последнее известное не старше [WalkToStop.MAX_FIX_AGE_MS]. Возраст — по часам с загрузки телефона
     * (elapsedRealtimeNanos), а не по времени точки: часы телефона могут быть сдвинуты. null — свежей точки нет.
     */
    @SuppressLint("MissingPermission")
    suspend fun fix(context: Context, timeoutMs: Long = 10_000): WalkToStop.Fix? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            runCatching { lm.isProviderEnabled(it) }.getOrDefault(false)
        }
        if (providers.isEmpty()) return null
        fun Location.toFix(): WalkToStop.Fix {
            val age = (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000
            return WalkToStop.Fix(latitude, longitude, age, if (hasAccuracy()) accuracy else null)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Сначала по сети — быстро; GPS в помещении может не ответить за отведённое время
            val order = providers.sortedBy { if (it == LocationManager.NETWORK_PROVIDER) 0 else 1 }
            for (p in order) {
                val loc = withTimeoutOrNull(timeoutMs / order.size) {
                    suspendCancellableCoroutine<Location?> { cont ->
                        val signal = android.os.CancellationSignal()
                        cont.invokeOnCancellation { signal.cancel() }
                        runCatching { lm.getCurrentLocation(p, signal, context.mainExecutor) { l -> if (cont.isActive) cont.resume(l) } }
                            .onFailure { if (cont.isActive) cont.resume(null) }
                    }
                }
                if (loc != null) return loc.toFix()
            }
        }
        return providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .map { it.toFix() }.filter { it.ageMs in 0..WalkToStop.MAX_FIX_AGE_MS }.minByOrNull { it.ageMs }
    }

    /**
     * Живые точки телефона (сборка 88): GPS и сеть раз в [intervalMs], пока собирается поток (экран «Домой» открыт).
     * Закрыли экран — подписка снимается, батарея не тратится. Разрешение проверяет экран.
     */
    @SuppressLint("MissingPermission")
    fun updates(context: Context, intervalMs: Long = 3_000): kotlinx.coroutines.flow.Flow<WalkToStop.Fix> =
        kotlinx.coroutines.flow.callbackFlow {
            val lm = context.getSystemService(LocationManager::class.java)
            if (lm == null) { close(); return@callbackFlow }
            val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
                runCatching { lm.isProviderEnabled(it) }.getOrDefault(false)
            }
            val listener = object : android.location.LocationListener {
                override fun onLocationChanged(l: Location) {
                    val age = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000
                    trySend(WalkToStop.Fix(l.latitude, l.longitude, age, if (l.hasAccuracy()) l.accuracy else null))
                }
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            providers.forEach { p ->
                runCatching { lm.requestLocationUpdates(p, intervalMs, 0f, listener, android.os.Looper.getMainLooper()) }
            }
            awaitClose { runCatching { lm.removeUpdates(listener) } }
        }

    fun enabled(context: Context): Boolean {
        val lm = context.getSystemService(LocationManager::class.java) ?: return false
        return runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }
            .getOrDefault(false)
    }
}
