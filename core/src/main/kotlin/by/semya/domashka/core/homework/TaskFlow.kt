package by.semya.domashka.core.homework

import by.semya.domashka.core.Language
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

// Зона dannye. Чистая машина шагов режима «Домашнее задание», без Android и
// без обращения к модели: результаты проверок приходят готовыми (OralCheck,
// NotebookCheck, IdentifiedTask). События не в свой шаг и в завершённом
// состоянии игнорируются — возвращается то же состояние.

@Serializable
enum class TaskStep {
    /** Ждём, пока ребёнок прочитает задание вслух. */
    READ_TASK,

    /** Устный ответ. */
    ORAL,

    /** Ребёнок записывает в тетрадь. */
    WRITE,

    /** Ждём фото тетради. */
    PHOTO,

    /** Тетрадь проверена с ошибками — исправить и снова сфотографировать. */
    FIX,

    DONE,
    POSTPONED,
    ABANDONED,
}

/**
 * Состояние задания. Неизменяемое и сериализуемое: ViewModel держит его в
 * StateFlow и кладёт в SavedStateHandle строкой ([TaskFlow.encode]).
 */
@Serializable
data class TaskFlowState(
    val subject: Subject,
    val language: Language,
    val bookTitle: String? = null,
    val pageLabel: String? = null,
    val step: TaskStep = TaskStep.READ_TASK,
    /** Найденное задание; null, пока ребёнок не прочитал его верно. */
    val task: IdentifiedTask? = null,
    /** Сколько раз чтение задания не подошло (просили перечитать). */
    val readAttempts: Int = 0,
    /** Устные ответы по порядку, включая верный. */
    val oralAnswers: List<String> = emptyList(),
    /** Подсказки к неверным устным ответам по порядку. */
    val hints: List<String> = emptyList(),
    /** Принятый (верный) устный ответ; null — устного шага не было или ещё не принят. */
    val acceptedOral: String? = null,
    /** Итоги проверок тетради по порядку. */
    val notebookResults: List<String> = emptyList(),
    /** Ошибки последней проверки тетради (пусто, если ошибок нет или проверок не было). */
    val lastMistakes: List<String> = emptyList(),
    /** Последняя проверка тетради нашла ошибки. */
    val lastNotebookFailed: Boolean = false,
) {
    /** Неверных устных ответов подряд (верный ответ завершает шаг, поэтому — всех неверных). */
    val wrongOralCount: Int get() = hints.size

    /** Номер следующей устной попытки, с 1 — для [HomeworkChecker.checkOral]. */
    val nextOralAttempt: Int get() = oralAnswers.size + 1

    /** После [TaskFlow.STEP_BY_STEP_AFTER] неверных — пошаговые вопросы и кнопка «Отложить». */
    val stepByStep: Boolean get() = wrongOralCount >= TaskFlow.STEP_BY_STEP_AFTER

    val finished: Boolean
        get() = step == TaskStep.DONE || step == TaskStep.POSTPONED || step == TaskStep.ABANDONED

    /** «Отложить» доступно с любого шага после чтения задания, пока не завершено. */
    val canPostpone: Boolean get() = task != null && !finished
}

object TaskFlow {
    /** После стольких неверных устных ответов подсказки пошаговые. */
    const val STEP_BY_STEP_AFTER = 3

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun start(subject: Subject, language: Language, bookTitle: String? = null, pageLabel: String? = null) =
        TaskFlowState(subject = subject, language = language, bookTitle = bookTitle, pageLabel = pageLabel)

    /**
     * Ребёнок прочитал задание, модель его нашла. Прочитано неверно — снова
     * READ_TASK, счётчик попыток чтения растёт; верно — ORAL либо WRITE (по режиму).
     */
    fun onTaskIdentified(state: TaskFlowState, task: IdentifiedTask): TaskFlowState {
        if (state.step != TaskStep.READ_TASK) return state
        if (!task.readCorrectly) return state.copy(readAttempts = state.readAttempts + 1)
        val next = when (task.mode) {
            AnswerMode.ORAL_THEN_WRITE -> TaskStep.ORAL
            AnswerMode.WRITE_ONLY -> TaskStep.WRITE
        }
        return state.copy(task = task, step = next)
    }

    /**
     * Устный ответ и его проверка. Неверно — остаёмся в ORAL, подсказка в
     * hints; верно — WRITE с принятым ответом.
     */
    fun onOral(state: TaskFlowState, answer: String, check: OralCheck): TaskFlowState {
        if (state.step != TaskStep.ORAL) return state
        val answers = state.oralAnswers + answer
        return if (check.correct) {
            state.copy(oralAnswers = answers, acceptedOral = answer, step = TaskStep.WRITE)
        } else {
            state.copy(oralAnswers = answers, hints = state.hints + check.reply)
        }
    }

    /** Ребёнок записал в тетрадь и готов фотографировать. */
    fun onWritten(state: TaskFlowState): TaskFlowState =
        if (state.step == TaskStep.WRITE) state.copy(step = TaskStep.PHOTO) else state

    /** Тетрадь проверена: всё верно — DONE; ошибки — FIX. */
    fun onNotebook(state: TaskFlowState, check: NotebookCheck): TaskFlowState {
        if (state.step != TaskStep.PHOTO) return state
        val results = state.notebookResults + check.reply
        return if (check.ok) {
            state.copy(notebookResults = results, lastMistakes = emptyList(), lastNotebookFailed = false, step = TaskStep.DONE)
        } else {
            state.copy(
                notebookResults = results,
                lastMistakes = check.mistakes,
                lastNotebookFailed = true,
                step = TaskStep.FIX,
            )
        }
    }

    /** Исправил в тетради — снова ждём фото. */
    fun onFixed(state: TaskFlowState): TaskFlowState =
        if (state.step == TaskStep.FIX) state.copy(step = TaskStep.PHOTO) else state

    /** «Отложить — разберём со взрослым»: с любого шага после чтения задания. */
    fun postpone(state: TaskFlowState): TaskFlowState =
        if (state.canPostpone) state.copy(step = TaskStep.POSTPONED) else state

    /** Ушёл, не закончив. */
    fun abandon(state: TaskFlowState): TaskFlowState =
        if (state.finished) state else state.copy(step = TaskStep.ABANDONED)

    /** Исход для истории; null — задание ещё не найдено, записывать нечего. */
    fun outcome(state: TaskFlowState): TaskOutcome? {
        if (state.task == null) return null
        return when (state.step) {
            TaskStep.DONE -> TaskOutcome.DONE
            TaskStep.POSTPONED -> TaskOutcome.POSTPONED
            // ушёл после проверки тетради с ошибками (на шаге FIX или при повторном фото)
            else -> if (state.lastNotebookFailed) TaskOutcome.DONE_WITH_MISTAKES else TaskOutcome.ABANDONED
        }
    }

    /** Запись для истории. null, если задание не было найдено. */
    fun toRecord(state: TaskFlowState, id: String, at: Long): TaskRecord? {
        val task = state.task ?: return null
        val outcome = outcome(state) ?: return null
        return TaskRecord(
            id = id,
            at = at,
            subject = state.subject,
            language = state.language,
            bookTitle = state.bookTitle,
            pageLabel = state.pageLabel,
            task = task,
            oralAnswers = state.oralAnswers,
            hints = state.hints,
            notebookResults = state.notebookResults,
            outcome = outcome,
        )
    }

    /** Состояние → строка для SavedStateHandle. */
    fun encode(state: TaskFlowState): String = json.encodeToString(TaskFlowState.serializer(), state)

    /** Строка → состояние; null, если строка повреждена (начинаем задание заново). */
    fun decode(text: String): TaskFlowState? = try {
        json.decodeFromString(TaskFlowState.serializer(), text)
    } catch (e: SerializationException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }
}
