package by.semya.domashka.core.homework

import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.PageImage
import kotlinx.serialization.Serializable

// Контракт задан координатором (задача 2026-10-07-domashka-zadaniya).
// Промпты и обращение к модели — ii-integraciya (реализация HomeworkChecker в
// core/ai); логика шагов и запись в историю — dannye (core/homework TaskFlow,
// history); экраны — interfeys.

@Serializable
enum class Subject(val title: String) {
    MATH("Математика"),
    RUSSIAN("Русский язык"),
    BELARUSIAN("Беларуская мова"),
    READING("Литературное чтение"),
    OTHER("Другое"),
}

/** Как выполняется задание. */
@Serializable
enum class AnswerMode {
    /** Сначала устный ответ, после верного — запись в тетрадь. */
    ORAL_THEN_WRITE,

    /** Только письменно (списать, прописи, длинное упражнение) — сразу тетрадь. */
    WRITE_ONLY,
}

/** Страница учебника, на которой ищется задание. */
data class TaskSource(
    /** Текст страницы (из учебника) или пусто, если только фото. */
    val pageText: String,
    /** Картинка страницы (фото или страница PDF) — модель видит и рисунки, таблицы. */
    val pageImage: PageImage?,
    val pageLabel: String?,
    val subject: Subject,
    val language: Language,
)

/** Задание, найденное на странице по тому, что ребёнок прочитал вслух. */
@Serializable
data class IdentifiedTask(
    /** «Упражнение 5», «№ 3», null — без номера. */
    val number: String?,
    /** Текст задания, как в учебнике (формулировка). */
    val instruction: String,
    /** Материал задания (слова, примеры), если отделим от формулировки. */
    val material: String,
    val mode: AnswerMode,
    /** Ребёнок прочитал задание верно (по смыслу, с допуском ошибок распознавания). */
    val readCorrectly: Boolean,
    /** Что сказать ребёнку: «Верно, это упражнение 5…» или «Прочитай ещё раз…». */
    val reply: String,
)

/** Итог проверки устного ответа. */
data class OralCheck(
    val correct: Boolean,
    /** Похвала + «запиши в тетрадь», либо «подумай ещё» + подсказка без ответа. */
    val reply: String,
)

/** Итог проверки фото тетради. */
data class NotebookCheck(
    val ok: Boolean,
    /** Что сказать ребёнку: результат и, если есть ошибки, где их искать. */
    val reply: String,
    /** Найденные ошибки — по-русски, без готового исправления, если оно и есть ответ. */
    val mistakes: List<String>,
)

/** Обращение к модели для режима «Домашнее задание». Все методы бросают AiException с текстом для экрана. */
interface HomeworkChecker {
    /** Найти на странице задание, которое ребёнок прочитал ([childReading] — распознанная речь), и сверить чтение. */
    suspend fun identifyTask(source: TaskSource, childReading: String): IdentifiedTask

    /**
     * Проверить устный ответ. [attempt] — номер попытки с 1; после 3 неверных —
     * пошаговые наводящие вопросы. [previousAnswers] — прежние ответы ребёнка по
     * этому заданию. Готовый ответ не называть никогда.
     */
    suspend fun checkOral(
        source: TaskSource,
        task: IdentifiedTask,
        answer: String,
        attempt: Int,
        previousAnswers: List<String>,
    ): OralCheck

    /** Проверить фото тетради. [acceptedOral] — принятый устный ответ (для WRITE_ONLY — null). */
    suspend fun checkNotebook(
        source: TaskSource,
        task: IdentifiedTask,
        notebook: PageImage,
        acceptedOral: String?,
    ): NotebookCheck
}

/** Запись выполненного задания для истории родителя. */
@Serializable
data class TaskRecord(
    val id: String,
    val at: Long,
    val subject: Subject,
    val language: Language,
    val bookTitle: String? = null,
    val pageLabel: String? = null,
    val task: IdentifiedTask,
    /** Устные ответы по порядку. */
    val oralAnswers: List<String> = emptyList(),
    /** Подсказки программы по порядку. */
    val hints: List<String> = emptyList(),
    /** Итоги проверок тетради по порядку (первая, после исправления …). */
    val notebookResults: List<String> = emptyList(),
    val outcome: TaskOutcome,
)

@Serializable
enum class TaskOutcome {
    /** Устный ответ верный, тетрадь проверена — всё верно. */
    DONE,

    /** Тетрадь проверена с ошибками, ребёнок не исправил. */
    DONE_WITH_MISTAKES,

    /** Отложено — разобрать со взрослым. */
    POSTPONED,

    /** Ушёл, не закончив. */
    ABANDONED,
}
