package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import by.semya.domashka.core.journal.JournalSink
import java.util.UUID

/**
 * Запись событий экранов в журнал. Названия операций — содержание журнала для
 * родителя (как текст запроса к модели), а не текст интерфейса, поэтому они
 * здесь, а не в strings.xml. Ключ службы и токен сюда не попадают: пишутся
 * только слова ребёнка, ответы помощника и сводные числа.
 */
class JournalWriter(
    private val sink: JournalSink,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private fun write(kind: JournalKind, operation: String, request: String = "", response: String? = null, error: String? = null) {
        try {
            sink.record(
                JournalEntry(
                    id = newId(),
                    at = clock(),
                    kind = kind,
                    operation = operation,
                    request = request,
                    response = response,
                    error = error,
                ),
            )
        } catch (e: Exception) {
            // Журнал не должен ломать работу
        }
    }

    fun childSaid(text: String) = write(JournalKind.CHAT_TURN, OP_CHAT_CHILD, request = text)

    fun assistantSaid(text: String) = write(JournalKind.CHAT_TURN, OP_CHAT_ASSISTANT, response = text)

    fun lessonEvent(operation: String, details: String = "") = write(JournalKind.LESSON_EVENT, operation, response = details.ifBlank { null })

    fun error(operation: String, message: String) = write(JournalKind.ERROR, operation, error = message)

    companion object {
        const val OP_CHAT_CHILD = "Беседа: вопрос ребёнка"
        const val OP_CHAT_ASSISTANT = "Беседа: ответ помощника"
        const val OP_LESSON_START = "Занятие начато"
        const val OP_READING_RESULT = "Итог чтения"
        const val OP_QUESTIONS_RESULT = "Итог вопросов"
        const val OP_SPEECH_ERROR = "Сбой распознавания речи"
        const val OP_BOOK_ERROR = "Сбой книги"
        const val OP_BOOK_FRAGMENT = "Отрывок книги"
        const val OP_TEXTBOOK_ERROR = "Сбой учебников"
        const val OP_TEXTBOOK_READY = "Учебник в «Моих книгах»"
        const val OP_TEXTBOOK_OPENED = "Учебник открыт"
        const val OP_TEXTBOOK_VIEWED = "Учебник открыт для просмотра"
        const val OP_TEXTBOOK_PAGES = "Страницы учебника"
        const val OP_TASK_START = "Домашнее задание начато"
        const val OP_TASK_FOUND = "Найдено задание"
        const val OP_TASK_RESULT = "Итог домашнего задания"
    }
}
