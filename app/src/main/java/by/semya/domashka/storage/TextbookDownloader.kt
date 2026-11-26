package by.semya.domashka.storage

import android.content.Context
import android.content.SharedPreferences
import by.semya.domashka.core.Language
import by.semya.domashka.core.book.BookFormatException
import by.semya.domashka.core.catalog.DirectLink
import by.semya.domashka.core.catalog.NoDirectLinkException
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookSourceException
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.ui.viewmodel.TextbookDownloadState
import by.semya.domashka.ui.viewmodel.TextbookDownloads
import by.semya.domashka.ui.viewmodel.TextbookSource
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Скачивание учебников системным DownloadManager: без предела размера, с докачкой с места обрыва
 * (Range — на стороне системы; статический файл портала отвечает 206), переживает закрытие
 * приложения и перезагрузку телефона.
 *
 * Порядок: прямая ссылка (`POST getbookurl.php`, только https и только хост портала) → запрос в
 * системный загрузчик → связка «id учебника → номер загрузки» и сведения об учебнике в
 * SharedPreferences (переживает перезапуск) → опрос состояния раз в [pollMs], пока есть
 * незавершённые → готовый файл уходит в [BookLibrary.importFile] (с sourceId — повтор не делает
 * копию) → файл и запись загрузчика убираются. Файл сначала переносится в книги, и только потом
 * `remove` — он удаляет и файл, поэтому порядок обратный нельзя.
 *
 * Подхват после закрытия приложения — [refresh] при запуске и при открытии экранов книг; приёмник
 * ACTION_DOWNLOAD_COMPLETE в манифесте не заводился: разбор 58 МБ PDF за время жизни приёмника
 * (≈10 с, goAsync) не уложить, а фоновая служба запрещена правилами проекта. Файл до подхвата
 * надёжно лежит в каталоге приложения, уведомление «Загрузка завершена» система показывает сама.
 *
 * Если портал не дал прямой ссылки — запасной путь [fallback] (прежний POST getbook, без докачки).
 */
class TextbookDownloader(
    private val library: BookLibrary,
    private val system: SystemDownloads,
    private val prefs: SharedPreferences,
    private val transport: PortalTransport = HttpPortalTransport(),
    private val fallback: TextbookSource? = null,
    private val journal: JournalSink = JournalSink.NONE,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val pollMs: Long = POLL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) : TextbookDownloads {
    private val mutex = Mutex()
    private val _states = MutableStateFlow<Map<String, TextbookDownloadState>>(emptyMap())
    override val states: StateFlow<Map<String, TextbookDownloadState>> = _states.asStateFlow()

    /** Названия: из сохранённых связок (переживают перезапуск) и из начатых в этом запуске. */
    private val _titles = MutableStateFlow<Map<String, String>>(emptyMap())
    override val titles: StateFlow<Map<String, String>> = _titles.asStateFlow()

    init {
        // SharedPreferences читаются в фоне: конструктор зовут с главного потока
        scope.launch { _titles.value = bindings().mapValues { it.value.entry.title } + _titles.value }
    }

    // под mutex
    private val starting = HashSet<String>()
    private val workers = HashMap<String, Job>()

    /** Отменённые, пока шёл запрос ссылки: [start] после ответа портала ничего не ставит. */
    private val cancelledWhileStarting = HashSet<String>()
    private var pollJob: Job? = null

    override suspend fun start(entry: TextbookEntry) {
        val begun = clock()
        // отменённый разбор прежней загрузки дорабатывает (убирает свой файл): новую ставим после него
        val old = mutex.withLock { workers[entry.id]?.takeIf { it.isCancelled } }
        old?.join()
        mutex.withLock {
            library.findBySource(entry.id)?.let {
                setState(entry.id, TextbookDownloadState.Done(it.id))
                return
            }
            if (entry.id in starting || entry.id in workers) return
            val bound = bindings()[entry.id]
            if (bound != null) {
                if (system.query(listOf(bound.downloadId)).containsKey(bound.downloadId)) {
                    ensurePolling()
                    return
                }
                dropBinding(entry.id) // загрузку убрали из системы — начинаем заново
            }
            starting += entry.id
            cancelledWhileStarting -= entry.id
            _titles.value += (entry.id to entry.title)
            setState(entry.id, TextbookDownloadState.Queued)
        }
        try {
            val url = try {
                DirectLink.parse(withRetry { transport.bookUrl(entry.id) })
            } catch (e: IOException) {
                // нет ссылки или портал отказал (4xx, кроме 429): запасной путь; чужой хост и сбои сети — ошибка
                val noLink = (e is NoDirectLinkException && !e.foreignHost) ||
                    (e is PortalHttpException && e.code in 400..499 && e.code != 429)
                if (!noLink || fallback == null) throw e
                log("Скачивание учебника: нет прямой ссылки", entry, e.message, JournalKind.ERROR, begun)
                if (!mutex.withLock { entry.id in cancelledWhileStarting }) runFallback(entry, begun)
                return
            }
            if (mutex.withLock { entry.id in cancelledWhileStarting }) return // отменили, пока шёл запрос ссылки
            val id = withContext(Dispatchers.IO) { system.enqueue(url, DIR, "${entry.id}.pdf", entry.title) }
            val cancelled = mutex.withLock {
                if (entry.id in cancelledWhileStarting) {
                    true
                } else {
                    saveBinding(Binding(entry, id))
                    setState(entry.id, TextbookDownloadState.Queued)
                    ensurePolling()
                    false
                }
            }
            if (cancelled) {
                runCatching { system.remove(id) }
                return
            }
            log("Скачивание учебника: поставлено в очередь загрузчика", entry, url, JournalKind.LESSON_EVENT, begun)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                mutex.withLock { if (bindings()[entry.id] == null && entry.id !in workers) _states.value -= entry.id }
            }
            throw e
        } catch (e: IOException) {
            fail(entry, friendly(e).message ?: "Не удалось начать загрузку", begun, e)
        } catch (e: RuntimeException) {
            fail(entry, "Не удалось начать загрузку: система отказала", begun, e)
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    starting -= entry.id
                    cancelledWhileStarting -= entry.id
                }
            }
        }
    }

    override suspend fun cancel(entryId: String) {
        mutex.withLock {
            if (entryId in starting) cancelledWhileStarting += entryId
            // запись из workers убирает само задание в finally (после уборки своего файла)
            workers[entryId]?.cancel()
            bindings()[entryId]?.let { b ->
                runCatching { system.remove(b.downloadId) } // удаляет и недокачанный файл
                dropBinding(entryId)
                log("Скачивание учебника: отменено", b.entry, null, JournalKind.LESSON_EVENT, clock())
            }
            _states.value -= entryId
            _titles.value -= entryId
        }
    }

    override suspend fun refresh() {
        tick()
        mutex.withLock { if (bindings().isNotEmpty()) ensurePolling() }
    }

    // ---- опрос ----

    /** Под mutex. Один опросчик на процесс; сам выходит, когда незавершённых загрузок нет. */
    private fun ensurePolling() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                try {
                    tick()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // сбой одного опроса не должен убить слежение: загрузка идёт в системе
                }
                val finished = mutex.withLock {
                    val done = bindings().isEmpty() && workers.isEmpty()
                    if (done) pollJob = null
                    done
                }
                if (finished) break
                pause(pollMs)
            }
        }
    }

    private suspend fun tick() {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val all = bindings()
                if (all.isEmpty()) return@withLock
                val rows = system.query(all.values.map { it.downloadId })
                for ((id, bound) in all) {
                    if (id in workers) continue
                    val row = rows[bound.downloadId]
                    if (row == null) {
                        // удалили в «Загрузках» системы: следить не за чем
                        dropBinding(id)
                        _states.value -= id
                        _titles.value -= id
                        continue
                    }
                    when (row.status) {
                        SystemStatus.PENDING -> setState(id, TextbookDownloadState.Queued)
                        SystemStatus.RUNNING -> setState(id, TextbookDownloadState.Running(row.bytes, row.total))
                        SystemStatus.PAUSED -> {
                            val prev = _states.value[id]
                            setState(id, TextbookDownloadState.Paused(row.bytes, row.total, pausedText(row.reason)))
                            if (prev !is TextbookDownloadState.Paused) {
                                log("Скачивание учебника: пауза", bound.entry, pausedText(row.reason), JournalKind.LESSON_EVENT, clock())
                            }
                        }
                        SystemStatus.FAILED -> {
                            val text = failedText(row.reason)
                            runCatching { system.remove(bound.downloadId) }
                            dropBinding(id)
                            setState(id, TextbookDownloadState.Failed(text))
                            log("Скачивание учебника: сбой загрузчика", bound.entry, "причина ${row.reason}", JournalKind.ERROR, clock(), text)
                        }
                        SystemStatus.SUCCESSFUL -> {
                            setState(id, TextbookDownloadState.Importing)
                            workers[id] = launchImport(bound, row.localPath)
                        }
                    }
                }
            }
        }
    }

    /** Под mutex: задание запускается после того, как попало в [workers]. */
    private fun launchImport(bound: Binding, localPath: String?): Job {
        val entry = bound.entry
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val begun = clock()
            val self = coroutineContext[Job]
            val file = locateFile(entry.id, localPath)
            var outcome: TextbookDownloadState
            try {
                if (file == null || !file.isFile) throw BookFormatException("Скачанный файл не найден. Скачайте учебник ещё раз")
                if (!looksLikePdf(file)) throw BookFormatException("Портал вместо учебника прислал другую страницу. Попробуйте позже")
                val info = library.importFile(
                    file,
                    "${entry.id}.pdf",
                    ImportMeta(title = entry.title, author = entry.authors, sourceId = entry.id, language = entry.language, grade = entry.grade),
                )
                outcome = TextbookDownloadState.Done(info.id)
                log(
                    "Скачивание учебника: готово", entry,
                    "глав в книге: ${info.chapterCount}${if (info.textless) ", страницами-картинками" else ""}",
                    JournalKind.LESSON_EVENT, begun,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: OutOfMemoryError) {
                outcome = TextbookDownloadState.Failed(FileBookLibrary.PDF_TOO_BIG)
                log("Скачивание учебника: сбой разбора", entry, null, JournalKind.ERROR, begun, FileBookLibrary.PDF_TOO_BIG)
            } catch (e: IOException) {
                val text = e.message ?: "Не удалось добавить учебник в «Мои книги»"
                outcome = TextbookDownloadState.Failed(text)
                log("Скачивание учебника: сбой разбора", entry, null, JournalKind.ERROR, begun, text)
            } finally {
                withContext(NonCancellable) {
                    // порядок важен: сначала файл перенесён/удалён, потом remove (он удаляет и файл)
                    mutex.withLock {
                        // отменили и сразу скачали заново: файл и связка принадлежат уже новой загрузке
                        val current = bindings()[entry.id]
                        if (current == null || current.downloadId == bound.downloadId) {
                            file?.delete()
                            runCatching { system.remove(bound.downloadId) }
                            dropBinding(entry.id)
                        }
                        if (workers[entry.id] === self) workers.remove(entry.id)
                    }
                }
            }
            ensureActive() // отменили, пока разбирали: состояние уже убрано в cancel()
            mutex.withLock { setState(entry.id, outcome) }
        }
        job.start()
        return job
    }

    /**
     * Готовый файл: путь от загрузчика (если файл на месте и имя наше — номер загрузки мог быть
     * переиспользован), иначе ожидаемое место в каталоге приложения.
     */
    private fun locateFile(entryId: String, localPath: String?): File? {
        val ours = Regex("${Regex.escape(entryId)}(-\\d+)?\\.pdf")
        val reported = localPath?.let(::File)?.takeIf { it.isFile && ours.matches(it.name) }
        if (reported != null) return reported
        return system.targetFile(DIR, "$entryId.pdf")
    }

    // ---- запасной путь: прежний POST getbook, без докачки ----

    private suspend fun runFallback(entry: TextbookEntry, begun: Long) {
        val source = fallback ?: return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                val info = source.download(entry) { bytes, total ->
                    _states.value += (entry.id to TextbookDownloadState.Running(bytes, total))
                }
                mutex.withLock { setState(entry.id, TextbookDownloadState.Done(info.id)) }
                log("Скачивание учебника: готово запасным путём", entry, "без докачки", JournalKind.LESSON_EVENT, begun)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                fail(entry, e.message ?: "Не удалось скачать учебник", begun, e)
            } catch (e: RuntimeException) {
                fail(entry, "Не удалось скачать учебник", begun, e)
            } finally {
                withContext(NonCancellable) { mutex.withLock { if (workers[entry.id] === self) workers.remove(entry.id) } }
            }
        }
        mutex.withLock { workers[entry.id] = job }
        job.start()
    }

    // ---- связки ----

    private class Binding(val entry: TextbookEntry, val downloadId: Long)

    private fun bindings(): Map<String, Binding> {
        val raw = prefs.getString(KEY, null) ?: return emptyMap()
        return try {
            val root = JSONObject(raw)
            val out = LinkedHashMap<String, Binding>()
            for (id in root.keys()) {
                val o = root.getJSONObject(id)
                out[id] = Binding(
                    TextbookEntry(
                        id = id,
                        title = o.optString("title"),
                        authors = o.optString("authors"),
                        year = if (o.has("year")) o.optInt("year") else null,
                        grade = if (o.has("grade")) o.optInt("grade") else null,
                        teachingLanguage = o.optString("teachingLanguage"),
                        language = runCatching { Language.valueOf(o.optString("language")) }.getOrDefault(Language.RU),
                    ),
                    o.getLong("downloadId"),
                )
            }
            out
        } catch (e: org.json.JSONException) {
            emptyMap() // испорченную запись не разбираем: загрузчик свои загрузки не потеряет, но связь потеряна
        }
    }

    private fun saveBinding(b: Binding) {
        val root = rawRoot()
        root.put(
            b.entry.id,
            JSONObject()
                .put("downloadId", b.downloadId)
                .put("title", b.entry.title)
                .put("authors", b.entry.authors)
                .apply {
                    b.entry.year?.let { put("year", it) }
                    b.entry.grade?.let { put("grade", it) }
                }
                .put("teachingLanguage", b.entry.teachingLanguage)
                .put("language", b.entry.language.name),
        )
        prefs.edit().putString(KEY, root.toString()).commit()
    }

    private fun dropBinding(id: String) {
        val root = rawRoot()
        if (root.has(id)) {
            root.remove(id)
            prefs.edit().putString(KEY, root.toString()).commit()
        }
    }

    private fun rawRoot(): JSONObject = try {
        JSONObject(prefs.getString(KEY, null) ?: "{}")
    } catch (e: org.json.JSONException) {
        JSONObject()
    }

    // ---- мелочи ----

    private fun setState(id: String, state: TextbookDownloadState) {
        _states.value += (id to state)
    }

    private suspend fun fail(entry: TextbookEntry, text: String, begun: Long, cause: Throwable? = null) {
        val cancelled = mutex.withLock {
            val c = entry.id in cancelledWhileStarting
            if (!c) setState(entry.id, TextbookDownloadState.Failed(text))
            c
        }
        if (cancelled) return
        log("Скачивание учебника: сбой", entry, cause?.javaClass?.simpleName, JournalKind.ERROR, begun, text)
    }

    /** Повторы при обрыве и 5xx/429 — как в [TextbookPortal]: портал из облака рвёт соединение через раз. */
    private suspend fun <T> withRetry(block: () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (e is NoDirectLinkException || e is TextbookSourceException) throw e
                if (e is PortalHttpException && e.code !in RETRY_CODES) throw e
                if (attempt >= TextbookPortal.RETRIES) throw e
                pause(PAUSES_MS[attempt])
                attempt++
            }
        }
    }

    private fun friendly(e: IOException): IOException = when {
        e is TextbookSourceException || e is NoDirectLinkException -> e
        e is PortalHttpException && e.code in 500..599 -> TextbookSourceException("Портал учебников сейчас не отвечает. Попробуйте позже", e)
        e is PortalHttpException -> TextbookSourceException("Портал учебников отказал в запросе (код ${e.code}). Попробуйте позже", e)
        e is UnknownHostException || e is SocketTimeoutException ->
            TextbookSourceException("Нет связи с порталом учебников. Проверьте интернет и попробуйте ещё раз", e)
        else -> TextbookSourceException("Не удалось начать загрузку учебника. Проверьте интернет и память телефона", e)
    }

    private fun looksLikePdf(file: File): Boolean {
        val head = ByteArray(5)
        val n = file.inputStream().use { it.read(head) }
        return n == 5 && String(head, Charsets.ISO_8859_1) == "%PDF-"
    }

    private fun log(operation: String, entry: TextbookEntry, response: String?, kind: JournalKind, started: Long, error: String? = null) {
        runCatching {
            journal.record(
                JournalEntry(
                    id = UUID.randomUUID().toString(),
                    at = started,
                    kind = kind,
                    operation = operation,
                    durationMs = clock() - started,
                    request = "«${entry.title}» (id ${entry.id})",
                    response = response,
                    error = error,
                ),
            )
        }
    }

    companion object {
        const val DIR = "uchebniki"
        const val POLL_MS = 1_000L
        private const val KEY = "bindings"
        private const val PREFS = "textbook_downloads"
        private val PAUSES_MS = longArrayOf(1_000, 2_000, 4_000, 8_000)
        private val RETRY_CODES = setOf(429) + (500..599)

        /** Есть ли загрузки, за которыми надо следить (проверка без создания зависимостей при запуске). */
        fun hasPending(context: Context): Boolean = (prefs(context).getString(KEY, null)?.length ?: 0) > 2

        fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        // Значения DownloadManager.PAUSED_* / ERROR_* (константы платформы, неизменны с API 9)
        const val PAUSED_WAITING_TO_RETRY = 1
        const val PAUSED_WAITING_FOR_NETWORK = 2
        const val PAUSED_QUEUED_FOR_WIFI = 3
        const val ERROR_FILE_ERROR = 1001
        const val ERROR_UNHANDLED_HTTP_CODE = 1002
        const val ERROR_HTTP_DATA_ERROR = 1004
        const val ERROR_TOO_MANY_REDIRECTS = 1005
        const val ERROR_INSUFFICIENT_SPACE = 1006
        const val ERROR_DEVICE_NOT_FOUND = 1007
        const val ERROR_CANNOT_RESUME = 1008
        const val ERROR_FILE_ALREADY_EXISTS = 1009

        fun pausedText(reason: Int): String = when (reason) {
            PAUSED_WAITING_FOR_NETWORK -> "Нет связи — продолжит сам с того же места"
            PAUSED_WAITING_TO_RETRY -> "Связь оборвалась — повторит сам и продолжит с того же места"
            PAUSED_QUEUED_FOR_WIFI -> "Ждёт Wi-Fi — продолжит сам с того же места"
            else -> "Остановлено системой — продолжится само с того же места"
        }

        fun failedText(reason: Int): String = when {
            reason == ERROR_INSUFFICIENT_SPACE -> "На телефоне не хватает места для учебника. Освободите память и скачайте снова"
            reason == ERROR_DEVICE_NOT_FOUND -> "Память телефона недоступна для загрузки"
            reason == ERROR_CANNOT_RESUME -> "Сервер не позволил продолжить загрузку. Скачайте учебник ещё раз"
            reason == ERROR_HTTP_DATA_ERROR || reason == ERROR_TOO_MANY_REDIRECTS ->
                "Связь с порталом оборвалась, докачать не вышло. Скачайте учебник ещё раз"
            reason == ERROR_FILE_ERROR || reason == ERROR_FILE_ALREADY_EXISTS -> "Не удалось записать файл на телефон. Скачайте ещё раз"
            reason in 400..599 -> "Портал отказал в выдаче файла (код $reason). Попробуйте позже"
            else -> "Не удалось скачать учебник. Попробуйте ещё раз"
        }
    }
}
