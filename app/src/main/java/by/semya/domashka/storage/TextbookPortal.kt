package by.semya.domashka.storage

import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.catalog.TextbookCatalogParser
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookPage
import by.semya.domashka.core.catalog.TextbookQuery
import by.semya.domashka.core.catalog.TeachingLanguage
import by.semya.domashka.core.catalog.TextbookSourceException
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.ui.viewmodel.TextbookSource
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Учебники с портала e-padruchnik.adu.by (НИО): список и скачивание.
 *
 * Сеть — не на главном потоке, с тайм-аутами (в [PortalTransport]), с [RETRIES] повторами при
 * обрыве и растущей паузой (из облака портал рвёт соединение через раз). Сессия (cookie)
 * открывается один раз; список и скачивание работают и без неё, поэтому неудача сессии не
 * мешает запросу. Отмена экрана обрывает соединение сразу, а не по тайм-ауту чтения. Все сбои — IOException: [TextbookSourceException] и BookFormatException несут
 * текст по-русски для экрана. Скачанный файл разбирается [BookLibrary]; название и авторы
 * берутся из каталога, а повторное скачивание той же книги (тот же id портала) возвращает
 * уже сохранённую.
 *
 * Живой обмен с порталом проверен разово из облака (см. карточку задачи); разбор ответов — на
 * сохранённых образцах (core/src/test/resources/portal).
 */
class TextbookPortal(
    private val library: BookLibrary,
    private val cacheDir: File,
    private val transport: PortalTransport = HttpPortalTransport(),
    private val journal: JournalSink = JournalSink.NONE,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val clock: () -> Long = System::currentTimeMillis,
) : TextbookSource {
    private val sessionLock = Mutex()
    @Volatile private var sessionTried = false
    private val downloadLock = Mutex()

    override suspend fun search(q: TextbookQuery): TextbookPage = withContext(Dispatchers.IO) {
        val started = clock()
        val request = "класс ${q.grade}, язык: ${q.language.name}, текст: «${q.text.trim()}», страница ${q.page}"
        try {
            val html = withRetry { postForm(formFor(q)) }
            val page = TextbookCatalogParser.parseList(html, q.page)
            log("Поиск учебника", request, "найдено ${page.items.size}, страниц списка ${page.lastPage + 1}", null, started, JournalKind.LESSON_EVENT)
            page
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            val friendly = friendly(e)
            log("Поиск учебника", request, null, friendly.message, started, JournalKind.ERROR)
            throw friendly
        }
    }

    override suspend fun download(entry: TextbookEntry, onProgress: (bytes: Long, total: Long?) -> Unit): BookInfo =
        withContext(Dispatchers.IO) {
            val started = clock()
            val request = "«${entry.title}» (id ${entry.id})"
            try {
                library.findBySource(entry.id)?.let {
                    log("Скачивание учебника", request, "уже скачан, копия не создана", null, started, JournalKind.LESSON_EVENT)
                    return@withContext it
                }
                downloadLock.withLock {
                    // пока ждали замок, ту же книгу мог скачать другой вызов
                    library.findBySource(entry.id)?.let { return@withLock it }
                    val dir = File(cacheDir, "uchebniki").apply { mkdirs() }
                    // скачивание одно (замок): оставшиеся .part — от убитого процесса, место на телефоне не держим
                    dir.listFiles()?.forEach { it.delete() }
                    val part = File(dir, "${entry.id}-${UUID.randomUUID()}.part")
                    val job = coroutineContext[Job]
                    try {
                        val got = withRetry {
                            part.delete()
                            abortOnCancel {
                                transport.download(entry.id, part, FileBookLibrary.NO_LIMIT) { bytes, total ->
                                    job?.ensureActive() // отмена экрана обрывает скачивание
                                    onProgress(bytes, total)
                                }
                            }
                        }
                        if (!looksLikePdf(part)) {
                            throw TextbookSourceException("Портал вместо учебника прислал другую страницу. Попробуйте позже")
                        }
                        val name = got.fileName?.takeIf { it.isNotBlank() } ?: "${entry.id}.pdf"
                        val info = library.importFile(
                            part,
                            if (name.endsWith(".pdf", ignoreCase = true)) name else "$name.pdf",
                            ImportMeta(
                                title = entry.title,
                                author = entry.authors,
                                sourceId = entry.id,
                                language = entry.language,
                                grade = entry.grade,
                                maxBytes = FileBookLibrary.NO_LIMIT,
                            ),
                        )
                        log(
                            "Скачивание учебника", request,
                            "%.1f МБ, глав в книге: %d".format(got.bytes / 1048576.0, info.chapterCount), null, started, JournalKind.LESSON_EVENT,
                        )
                        info
                    } finally {
                        part.delete()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                val friendly = friendly(e)
                log("Скачивание учебника", request, null, friendly.message, started, JournalKind.ERROR)
                throw friendly
            }
        }

    // ---- обмен ----

    /**
     * Поля формы, проверено живыми запросами 07.10.2026:
     * - `year` не посылается совсем: пустое значение портал понимает как год «пусто» и отвечает «не найдено»;
     * - для «все языки» поле `lang` не посылается: значение 3 («русский и белорусский») портал берёт
     *   буквально и для 2 класса ничего не находит (без поля — все 34 учебника);
     * - при тексте на любой странице посылается и `query` — портал держит поиск по нему.
     */
    private fun formFor(q: TextbookQuery): List<Pair<String, String>> {
        val fields = ArrayList<Pair<String, String>>()
        fields += "category" to categoryOf(q.grade)
        fields += "class" to q.grade.toString()
        if (q.language != TeachingLanguage.ALL) fields += "lang" to q.language.formValue
        val text = q.text.trim()
        if (text.isNotEmpty()) fields += "query" to text
        if (q.page > 0) {
            fields += "page-nav" to q.page.toString()
            fields += "mode" to "page"
        } else if (text.isNotEmpty()) {
            fields += "mode" to "search"
        } else {
            fields += "mode" to "none"
        }
        return fields
    }

    /** Ступень портала по классу: I — 1–4, II — 5–9, III — 10–11. */
    private fun categoryOf(grade: Int) = when {
        grade >= 10 -> "3"
        grade >= 5 -> "2"
        else -> "1"
    }

    private suspend fun postForm(fields: List<Pair<String, String>>): String = abortOnCancel { transport.postForm(fields) }

    /** Сессия — один раз; её сбой не повод отказывать: портал отвечает и без cookie (проверено 07.10.2026). */
    private fun ensureSession() {
        if (sessionTried) return
        sessionTried = true
        try {
            transport.openSession()
        } catch (e: TextbookSourceException) {
            throw e
        } catch (e: IOException) {
            // без сессии запрос всё равно идёт
        }
    }

    /**
     * Блокирующий обмен, который отмена экрана обрывает сразу: соединение закрывается из другого
     * потока ([PortalTransport.cancel]), а не ждёт тайм-аута чтения (до 60 с).
     */
    private suspend fun <T> abortOnCancel(block: () -> T): T = coroutineScope {
        val done = AtomicBoolean(false)
        val watcher = launch(Dispatchers.IO) {
            try {
                awaitCancellation()
            } finally {
                if (!done.get()) transport.cancel()
            }
        }
        try {
            block()
        } finally {
            done.set(true)
            watcher.cancel()
        }
    }

    /** [RETRIES] повторных попыток при обрыве связи и ответах 5xx/429 с растущей паузой. */
    private suspend fun <T> withRetry(block: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                // сессия открывается под замком: два запроса сразу не открывают её дважды
                sessionLock.withLock { ensureSession() }
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: TextbookSourceException) {
                throw e
            } catch (e: IOException) {
                if (e is PortalHttpException && e.code !in RETRY_CODES) throw e
                if (e is by.semya.domashka.core.book.BookFormatException) throw e
                if (attempt >= RETRIES) throw e
                coroutineContext.ensureActive() // обрыв из-за отмены — не повод повторять
                pause(PAUSES_MS[attempt])
                attempt++
            }
        }
    }

    private fun looksLikePdf(file: File): Boolean {
        val head = ByteArray(5)
        val n = file.inputStream().use { it.read(head) }
        return n == 5 && String(head, Charsets.ISO_8859_1) == "%PDF-"
    }

    private fun friendly(e: IOException): IOException = when {
        e is TextbookSourceException -> e
        e is by.semya.domashka.core.book.BookFormatException -> e
        e is PortalHttpException && e.code in 500..599 ->
            TextbookSourceException("Портал учебников сейчас не отвечает. Попробуйте позже", e)
        e is PortalHttpException -> TextbookSourceException("Портал учебников отказал в запросе (код ${e.code}). Попробуйте позже", e)
        e is UnknownHostException || e is SocketTimeoutException || e is IOException ->
            TextbookSourceException("Нет связи с порталом учебников. Проверьте интернет и попробуйте ещё раз", e)
        else -> e
    }

    private fun log(operation: String, request: String, response: String?, error: String?, started: Long, kind: JournalKind) {
        runCatching {
            journal.record(
                JournalEntry(
                    id = UUID.randomUUID().toString(),
                    at = started,
                    kind = kind,
                    operation = operation,
                    durationMs = clock() - started,
                    request = request,
                    response = response,
                    error = error,
                ),
            )
        }
    }

    companion object {
        const val RETRIES = 4
        private val PAUSES_MS = longArrayOf(1_000, 2_000, 4_000, 8_000)
        private val RETRY_CODES = setOf(429) + (500..599)
    }
}
