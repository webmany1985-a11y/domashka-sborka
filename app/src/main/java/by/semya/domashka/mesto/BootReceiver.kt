package by.semya.domashka.mesto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import by.semya.domashka.DomashkaApp

/** После перезагрузки телефона — снова отслеживать (на Xiaomi нужен «Автозапуск» для «Домашки»). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as DomashkaApp
        runCatching { MestoHub.apply(context, app.container.settingsStore.settings.value) }
    }
}
