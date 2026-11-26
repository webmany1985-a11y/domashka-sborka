package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.eschools.EschoolsException
import by.semya.domashka.core.eschools.EschoolsLogRedactor
import by.semya.domashka.core.eschools.EschoolsProbe
import by.semya.domashka.core.eschools.EschoolsSiteScan
import by.semya.domashka.core.eschools.SchoolsSync
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.core.pupil.PupilSecrets
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.UUID

data class RecorderUiState(
    /** Адреса запросов к программному интерфейсу дневника, которые сделал сайт в окне. */
    val urls: List<String> = emptyList(),
    val pupilName: String? = null,
    val saving: Boolean = false,
    val message: UiText? = null,
    val error: UiError? = null,
)

/**
 * «Записать обмен с e-schools» (раздел родителя): родитель открывает в окне сайт diary.e-schools.by и проходит
 * разделы (Расписание звонков, четвертей, уроков, предметов, Итоговые отметки); окно запоминает адреса
 * запросов сайта, а «Записать в журнал» повторяет их с токеном выбранного ученика и пишет ответы в журнал
 * без токенов, паролей и номеров. Журнал затем отправляется разработчику.
 */
class EschoolsRecorderViewModel(
    private val pupils: PupilStore,
    private val secrets: PupilSecrets,
    private val sync: SchoolsSync?,
    private val probe: EschoolsProbe,
    private val journal: JournalSink,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Версия встроенного браузера телефона и обозначение окна — для журнала. */
    private val webInfo: () -> String = { "" },
    private val today: () -> String = { LocalDate.now().toString() },
) : ViewModel() {

    private val _state = MutableStateFlow(RecorderUiState(pupilName = pupils.selected.value.name))
    val state: StateFlow<RecorderUiState> = _state

    /** Ошибки страницы в окне (консоль сайта, незагрузившиеся файлы) — для разбора пустого меню разделов. */
    private val pageErrors = java.util.Collections.synchronizedList(ArrayList<String>())

    /** Окно сайта сообщило об ошибке (зовётся с потока окна); не больше [MAX_PAGE_ERRORS] разных. */
    fun onPageError(text: String) {
        synchronized(pageErrors) {
            if (pageErrors.size < MAX_PAGE_ERRORS && text !in pageErrors) pageErrors += text.take(500)
        }
    }

    /** Последний снимок того, что страница нарисовала (меню, ссылки) — в журнал при записи. */
    @Volatile private var dom: String? = null

    fun onDom(text: String) {
        dom = text.take(EschoolsLogRedactor.LIMIT)
    }

    /** Окно сайта сделало запрос (зовётся с потока окна). */
    fun onRequest(url: String) {
        if (!EschoolsProbe.isReplayable(url)) return
        val clean = url.substringBefore('#')
        _state.update { s -> if (clean in s.urls) s else s.copy(urls = s.urls + clean) }
    }

    fun save() {
        if (_state.value.saving) return
        val urls = _state.value.urls
        val pupil = pupils.selected.value
        _state.update { it.copy(saving = true, message = null, error = null) }
        viewModelScope.launch {
            try {
                var token = withContext(io) { secrets.schoolsToken(pupil.id) }
                if (token == null && sync != null) {
                    // Токена ещё нет — один вход через обычную загрузку недели
                    sync.syncWeek(pupil.id, today())
                    token = withContext(io) { secrets.schoolsToken(pupil.id) }
                }
                if (token == null) {
                    _state.update { it.copy(saving = false, error = UiError(UiText.Res(R.string.recorder_no_token), canRetry = false)) }
                    return@launch
                }
                val known = listOfNotNull(token, withContext(io) { secrets.schoolsPassword(pupil.id) })
                val errors = synchronized(pageErrors) { pageErrors.toList() }
                journal.record(
                    JournalEntry(
                        id = UUID.randomUUID().toString(), at = clock(), kind = JournalKind.LESSON_EVENT,
                        operation = "Окно сайта e-schools",
                        request = environment(),
                        response = EschoolsLogRedactor.redact(errors.joinToString("\n").ifEmpty { "ошибок страницы нет" }, known),
                    ),
                )
                dom?.let { snap ->
                    journal.record(
                        JournalEntry(
                            id = UUID.randomUUID().toString(), at = clock(), kind = JournalKind.LESSON_EVENT,
                            operation = "Страница в окне e-schools",
                            request = environment(),
                            response = EschoolsLogRedactor.redact(snap, known),
                        ),
                    )
                }
                // Адреса разделов — из кода сайта: разделы, которые не открылись в окне, всё равно запрашиваются
                val scan = withContext(io) { probe.scanSite() }
                // Весь перечень адресов — частями: одной записью он обрезался на 20 000 знаков (журнал 28.10.2026)
                val listed = EschoolsLogRedactor.redact(scan.paths.joinToString("\n"), known)
                listed.chunked(EschoolsLogRedactor.LIMIT - 200).ifEmpty { listOf("") }.forEachIndexed { i, part ->
                    journal.record(
                        JournalEntry(
                            id = UUID.randomUUID().toString(), at = clock() + i, kind = JournalKind.LESSON_EVENT,
                            operation = "Адреса разделов e-schools",
                            request = "Код сайта: прочитано скриптов ${scan.scripts}, не скачалось ${scan.failed}, адресов ${scan.paths.size}; часть ${i + 1}",
                            response = part,
                        ),
                    )
                }
                // Два прохода: сначала разделы с номерами школы, класса, ученика и недели; затем — по номерам из
                // их ответов (уроки с файлами, учителя, предметы): файлы урока, ФИО учителя, предметы
                val pick = scan.paths.filter { EschoolsSiteScan.wanted(it) || EschoolsSiteScan.wantedAll(it) }
                val ids = EschoolsSiteScan.ids(urls)
                val first = (urls + pick.flatMap { EschoolsSiteScan.fillAll(it, ids) }).distinct()
                    .let { all -> urls + all.filter { it !in urls }.take(MAX_EXTRA) }
                val got1 = withContext(io) { probe.replay(first, token) }
                val ids2 = withContext(io) { EschoolsSiteScan.fromBodies(ids, got1.filter { it.code in 200..299 }.map { it.body }) }
                val second = pick.flatMap { EschoolsSiteScan.fillAll(it, ids2) }.distinct()
                    .filter { it !in first }.take(MAX_SECOND)
                val got = got1 + withContext(io) { probe.replay(second, token) }
                // Очистка ответов — не в потоке экрана: ответ со списком всех школ — мегабайты, и регулярные
                // выражения на нём замораживали экран на «Записываю…» (28.10.2026)
                withContext(io) {
                    for (c in got) {
                        journal.record(
                            JournalEntry(
                                id = UUID.randomUUID().toString(), at = clock(), kind = JournalKind.LESSON_EVENT,
                                operation = "Обмен e-schools",
                                request = "GET " + EschoolsLogRedactor.redact(c.url, known) + " → HTTP ${c.code}",
                                response = EschoolsLogRedactor.redact(EschoolsLogRedactor.head(c.body), known),
                            ),
                        )
                    }
                }
                _state.update {
                    it.copy(saving = false, message = UiText.Res(R.string.recorder_saved, listOf(got.size, scan.paths.size)))
                }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                // Непредвиденный сбой — в журнал с типом и текстом: иначе причину не установить
                runCatching {
                    journal.record(
                        JournalEntry(
                            id = UUID.randomUUID().toString(), at = clock(), kind = JournalKind.ERROR,
                            operation = "Запись обмена e-schools",
                            request = environment(),
                            error = EschoolsLogRedactor.redact("${e.javaClass.name}: ${e.message.orEmpty()}\n" + e.stackTraceToString().take(3000)),
                        ),
                    )
                }
                val text = if (e is EschoolsException) UiText.Raw(e.message ?: "")
                else UiText.Res(R.string.recorder_failed_type, listOf(e.javaClass.simpleName))
                _state.update { it.copy(saving = false, error = UiError(text)) }
            }
        }
    }

    private fun environment(): String = "Окно: " + webInfo()

    private companion object {
        const val MAX_PAGE_ERRORS = 60

        /** Сколько адресов из кода сайта запрашивать сверх пойманных окном. */
        const val MAX_EXTRA = 80

        /** Сколько адресов второго прохода (файлы уроков, учителя, предметы). */
        const val MAX_SECOND = 80
    }
}
