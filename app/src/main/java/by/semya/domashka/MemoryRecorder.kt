package by.semya.domashka

import android.os.Debug
import java.io.File

/**
 * Запись расхода памяти (сборка 48). На телефоне Ивана (бюджетный телефон, 1,8 ГБ, Android 10) «Домашку» закрывает не
 * ошибка, а система при нехватке памяти (отчёт телефона 30.10.2026: lowmemorykiller, процесс занимал 1,1 ГБ через
 * 12 с после запуска). Такое закрытие не проходит через обработчик ошибок, поэтому раз в полторы секунды в файл
 * пишется, сколько занято и на каком экране; при следующем запуске, если перед закрытием памяти было много, записи
 * уходят в журнал «Нехватка памяти».
 */
object MemoryRecorder {
    @Volatile var screen: String = "запуск"
    private const val FILE = "pamyat.txt"
    private const val KEEP = 40
    private const val STEP_MS = 1_500L
    /** Больше этого перед закрытием — запись в журнал, МБ. */
    const val ALARM_MB = 400

    fun start(dir: File) {
        val f = File(dir, FILE)
        val lines = ArrayDeque<String>()
        val t0 = System.currentTimeMillis()
        Thread({
            while (true) {
                runCatching {
                    lines.addLast(sample(System.currentTimeMillis() - t0))
                    while (lines.size > KEEP) lines.removeFirst()
                    f.writeText("$t0\n" + lines.joinToString("\n"))
                }
                Thread.sleep(STEP_MS)
            }
        }, "pamyat").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    /** «12,0 с; всего 980 МБ; Java 40; натив 850; экран home». */
    private fun sample(ms: Long): String {
        val rss = runCatching {
            File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS:") }
                ?.filter(Char::isDigit)?.toLong()?.div(1024)
        }.getOrNull()
        val rt = Runtime.getRuntime()
        val java = (rt.totalMemory() - rt.freeMemory()) / 1_048_576
        val native = Debug.getNativeHeapAllocatedSize() / 1_048_576
        return "%.1f с; всего %s МБ; Java %d; натив %d; экран %s".format(ms / 1000f, rss ?: "?", java, native, screen)
    }

    /** Прошлый запуск: текст для журнала, если перед закрытием занято больше [ALARM_MB]; файл удаляется. */
    fun takeAlarm(dir: File): Pair<Long, String>? {
        val f = File(dir, FILE)
        if (!f.exists()) return null
        val text = runCatching { f.readText() }.getOrNull()
        f.delete()
        return alarm(text ?: return null)
    }

    internal fun alarm(text: String): Pair<Long, String>? {
        val at = text.substringBefore('\n').toLongOrNull() ?: return null
        val rows = text.substringAfter('\n').lines().filter { it.isNotBlank() }
        val peak = rows.maxOfOrNull { r -> Regex("""всего (\d+)""").find(r)?.groupValues?.get(1)?.toInt() ?: 0 } ?: 0
        if (peak < ALARM_MB) return null
        return at to "Перед закрытием занято до $peak МБ (последние записи, раз в 1,5 с):\n" + rows.joinToString("\n")
    }
}
