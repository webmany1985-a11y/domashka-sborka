package by.semya.domashka

import android.app.Application
import by.semya.domashka.storage.TextbookDownloader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Держит [AppContainer] — ручное внедрение зависимостей вместо Hilt (см. README). */
class DomashkaApp : Application() {
    val container: AppContainer by lazy { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        installCrashRecorder()
        val memoryAlarm = runCatching { MemoryRecorder.takeAlarm(filesDir) }.getOrNull()
        MemoryRecorder.start(filesDir)
        // Учебники, докачанные, пока приложение было закрыто, попадают в «Мои книги» сразу при запуске;
        // настройки читаются в фоне, не на главном потоке
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            if (TextbookDownloader.hasPending(this@DomashkaApp)) runCatching { container.textbookDownloads.refresh() }
            // Отслеживание (сборка 34): служба поднимается при каждом запуске, если включено
            runCatching { by.semya.domashka.mesto.MestoHub.apply(this@DomashkaApp, container.settingsStore.settings.value) }
            // Прошлое падение — в журнал «Домашки»: «Для родителя» → «Журнал» → «Поделиться»
            runCatching { recordLastCrash() }
            memoryAlarm?.let { (at, text) ->
                runCatching {
                    container.journal.record(
                        by.semya.domashka.core.journal.JournalEntry(
                            id = java.util.UUID.randomUUID().toString(), at = at,
                            kind = by.semya.domashka.core.journal.JournalKind.ERROR, operation = "Нехватка памяти",
                            error = text,
                        ),
                    )
                }
            }
        }
    }

    /**
     * Падение приложения (сборка 47): до этого не записывалось нигде, и причину вылетов на телефоне Ивана (бюджетный телефон,
     * 2 ГБ) установить было не по чему. При падении текст ошибки пишется сразу в файл (журнал пишется не мгновенно),
     * при следующем запуске переносится в журнал; затем — обычная обработка системы.
     */
    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val mem = Runtime.getRuntime().let { "память: занято ${(it.totalMemory() - it.freeMemory()) / 1_048_576} из ${it.maxMemory() / 1_048_576} МБ" }
                java.io.File(filesDir, CRASH_FILE).writeText(
                    "${System.currentTimeMillis()}\nПоток: ${thread.name}; $mem\n" + error.stackTraceToString().take(6_000),
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun recordLastCrash() {
        val f = java.io.File(filesDir, CRASH_FILE)
        if (!f.exists()) return
        val lines = f.readText()
        val at = lines.substringBefore('\n').toLongOrNull() ?: System.currentTimeMillis()
        container.journal.record(
            by.semya.domashka.core.journal.JournalEntry(
                id = java.util.UUID.randomUUID().toString(), at = at,
                kind = by.semya.domashka.core.journal.JournalKind.ERROR, operation = "Приложение упало",
                error = by.semya.domashka.core.eschools.EschoolsLogRedactor.redact(lines.substringAfter('\n')),
            ),
        )
        f.delete()
    }

    private companion object {
        const val CRASH_FILE = "poslednee-padenie.txt"
    }
}
