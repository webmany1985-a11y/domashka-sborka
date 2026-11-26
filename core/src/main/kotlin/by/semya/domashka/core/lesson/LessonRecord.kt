package by.semya.domashka.core.lesson

import by.semya.domashka.core.Language
import by.semya.domashka.core.reading.ReadingResult
import kotlinx.serialization.Serializable

/**
 * Одно занятие — запись истории для родителя (критерий 9).
 *
 * ФОРМАТ ФАЙЛА: переживает обновления приложения. Поля не переименовывать
 * и не удалять; новое поле — только со значением по умолчанию. Ломающее
 * изменение — через HistoryFile.version и перенос в HistoryCodec.
 */
@Serializable
data class LessonRecord(
    /** Уникальный опознаватель (UUID строкой). */
    val id: String,
    /** Начало занятия, мс от эпохи (System.currentTimeMillis). */
    val startedAt: Long,
    /** Текст, который читал ребёнок (после правки). */
    val text: String,
    /** Язык учебника на этом занятии. */
    val language: Language = Language.RU,
    /** null — чтение не состоялось (например, только вопросы). */
    val reading: ReadingResult? = null,
    val feedback: String = "",
    val questionSource: QuestionSource = QuestionSource.GENERATED,
    val questions: List<QuestionOutcome> = emptyList(),
)
