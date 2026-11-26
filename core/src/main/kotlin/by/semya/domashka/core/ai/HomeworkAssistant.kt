package by.semya.domashka.core.ai

import by.semya.domashka.core.Language
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.core.reading.ReadingResult
import kotlinx.coroutines.delay

/**
 * Всё, что приложение просит у модели. Экраны знают только этот интерфейс;
 * в тестах ViewModel подставляется поддельная реализация.
 *
 * Все методы при сбое бросают [AiException] с текстом для экрана.
 * [Language] — язык занятия: отзыв, вопросы, подсказки — на языке учебника.
 */
interface HomeworkAssistant {

    /** Критерий 1: фото страницы → текст, вопросы со страницы, язык учебника. */
    suspend fun recognizePage(image: PageImage): PageContent

    /** Критерий 4: короткий доброжелательный отзыв, без оценки скорости. */
    suspend fun readingFeedback(result: ReadingResult, childName: String, language: Language): String

    /** Критерий 5: вопросы по тексту, если на странице их нет. */
    suspend fun makeQuestions(text: String, language: Language, count: Int = 3): List<String>

    /**
     * Критерий 6: оценка ответа. [hintsGiven] — сколько подсказок уже было
     * по этому вопросу (0..2): модель не повторяет прежнюю подсказку.
     */
    suspend fun checkAnswer(
        text: String,
        question: String,
        answer: String,
        hintsGiven: Int,
        language: Language,
    ): AnswerVerdict

    /**
     * Критерии 7–8: ответ в беседе «Спросить». [history] — все реплики,
     * последняя — вопрос ребёнка. [task] попадает в системный промпт.
     * [language] — язык по умолчанию (язык занятия или Settings.defaultLanguage);
     * модель отвечает на том языке, на котором спросил ребёнок.
     */
    suspend fun chat(
        history: List<ChatTurn>,
        task: TaskContext,
        childName: String,
        language: Language,
    ): String

    /**
     * «Ответ» в учебнике, открытом из дневника (сборка 54) — только для родителя, после ПИН: правильные ответы на
     * задание [task] со страницы [page] ([pageLabel] — печатный номер). Ребёнку этот ответ не показывается —
     * беседа и вопросы по-прежнему задание не решают.
     */
    suspend fun parentAnswer(task: String, page: PageImage, pageLabel: String?): String =
        throw AiException(AiException.Kind.BAD_REQUEST, "Ответ недоступен.")
}

/** Для какой операции нужна модель: фото страницы или разговор. */
enum class AiTask { VISION, CHAT }

/**
 * Реализация через облачную службу. [config] читается на каждый вызов —
 * смена службы, модели или ключа в настройках действует без перезапуска.
 * recognizePage берёт config(VISION) (Settings.visionModel), остальные —
 * config(CHAT) (Settings.chatModel). Нет ключа — null, и тогда
 * [AiException] с kind = NO_KEY.
 *
 * Потоковый ответ не используется сознательно: ответы короткие (1–4
 * предложения, JSON из нескольких полей), а озвучивать их можно только целиком.
 *
 * @param usageSink получает расход каждого успешного обращения (вход, выход, кэш).
 *   Пока не подключён: AppContainer его не передаёт, расход нигде не сохраняется
 *   и в приложении не виден — хранилище и экран расхода ещё предстоит сделать.
 * @param journal получает запись MODEL_REQUEST на каждое обращение, включая повторы и
 *   неудачные: операция, модель, длительность, токены, запрос (системный промпт и
 *   сообщения текстом, фото — «[фото N КБ]»), ответ или ошибка. Ключ, заголовки и
 *   адрес в запись не попадают; ключ, названный службой в тексте ошибки, вырезается.
 * @param pause пауза между повторами (в тестах — без ожидания).
 */
class CloudHomeworkAssistant(
    private val transport: AiTransport,
    private val usageSink: (AiUsage) -> Unit = {},
    private val journal: JournalSink = JournalSink.NONE,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    // Последним — чтобы работал вызов CloudHomeworkAssistant(transport) { task -> ... }
    private val config: (AiTask) -> AiConfig?,
) : HomeworkAssistant {

    private val caller = ModelCaller(transport, usageSink, journal, pause, config)

    override suspend fun recognizePage(image: PageImage): PageContent {
        val page = withFormatRetry {
            val reply = ask(
                AiTask.VISION, AiOperation.RECOGNIZE_PAGE, Prompts.recognizePage(),
                listOf(
                    AiMessage(
                        AiMessage.Role.USER,
                        listOf(AiPart.Image(image), AiPart.Text("Перепиши страницу по правилам и верни JSON.")),
                    ),
                ),
                MAX_TOKENS_PAGE,
            )
            Prompts.parsePage(reply)
        }
        // Пустой текст — это не сбой формата (повтор не поможет), а нечитаемое фото
        if (page.text.isBlank()) {
            throw AiException(
                AiException.Kind.FORMAT,
                "Не удалось прочитать текст на фото. Сфотографируйте страницу ещё раз, поближе и при хорошем свете.",
            )
        }
        return page
    }

    override suspend fun readingFeedback(result: ReadingResult, childName: String, language: Language): String {
        val reply = ask(
            AiTask.CHAT, AiOperation.FEEDBACK, Prompts.readingFeedback(result, childName, language),
            listOf(AiMessage.user("Напиши отзыв.")), MAX_TOKENS_SHORT,
        )
        return Prompts.cleanFeedback(reply).ifBlank {
            throw AiException(AiException.Kind.FORMAT, "Модель не ответила. Попробуйте ещё раз.")
        }
    }

    override suspend fun makeQuestions(text: String, language: Language, count: Int): List<String> =
        withFormatRetry {
            val reply = ask(
                AiTask.CHAT, AiOperation.QUESTIONS, Prompts.makeQuestions(text, language, count),
                listOf(AiMessage.user("Составь вопросы.")), MAX_TOKENS_QUESTIONS,
            )
            Prompts.parseQuestions(reply).take(count).ifEmpty {
                throw AiException(AiException.Kind.FORMAT, "Не удалось составить вопросы. Попробуйте ещё раз.")
            }
        }

    override suspend fun checkAnswer(
        text: String,
        question: String,
        answer: String,
        hintsGiven: Int,
        language: Language,
    ): AnswerVerdict = withFormatRetry {
        val reply = ask(
            AiTask.CHAT, AiOperation.CHECK_ANSWER, Prompts.checkAnswer(text, question, hintsGiven, language),
            listOf(AiMessage.user(Prompts.answerMessage(answer))), MAX_TOKENS_SHORT,
        )
        Prompts.parseVerdict(reply, language)
    }

    override suspend fun chat(
        history: List<ChatTurn>,
        task: TaskContext,
        childName: String,
        language: Language,
    ): String {
        val messages = chatMessages(history)
        val reply = ask(
            AiTask.CHAT, AiOperation.CHAT, Prompts.chatSystem(task, childName, language),
            messages, MAX_TOKENS_CHAT,
        )
        return Prompts.cleanText(reply).ifBlank {
            throw AiException(AiException.Kind.FORMAT, "Модель не ответила. Попробуйте ещё раз.")
        }
    }

    override suspend fun parentAnswer(task: String, page: PageImage, pageLabel: String?): String {
        val reply = ask(
            AiTask.VISION, AiOperation.PARENT_ANSWER, Prompts.parentAnswerSystem(),
            listOf(AiMessage(AiMessage.Role.USER, listOf(AiPart.Image(page), AiPart.Text(Prompts.parentAnswerMessage(task, pageLabel))))),
            MAX_TOKENS_PARENT_ANSWER,
        )
        return Prompts.cleanText(reply).ifBlank {
            throw AiException(AiException.Kind.FORMAT, "Модель не ответила. Попробуйте ещё раз.")
        }
    }

    /**
     * Реплики → сообщения службы: последние [MAX_HISTORY_TURNS], начиная с реплики
     * ребёнка, подряд идущие реплики одного автора склеены (Anthropic требует
     * чередования ролей).
     */
    internal fun chatMessages(history: List<ChatTurn>): List<AiMessage> {
        val tail = history.filter { it.text.isNotBlank() }.takeLast(MAX_HISTORY_TURNS)
            .dropWhile { it.role != ChatTurn.Role.CHILD }
        if (tail.isEmpty() || tail.last().role != ChatTurn.Role.CHILD) {
            throw AiException(AiException.Kind.BAD_REQUEST, "Я не расслышал вопрос. Спроси ещё раз.")
        }
        val merged = ArrayList<ChatTurn>()
        for (t in tail) {
            val prev = merged.lastOrNull()
            if (prev != null && prev.role == t.role) merged[merged.lastIndex] = prev.copy(text = prev.text + "\n" + t.text)
            else merged.add(t)
        }
        return merged.map {
            if (it.role == ChatTurn.Role.CHILD) AiMessage.user(it.text) else AiMessage.assistant(it.text)
        }
    }

    /** Один повтор, если ответ модели не разобрался (бесплатные модели иногда отвечают не в формате). */
    private suspend fun <T> withFormatRetry(block: suspend () -> T): T =
        try {
            block()
        } catch (e: AiException) {
            if (e.kind != AiException.Kind.FORMAT) throw e
            pause(RETRY_DELAYS_MS[0])
            block()
        }

    private suspend fun ask(
        task: AiTask,
        operation: AiOperation,
        system: String,
        messages: List<AiMessage>,
        maxTokens: Int,
    ): String = caller.ask(task, operation, system, messages, maxTokens)

    companion object {
        // Явные потолки на одно обращение. Запас на «рассуждения» бесплатных моделей.
        const val MAX_TOKENS_PAGE = 3000
        const val MAX_TOKENS_QUESTIONS = 800
        const val MAX_TOKENS_SHORT = 600
        const val MAX_TOKENS_CHAT = 700
        const val MAX_TOKENS_PARENT_ANSWER = 2000
        const val MAX_HISTORY_TURNS = 12
        internal val RETRY_DELAYS_MS = listOf(1500L, 4000L)
    }
}
