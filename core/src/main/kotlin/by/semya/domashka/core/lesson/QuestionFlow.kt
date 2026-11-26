package by.semya.domashka.core.lesson

import by.semya.domashka.core.ai.AnswerVerdict
import kotlinx.serialization.Serializable

// Зона dannye. QuestionOutcome входит в формат файла истории.

@Serializable
enum class QuestionSource { PAGE, GENERATED }

@Serializable
enum class QuestionResult {
    /** Ответил верно с первого раза. */
    CORRECT,

    /** Ответил верно после подсказки. */
    CORRECT_AFTER_HINT,

    /** После двух подсказок верного ответа не было — перешли дальше. */
    NOT_ANSWERED,
}

/** Итог по одному вопросу — для истории (критерий 9). */
@Serializable
data class QuestionOutcome(
    val question: String,
    val answers: List<String>,
    val hintsUsed: Int,
    val result: QuestionResult,
)

/**
 * Состояние вопросов после чтения. Неизменяемое: ViewModel держит его в
 * StateFlow, поворот экрана его не теряет.
 */
data class QuestionFlowState(
    val questions: List<String>,
    val source: QuestionSource,
    /** Номер текущего вопроса; == questions.size — вопросы кончились. */
    val index: Int = 0,
    /** Подсказок по текущему вопросу, 0..MAX_HINTS. */
    val hintsUsed: Int = 0,
    /** Ответы ребёнка на текущий вопрос. */
    val currentAnswers: List<String> = emptyList(),
    val outcomes: List<QuestionOutcome> = emptyList(),
) {
    val current: String? get() = questions.getOrNull(index)
    val finished: Boolean get() = index >= questions.size
}

/** Что сказать ребёнку после ответа. Текст — verdict.reply от модели. */
sealed interface QuestionStep {
    /** Верно — похвала, следующий вопрос (или конец). */
    data class Praise(val reply: String) : QuestionStep

    /** Неверно, подсказка №[number] (1..2), вопрос тот же. */
    data class Hint(val reply: String, val number: Int) : QuestionStep

    /** Подсказки исчерпаны — отметка NOT_ANSWERED, следующий вопрос. */
    data class MoveOn(val reply: String) : QuestionStep
}

data class QuestionTransition(val state: QuestionFlowState, val step: QuestionStep)

object QuestionFlow {
    const val MAX_HINTS = 2

    fun start(questions: List<String>, source: QuestionSource): QuestionFlowState =
        QuestionFlowState(questions = questions, source = source)

    /** Ответ ребёнка на текущий вопрос и оценка модели → новое состояние. */
    fun onAnswer(state: QuestionFlowState, answer: String, verdict: AnswerVerdict): QuestionTransition {
        // Вопросы кончились — ответу не на что ложиться; состояние не меняем
        val question = state.current ?: return QuestionTransition(state, QuestionStep.MoveOn(verdict.reply))
        val answers = state.currentAnswers + answer

        fun advance(result: QuestionResult): QuestionFlowState = state.copy(
            index = state.index + 1,
            hintsUsed = 0,
            currentAnswers = emptyList(),
            outcomes = state.outcomes + QuestionOutcome(
                question = question,
                answers = answers,
                hintsUsed = state.hintsUsed,
                result = result,
            ),
        )

        return when {
            verdict.correct -> {
                val result = if (state.hintsUsed == 0) QuestionResult.CORRECT else QuestionResult.CORRECT_AFTER_HINT
                QuestionTransition(advance(result), QuestionStep.Praise(verdict.reply))
            }

            state.hintsUsed < MAX_HINTS -> {
                val number = state.hintsUsed + 1
                QuestionTransition(
                    state.copy(hintsUsed = number, currentAnswers = answers),
                    QuestionStep.Hint(verdict.reply, number),
                )
            }

            else -> QuestionTransition(advance(QuestionResult.NOT_ANSWERED), QuestionStep.MoveOn(verdict.reply))
        }
    }
}
