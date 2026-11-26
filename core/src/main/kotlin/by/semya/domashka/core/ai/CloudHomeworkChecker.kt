package by.semya.domashka.core.ai

import by.semya.domashka.core.homework.HomeworkChecker
import by.semya.domashka.core.homework.IdentifiedTask
import by.semya.domashka.core.homework.NotebookCheck
import by.semya.domashka.core.homework.OralCheck
import by.semya.domashka.core.homework.TaskSource
import by.semya.domashka.core.homework.AnswerMode
import by.semya.domashka.core.journal.JournalSink
import kotlinx.coroutines.delay

/**
 * Режим «Домашнее задание» через облачную службу. Транспорт, ключ, повторы и журнал —
 * общие с [CloudHomeworkAssistant] ([ModelCaller]).
 *
 * Модели: картинка страницы (в поиске задания и в устной проверке) и фото тетради уходят
 * config(VISION) (Settings.visionModel);
 * всё без картинок — config(CHAT). Нет ключа — [AiException] NO_KEY.
 * Ответ, не разобравшийся как JSON, повторяется один раз (FORMAT); сырой текст
 * модели ребёнку не отдаётся.
 *
 * Журнал: операции «Найти задание», «Проверка устного ответа», «Проверка тетради»;
 * фото — «[фото N КБ]», ключ не попадает. Расход — в [usageSink] (вход, выход, кэш).
 */
class CloudHomeworkChecker(
    private val transport: AiTransport,
    private val usageSink: (AiUsage) -> Unit = {},
    private val journal: JournalSink = JournalSink.NONE,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val config: (AiTask) -> AiConfig?,
) : HomeworkChecker {

    private val caller = ModelCaller(transport, usageSink, journal, pause, config)

    override suspend fun identifyTask(source: TaskSource, childReading: String): IdentifiedTask {
        if (source.pageText.isBlank() && source.pageImage == null) {
            throw AiException(AiException.Kind.BAD_REQUEST, "Нет страницы учебника: выбери страницу или сфотографируй её.")
        }
        // Молчание — не повод тратить обращение
        if (childReading.isBlank()) {
            return IdentifiedTask(
                null, "", "", AnswerMode.ORAL_THEN_WRITE, false,
                HomeworkPrompts.Texts.readAgain(source.language),
            )
        }
        val image = source.pageImage
        val system = HomeworkPrompts.identifySystem(
            source.pageText, image != null, source.subject, source.language, source.pageLabel,
        )
        val parts = buildList {
            if (image != null) add(AiPart.Image(image))
            add(AiPart.Text(HomeworkPrompts.identifyMessage(childReading)))
        }
        return withFormatRetry {
            val reply = caller.ask(
                if (image != null) AiTask.VISION else AiTask.CHAT,
                AiOperation.FIND_TASK, system,
                listOf(AiMessage(AiMessage.Role.USER, parts)), MAX_TOKENS_FIND,
            )
            HomeworkPrompts.parseIdentified(reply, source.language)
        }
    }

    override suspend fun checkOral(
        source: TaskSource,
        task: IdentifiedTask,
        answer: String,
        attempt: Int,
        previousAnswers: List<String>,
    ): OralCheck {
        // Задание по рисунку, схеме, таблице без картинки не проверить: страница уходит VISION-модели
        val page = source.pageImage
        val system = HomeworkPrompts.oralSystem(task, source.subject, source.language, page != null)
        val message = HomeworkPrompts.oralMessage(answer, attempt, previousAnswers)
        val parts = buildList {
            if (page != null) add(AiPart.Image(page, cacheable = true))
            add(AiPart.Text(message))
        }
        var tries = 0
        return withFormatRetry {
            tries++
            val reply = caller.ask(
                if (page != null) AiTask.VISION else AiTask.CHAT,
                AiOperation.CHECK_ORAL, system, listOf(AiMessage(AiMessage.Role.USER, parts)), MAX_TOKENS_ORAL,
            )
            // Со второй попытки подсказка с готовым ответом заменяется нейтральной фразой
            HomeworkPrompts.parseOral(reply, source.language, safeFallback = tries > 1, task = task)
        }
    }

    override suspend fun checkNotebook(
        source: TaskSource,
        task: IdentifiedTask,
        notebook: PageImage,
        acceptedOral: String?,
    ): NotebookCheck {
        val system = HomeworkPrompts.notebookSystem(task, source.subject, source.language, acceptedOral)
        var tries = 0
        return withFormatRetry {
            tries++
            val reply = caller.ask(
                AiTask.VISION, AiOperation.CHECK_NOTEBOOK, system,
                listOf(
                    AiMessage(
                        AiMessage.Role.USER,
                        listOf(AiPart.Image(notebook), AiPart.Text(HomeworkPrompts.notebookMessage())),
                    ),
                ),
                MAX_TOKENS_NOTEBOOK,
            )
            HomeworkPrompts.parseNotebook(reply, source.language, safeFallback = tries > 1, task = task)
        }
    }

    /** Один повтор, если ответ модели не разобрался (бесплатные модели иногда отвечают не в формате). */
    private suspend fun <T> withFormatRetry(block: suspend () -> T): T =
        try {
            block()
        } catch (e: AiException) {
            if (e.kind != AiException.Kind.FORMAT) throw e
            pause(CloudHomeworkAssistant.RETRY_DELAYS_MS[0])
            block()
        }

    companion object {
        // Явные потолки на одно обращение, с запасом на «рассуждения» бесплатных моделей
        const val MAX_TOKENS_FIND = 900
        const val MAX_TOKENS_ORAL = 700
        // Тетрадь: written (что написал ребёнок) и expected — обе записи целиком, для списывания длинные
        const val MAX_TOKENS_NOTEBOOK = 1600
    }
}
