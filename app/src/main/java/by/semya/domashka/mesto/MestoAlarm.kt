package by.semya.domashka.mesto

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import by.semya.domashka.DomashkaApp

/**
 * Будильник службы места (сборка 66). 13.11.2026 телефон ученика выключил место «до конца уроков» и в 12:45 не
 * включил: служба ждала обычной паузой, а в спящем телефоне она не идёт; 11–12.11 записей не было весь день —
 * служба была выгружена и сама не поднималась. Будильник системы будит телефон и в спящем режиме и поднимает
 * службу, если её выгрузили: служба получает [ACTION_TICK] и сразу делает очередную проверку.
 */
object MestoAlarm {
    const val ACTION_TICK = "by.semya.domashka.mesto.TICK"
    private const val REQUEST = 7302

    /** Разбудить через [delayMs] мс; прежний будильник заменяется. */
    fun schedule(context: Context, delayMs: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val at = SystemClock.elapsedRealtime() + delayMs.coerceAtLeast(1_000L)
        val pi = pending(context)
        runCatching {
            val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
        }
    }

    fun cancel(context: Context) {
        runCatching { context.getSystemService(AlarmManager::class.java)?.cancel(pending(context)) }
    }

    private fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST, Intent(context, Receiver::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Будильник сработал: служба работает — очередная проверка сейчас; выгружена — запустить снова. */
    class Receiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_TICK) return
            val app = context.applicationContext as? DomashkaApp ?: return
            runCatching { MestoHub.apply(context, app.container.settingsStore.settings.value, tick = true) }
        }
    }
}
