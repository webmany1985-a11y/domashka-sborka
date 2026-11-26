package by.semya.domashka.storage

import android.util.Log
import by.semya.domashka.core.io.AtomicFiles
import by.semya.domashka.core.journal.JournalCodec
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalExport
import by.semya.domashka.core.journal.JournalFormatException
import by.semya.domashka.core.journal.JournalPolicy
import by.semya.domashka.ui.viewmodel.JournalBook
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Журнал запросов к модели и бесед: файл `files/journal.json`
 * (формат — core/journal/JournalCodec).
 *
 * - [record] не блокирует и не бросает: запись попадает в очередь, диск
 *   пишет фоновая корутина (несколько записей подряд — одной записью файла);
 * - перед сохранением (в flush, на IO) запись очищается от секретов ([JournalPolicy.prepare]):
 *   образцы (sk-…, Bearer, ghp_…) и буквальные значения из [secrets];
 * - не больше [JournalPolicy.MAX_ENTRIES] записей и ~2 МБ, старые удаляются;
 * - запись файла атомарная; повреждённый файл не затирается, а откладывается
 *   в `journal.bad-<время>.json`, журнал начинается заново.
 */
class JournalStore(
    private val file: File,
    private val exportDir: File,
    /** Строка о приложении и телефоне — первой строкой выгрузки. */
    private val header: () -> String,
    /** Ключ и токен из хранилища — вырезаются из записей буквально. */
    private val secrets: () -> List<String> = { emptyList() },
    private val clock: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : JournalBook {
    private val mutex = Mutex()
    private val pending = ConcurrentLinkedQueue<JournalEntry>()

    /** Последнее состояние файла в памяти; null — ещё не читали. */
    private var cache: MutableList<JournalEntry>? = null

    override fun record(entry: JournalEntry) {
        try {
            // Только в очередь: secrets() расшифровывает хранилище — это в flush, на IO, а не в потоке вызова
            pending.add(entry)
            scope.launch { flush() }
        } catch (e: Throwable) {
            Log.w(TAG, "Запись в журнал не принята", e)
        }
    }

    /** Новые первыми. */
    override suspend fun load(): List<JournalEntry> {
        flush()
        return mutex.withLock { withContext(Dispatchers.IO) { entries().sortedByDescending { it.at } } }
    }

    override suspend fun clear() {
        mutex.withLock {
            withContext(Dispatchers.IO) {
                pending.clear()
                cache = ArrayList()
                runCatching { if (file.exists()) AtomicFiles.writeText(file, JournalCodec.encode(emptyList())) }
                    .onFailure { Log.w(TAG, "Журнал не очищен", it) }
            }
        }
    }

    /** Журнал текстом в cache/zhurnal/ (путь открыт FileProvider) — для «Поделиться». */
    override suspend fun exportFile(): File {
        val text = exportText()
        return withContext(Dispatchers.IO) {
            exportDir.mkdirs()
            exportDir.listFiles()?.forEach { it.delete() }
            val out = File(exportDir, "domashka-zhurnal-${JournalExport.time(clock()).replace(' ', '_').replace(':', '-').substringBefore('.')}.txt")
            try {
                AtomicFiles.writeText(out, text)
            } catch (e: IOException) {
                throw IOException("Не удалось подготовить файл журнала (возможно, нет места)", e)
            }
            out
        }
    }

    /** Весь журнал текстом для человека (старые первыми); секреты вырезаны. */
    suspend fun exportText(): String {
        flush()
        val list = mutex.withLock { withContext(Dispatchers.IO) { entries().toList() } }
        return JournalExport.text(list, header(), clock())
    }

    /** Записать всё, что накопилось в очереди. Безопасно вызывать параллельно. */
    suspend fun flush() {
        // Берём замок и при пустой очереди: так ждём и запись, начатую фоновой корутиной
        mutex.withLock {
            withContext(Dispatchers.IO) {
                val batch = ArrayList<JournalEntry>()
                while (true) batch.add(pending.poll() ?: break)
                if (batch.isEmpty()) return@withContext
                val secretValues = runCatching { secrets() }.getOrDefault(emptyList())
                for (i in batch.indices) batch[i] = JournalPolicy.prepare(batch[i], secretValues)
                val list = entries()
                list.addAll(batch)
                val trimmed = JournalPolicy.trim(list)
                cache = trimmed.toMutableList()
                try {
                    AtomicFiles.writeText(file, JournalCodec.encode(trimmed))
                } catch (e: IOException) {
                    // Журнал не должен ломать работу: остаётся в памяти до следующей удачной записи
                    Log.w(TAG, "Журнал не записан на диск", e)
                }
            }
        }
    }

    /** Под mutex. */
    private fun entries(): MutableList<JournalEntry> {
        cache?.let { return it }
        val loaded = readFile()
        cache = loaded
        return loaded
    }

    private fun readFile(): MutableList<JournalEntry> {
        if (!file.exists()) return ArrayList()
        return try {
            val text = file.readText(Charsets.UTF_8)
            if (text.isBlank()) ArrayList() else JournalCodec.decode(text).toMutableList()
        } catch (e: JournalFormatException) {
            quarantine()
            ArrayList()
        } catch (e: IOException) {
            Log.w(TAG, "Журнал не читается", e)
            ArrayList()
        }
    }

    private fun quarantine() {
        val bad = File(file.parentFile, "${file.nameWithoutExtension}.bad-${clock()}.json")
        if (!runCatching { file.renameTo(bad) }.getOrDefault(false)) runCatching { file.delete() }
    }

    private companion object {
        const val TAG = "DomashkaJournal"
    }
}
