package by.semya.domashka.core.journal

import kotlinx.serialization.Serializable

// Контракт задан координатором (задача 2026-10-06-domashka-v2). Хранилище и
// выгрузка — зона dannye; запись запросов к модели — ii-integraciya; экран — interfeys.

/** Что записано. */
@Serializable
enum class JournalKind {
    /** Обращение к модели: операция, запрос, ответ или ошибка. */
    MODEL_REQUEST,

    /** Реплика беседы «Спросить» (ребёнок или помощник). */
    CHAT_TURN,

    /** Событие занятия: начато, прочитано, вопрос, итог. */
    LESSON_EVENT,

    /** Сбой вне обращения к модели (распознавание, файл, книга). */
    ERROR,
}

/**
 * Запись журнала. Ключ API и токен GitHub сюда не попадают никогда:
 * [request] и [response] — только содержательный текст (системный промпт
 * и сообщения без заголовков, картинка — пометкой «[фото N КБ]»).
 */
@Serializable
data class JournalEntry(
    val id: String,
    /** Время, мс с 1970 г. */
    val at: Long,
    val kind: JournalKind,
    /** Операция по-русски: «Распознать страницу», «Беседа», «Проверка модели» … */
    val operation: String,
    val model: String? = null,
    val durationMs: Long? = null,
    val request: String = "",
    val response: String? = null,
    val error: String? = null,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
)

/** Куда пишется журнал. record не блокирует и не бросает — журнал не должен ломать работу. */
fun interface JournalSink {
    fun record(entry: JournalEntry)

    companion object {
        val NONE = JournalSink { }
    }
}
