package by.semya.domashka.mesto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import by.semya.domashka.core.mesto.GhHttp
import by.semya.domashka.core.mesto.GhReply
import by.semya.domashka.core.mesto.Mesto
import by.semya.domashka.core.mesto.MestoRepo
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.storage.SecureStore
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Отслеживание (сборка 34): общее для службы и экранов — последние места детей, состояние службы, запуск и
 * остановка, каналы уведомлений, репозиторий семьи.
 */
object MestoHub {
    private val _kids = MutableStateFlow<List<Mesto>>(emptyList())
    /** Последние места детей (телефон родителя). */
    val kids: StateFlow<List<Mesto>> = _kids
    private val _status = MutableStateFlow("")
    /** Что делает служба — строка для экрана настройки. */
    val status: StateFlow<String> = _status

    fun setKids(list: List<Mesto>) { _kids.value = list }
    fun setStatus(text: String) { _status.value = text }

    const val CHANNEL_SERVICE = "mesto_service"
    const val CHANNEL_EVENTS = "mesto_events"

    fun channels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_SERVICE, "Отслеживание работает", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CHANNEL_EVENTS, "Где дети: события", NotificationManager.IMPORTANCE_HIGH))
    }

    /**
     * Запустить службу, если отслеживание включено и ключ есть; иначе остановить и снять будильник.
     * [tick] — сработал будильник ([MestoAlarm]): работающей службе — проверка сейчас, выгруженную — поднять.
     */
    fun apply(context: Context, s: Settings, tick: Boolean = false) {
        val token = SecureStore.get(context).mestoToken
        val intent = Intent(context, MestoService::class.java)
        if (tick) intent.action = MestoAlarm.ACTION_TICK
        val on = s.mestoRole.isNotEmpty() && !s.mestoPaused
        if (on && !token.isNullOrBlank()) {
            // Служба уже на переднем плане — обычный запуск разрешён и из фона; выгружена — запуск на передний план
            val plain = tick && runCatching { context.startService(intent) }.isSuccess
            if (!plain) ContextCompat.startForegroundService(context, intent)
        } else {
            MestoAlarm.cancel(context)
            context.stopService(intent)
        }
    }

    fun repo(context: Context, s: Settings): MestoRepo? {
        val token = SecureStore.get(context).mestoToken?.takeIf { it.isNotBlank() } ?: return null
        return MestoRepo(s.mestoRepo.trim(), token, HttpGh)
    }
}

/** Запрос к api.github.com: тайм-ауты 15/30 с; ключ уходит только туда и в журнал не пишется. */
object HttpGh : GhHttp {
    override fun call(method: String, url: String, token: String, body: String?): GhReply {
        require(url.startsWith("https://api.github.com/"))
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.requestMethod = method
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("User-Agent", "Domashka-Mesto")
            conn.setRequestProperty("Authorization", "Bearer $token")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.setFixedLengthStreamingMode(bytes.size)
                conn.outputStream.use { it.write(bytes) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = runCatching { stream?.use { String(it.readBytes(), Charsets.UTF_8) } }.getOrNull().orEmpty()
            return GhReply(code, text)
        } finally {
            conn.disconnect()
        }
    }
}
