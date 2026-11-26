package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiException
import by.semya.domashka.core.ai.DiaryTask
import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.homework.DiaryCheck
import by.semya.domashka.core.homework.DiaryCheckMode
import by.semya.domashka.core.homework.NotebookReview
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Страница учебника, найденная по записи дневника: для подсказки модели и для «Проверки чтения». */
data class FoundTaskPage(
    val bookId: String,
    val pdfPage: Int,
    /** Текст страницы; null — не извлёкся. */
    val text: String?,
    /** Отрывок страницы для «Проверки чтения»; null — отрывок не известен. */
    val readTarget: ReadTarget?,
)

/** Фото тетради на диске по записи дневника: переживает выход с экрана и перезапуск, пока не проверено. */
interface NotebookPhotoStore {
    suspend fun save(diaryId: String, image: PageImage)
    suspend fun load(diaryId: String): PageImage?
    suspend fun delete(diaryId: String)
}

enum class DiaryCheckBusy { NONE, LOADING, OPENING_READING, CHECKING }

sealed interface DiaryCheckNav {
    /** «Проверка чтения» по отрывку учебника. */
    data class Reading(val bookId: String, val target: ReadTarget) : DiaryCheckNav

    /** «Проверка чтения» по фото страницы: учебник или отрывок не нашёлся. */
    data object ReadingByPhoto : DiaryCheckNav

    /** «Стихотворение наизусть» (сборка 75). */
    data class Poem(val diaryId: String) : DiaryCheckNav
}

data class DiaryCheckUiState(
    val busy: DiaryCheckBusy = DiaryCheckBusy.LOADING,
    val subjectName: String = "",
    val task: String = "",
    val mode: DiaryCheckMode? = null,
    /** Снятое, но ещё не проверенное фото лежит на диске. */
    val hasPhoto: Boolean = false,
    val review: NotebookReview? = null,
    /** Сообщение об ошибке (нет сети, нет ключа, запись не найдена). */
    val error: String? = null,
    /** Ошибка из-за сети: фото сохранено, «Проверить ещё раз». */
    val offline: Boolean = false,
    val nav: DiaryCheckNav? = null,
)

/**
 * «Проверить» из дневника (сборка 74): режим по предмету записи ([DiaryCheck.modeFor]) — без выбора
 * учебника, страницы и промежуточных шагов.
 *
 * Литература 2 класса — сразу «Проверка чтения» (отрывок страницы задания, а не нашлась — по фото).
 * Остальное — фото тетради → [review] → три оценки и разбор; запись дневника отмечается «проверено» с
 * итогом. Фото сохраняется на диск до успешной проверки: нет сети — не теряется, «Проверить ещё раз».
 * Страница учебника ищется в фоне и уходит модели как текст задания; не нашлась за [PAGE_WAIT_MS] — без неё.
 */
class DiaryCheckViewModel(
    private val savedState: SavedStateHandle,
    private val loadEntry: suspend (String) -> DiaryEntry?,
    /** Класс ученика (число); null — неизвестен. */
    private val grade: Int?,
    private val findPage: suspend (DiaryEntry) -> FoundTaskPage?,
    private val review: suspend (DiaryTask, PageImage) -> NotebookReview,
    private val photos: NotebookPhotoStore,
    private val markChecked: suspend (String, TaskOutcome) -> Unit,
    /** Озвучить итог; язык — язык предмета. */
    private val speak: (String, Language) -> Unit = { _, _ -> },
    /** Экран закрыт: остановить голос. */
    private val onClose: () -> Unit = {},
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val diaryId: String = savedState.get<String>(ARG_DIARY_ID).orEmpty()
    private val _state = MutableStateFlow(DiaryCheckUiState())
    val state: StateFlow<DiaryCheckUiState> = _state.asStateFlow()

    private var entry: DiaryEntry? = null
    private var page: Deferred<FoundTaskPage?>? = null

    init {
        viewModelScope.launch { start() }
    }

    private suspend fun start() {
        val e = try {
            withContext(io) { loadEntry(diaryId) }
        } catch (x: Exception) {
            x.rethrowIfCancelled()
            null
        }
        if (e == null || e.text.isBlank()) {
            _state.update { it.copy(busy = DiaryCheckBusy.NONE, error = "Задание не найдено в дневнике.") }
            return
        }
        entry = e
        val mode = DiaryCheck.modeFor(e.subjectName, grade, e.text)
        _state.update { it.copy(subjectName = e.subjectName, task = e.text.trim(), mode = mode) }
        val lookup = viewModelScope.async(io) {
            try {
                findPage(e)
            } catch (x: Exception) {
                x.rethrowIfCancelled()
                null
            }
        }
        page = lookup
        if (mode == DiaryCheckMode.POEM) {
            lookup.cancel()
            _state.update { it.copy(busy = DiaryCheckBusy.NONE, nav = DiaryCheckNav.Poem(diaryId)) }
            return
        }
        if (mode == DiaryCheckMode.READING) {
            // Экран чтения открывается один раз: после возврата «Назад» — снова в дневник, а не в чтение
            if (savedState.get<Boolean>(KEY_READING_OPENED) == true) {
                readingFound = lookup
                _state.update { it.copy(busy = DiaryCheckBusy.NONE) }
                return
            }
            _state.update { it.copy(busy = DiaryCheckBusy.OPENING_READING) }
            val found = lookup.await()
            savedState[KEY_READING_OPENED] = true
            _state.update { it.copy(busy = DiaryCheckBusy.NONE, nav = readingNav(found)) }
            return
        }
        val saved = try {
            withContext(io) { photos.load(diaryId) } != null
        } catch (x: Exception) {
            x.rethrowIfCancelled()
            false
        }
        _state.update { it.copy(busy = DiaryCheckBusy.NONE, hasPhoto = saved) }
    }

    fun navHandled() = _state.update { it.copy(nav = null) }

    private var readingFound: Deferred<FoundTaskPage?>? = null

    private fun readingNav(found: FoundTaskPage?): DiaryCheckNav {
        val t = found?.readTarget
        return if (found != null && t != null) DiaryCheckNav.Reading(found.bookId, t) else DiaryCheckNav.ReadingByPhoto
    }

    /** «Проверить чтение ещё раз» после возврата из «Проверки чтения». */
    fun readingAgain() {
        if (_state.value.mode != DiaryCheckMode.READING || _state.value.busy != DiaryCheckBusy.NONE) return
        val lookup = readingFound ?: page ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = DiaryCheckBusy.OPENING_READING) }
            val found = lookup.await()
            _state.update { it.copy(busy = DiaryCheckBusy.NONE, nav = readingNav(found)) }
        }
    }

    override fun onCleared() {
        runCatching(onClose)
    }

    /** Снимок с камеры: [load] читает и уменьшает его вне главного потока. Сначала — на диск, затем проверка. */
    fun onPhoto(load: suspend () -> PageImage) {
        if (_state.value.busy != DiaryCheckBusy.NONE || entry == null) return
        _state.update { it.copy(busy = DiaryCheckBusy.CHECKING, error = null, offline = false, review = null) }
        viewModelScope.launch {
            try {
                val image = withContext(io) { load() }
                withContext(NonCancellable + io) { photos.save(diaryId, image) }
                _state.update { it.copy(hasPhoto = true) }
            } catch (x: OutOfMemoryError) {
                _state.update { it.copy(busy = DiaryCheckBusy.NONE, error = "Фото не поместилось в память — сфотографируй ещё раз.") }
                return@launch
            } catch (x: Exception) {
                x.rethrowIfCancelled()
                _state.update { it.copy(busy = DiaryCheckBusy.NONE, error = x.message ?: "Фото не открылось — сфотографируй ещё раз.") }
                return@launch
            }
            runCheck()
        }
    }

    /** «Проверить ещё раз»: сохранённое фото, без новой съёмки. */
    fun retry() {
        val s = _state.value
        if (s.busy != DiaryCheckBusy.NONE || !s.hasPhoto || entry == null) return
        _state.update { it.copy(busy = DiaryCheckBusy.CHECKING, error = null, offline = false) }
        viewModelScope.launch { runCheck() }
    }

    /** «Исправил — сфотографировать снова»: прежний разбор убирается, экран ждёт новый снимок. */
    fun again() = _state.update { it.copy(review = null, error = null, offline = false) }

    private suspend fun runCheck() {
        val e = entry ?: return
        try {
            val image = withContext(io) { photos.load(diaryId) }
                ?: run {
                    _state.update { it.copy(busy = DiaryCheckBusy.NONE, hasPhoto = false, error = "Фото не сохранилось — сфотографируй ещё раз.") }
                    return
                }
            // Страница учебника — подсказка модели; долго ищется (разбор учебника) — проверяем без неё
            val found = withTimeoutOrNull(PAGE_WAIT_MS) { page?.await() }
            val language = languageOf(e)
            val task = DiaryTask(e.subject, e.subjectName, e.text.trim(), language, grade, found?.text)
            val result = withContext(io) { review(task, image) }
            if (result.legible) withContext(NonCancellable + io) { runCatching { photos.delete(diaryId) } }
            _state.update {
                it.copy(busy = DiaryCheckBusy.NONE, review = result, hasPhoto = !result.legible, error = null, offline = false)
            }
            result.outcome?.let { outcome ->
                try {
                    withContext(NonCancellable + io) { markChecked(diaryId, outcome) }
                } catch (x: Exception) {
                    x.rethrowIfCancelled()
                    _state.update { it.copy(error = "Проверено, но отметка в дневнике не сохранилась.") }
                }
            }
            speak(result.reply, language)
        } catch (x: AiException) {
            val (text, offline) = when (x.kind) {
                AiException.Kind.NETWORK -> "Нет интернета. Фото сохранено — нажми «Проверить ещё раз», когда появится связь." to true
                AiException.Kind.NO_KEY -> "Помощник не настроен: родителю — «Для родителей» → «Настройки», ключ." to false
                AiException.Kind.RATE_LIMIT, AiException.Kind.SERVER ->
                    "Помощник сейчас занят. Фото сохранено — нажми «Проверить ещё раз» через минуту." to false
                else -> (x.message ?: "Не получилось проверить.") + " Фото сохранено — можно проверить ещё раз." to false
            }
            _state.update { it.copy(busy = DiaryCheckBusy.NONE, error = text, offline = offline) }
        } catch (x: Exception) {
            x.rethrowIfCancelled()
            _state.update {
                it.copy(busy = DiaryCheckBusy.NONE, error = (x.message ?: "Не получилось проверить.") + " Фото сохранено — можно проверить ещё раз.")
            }
        }
    }

    companion object {
        const val ARG_DIARY_ID = "diaryId"
        private const val KEY_READING_OPENED = "readingOpened"
        /** Сколько ждать поиск страницы учебника перед проверкой тетради. */
        const val PAGE_WAIT_MS = 15_000L

        fun languageOf(e: DiaryEntry): Language {
            val n = e.subjectName.lowercase()
            return if (e.subject == Subject.BELARUSIAN || "белар" in n || "белор" in n || "бел." in n) Language.BE else Language.RU
        }
    }
}
