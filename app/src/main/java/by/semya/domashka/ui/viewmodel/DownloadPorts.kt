package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.catalog.TextbookEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

// Контракт задан координатором (задача 2026-10-07-domashka-dokachka).
// Реализация — storage/ (dannye) на системном DownloadManager; экраны — interfeys.

/** Состояние загрузки учебника. */
sealed interface TextbookDownloadState {
    /** Поставлена в очередь системного загрузчика. */
    data object Queued : TextbookDownloadState

    data class Running(val bytes: Long, val total: Long?) : TextbookDownloadState

    /**
     * Приостановлена системой (нет сети, ждёт Wi-Fi, повтор после обрыва) —
     * продолжится сама с того же места. [reason] — по-русски для экрана.
     */
    data class Paused(val bytes: Long, val total: Long?, val reason: String) : TextbookDownloadState

    /** Файл докачан, идёт разбор и добавление в «Мои книги». */
    data object Importing : TextbookDownloadState

    data class Done(val bookId: String) : TextbookDownloadState

    data class Failed(val message: String) : TextbookDownloadState
}

/**
 * Фоновые загрузки учебников. Живут дольше экрана: уход с экрана загрузку
 * не прерывает; после перезапуска приложения состояние восстанавливается из
 * системного загрузчика ([refresh]).
 */
interface TextbookDownloads {
    /** Ключ — TextbookEntry.id (id учебника на портале). */
    val states: StateFlow<Map<String, TextbookDownloadState>>

    /**
     * Названия учебников по тому же ключу — для блока «Загружаются» в «Моих книгах»:
     * после перезапуска приложения экран названий не знает. Добавлено interfeys; по умолчанию
     * пусто — экран тогда пишет «Учебник». Реализации стоит запоминать название при [start]
     * (и брать из заголовка запроса системного загрузчика после перезапуска).
     */
    val titles: StateFlow<Map<String, String>> get() = NO_TITLES

    /**
     * Начать загрузку. Уже скачанный учебник — сразу Done с существующей книгой,
     * без копии; уже идущая загрузка — не дублируется.
     */
    suspend fun start(entry: TextbookEntry)

    /** Отменить и удалить недокачанное. */
    suspend fun cancel(entryId: String)

    /**
     * Сверить состояние с системным загрузчиком и забрать в «Мои книги» всё,
     * что докачалось, пока приложение было закрыто. Зовётся при запуске и
     * при открытии экранов книг.
     */
    suspend fun refresh()
}

private val NO_TITLES: StateFlow<Map<String, String>> = MutableStateFlow(emptyMap())

/** Загрузка в блоке «Загружаются»: [title] null — название неизвестно. */
data class DownloadItem(val entryId: String, val title: String?, val state: TextbookDownloadState)

/** Незавершённые загрузки: всё, кроме [TextbookDownloadState.Done]; порядок — по ключу, чтобы строки не прыгали. */
fun unfinishedDownloads(states: Map<String, TextbookDownloadState>, titles: Map<String, String>): List<DownloadItem> =
    states.filterValues { it !is TextbookDownloadState.Done }
        .toSortedMap()
        .map { (id, st) -> DownloadItem(id, titles[id], st) }
