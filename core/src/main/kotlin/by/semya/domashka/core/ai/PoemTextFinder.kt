package by.semya.domashka.core.ai

import by.semya.domashka.core.Language
import by.semya.domashka.core.journal.JournalSink
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Стихотворение со страницы: название и текст (строки — через перевод строки). */
data class PoemText(val title: String, val text: String)

/**
 * «Стихотворение наизусть» (сборка 75): текст стихотворения со страницы учебника по заданию из дневника.
 * На странице бывают вопросы, рисунки, соседние тексты — модель возвращает только само стихотворение, дословно.
 * Текст страницы — config(CHAT); только картинка (страница-скан, фото) — config(VISION).
 */
class PoemTextFinder(
    transport: AiTransport,
    usageSink: (AiUsage) -> Unit = {},
    journal: JournalSink = JournalSink.NONE,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    config: (AiTask) -> AiConfig?,
) {
    private val caller = ModelCaller(transport, usageSink, journal, pause, config)

    /** @throws AiException FORMAT — стихотворения на странице нет или ответ не разобрался. */
    suspend fun find(task: String, language: Language, pageText: String?, pageImage: PageImage?): PoemText {
        val text = pageText?.trim()?.takeIf { it.length >= MIN_TEXT }
        if (text == null && pageImage == null) {
            throw AiException(AiException.Kind.BAD_REQUEST, "Нет страницы со стихотворением: сфотографируй её.")
        }
        val system = PoemPrompts.system(task, language, text)
        val parts = buildList {
            if (text == null && pageImage != null) add(AiPart.Image(pageImage))
            add(AiPart.Text(PoemPrompts.MESSAGE))
        }
        val kind = if (text == null) AiTask.VISION else AiTask.CHAT
        suspend fun once() = PoemPrompts.parse(
            caller.ask(kind, AiOperation.RECOGNIZE_PAGE, system, listOf(AiMessage(AiMessage.Role.USER, parts)), MAX_TOKENS),
        )
        return try {
            once()
        } catch (e: AiException) {
            if (e.kind != AiException.Kind.FORMAT) throw e
            pause(CloudHomeworkAssistant.RETRY_DELAYS_MS[0])
            once()
        }
    }

    companion object {
        const val MAX_TOKENS = 1500
        /** Короче — это не текст страницы, а обрывок (скан без текста). */
        const val MIN_TEXT = 40
    }
}

object PoemPrompts {
    const val MESSAGE = "Найди стихотворение и верни JSON."

    fun system(task: String, language: Language, pageText: String?): String = """
        Тебе дают страницу школьного учебника литературы (Беларусь) ${if (pageText != null) "текстом" else "картинкой"} и задание из дневника. Ученик учит стихотворение наизусть.
        ${Prompts.DATA_NOTE}
        ${Prompts.fence("задание_из_дневника", task)}
        ${if (pageText != null) Prompts.fence("страница_учебника", pageText.take(NotebookReviewPrompts.MAX_PAGE_CHARS)) else ""}

        Найди на странице стихотворение, о котором задание (если стихотворений несколько — то, что названо в задании; не названо — первое).
        Перепиши его ДОСЛОВНО, как напечатано${if (language == Language.BE) ", па-беларуску" else ""}: каждая строка стиха — с новой строки, строфы — через пустую строку.
        Не добавляй название, автора, номера строк, вопросы и задания после текста, подписи к рисункам, колонтитулы и номера страниц.
        Перенос слова в конце строки печати («таинствен-» / «ная») соедини в одно слово.
        Стихотворения на странице нет: {"found":false,"title":"","text":""}.
        Верни ТОЛЬКО один JSON без пояснений:
        {"found":true,"title":"Автор. Название","text":"строка 1\nстрока 2"}
    """.trimIndent()

    fun parse(reply: String): PoemText {
        val obj = Prompts.findJsonObject(reply, "text") ?: throw notFound("Не удалось разобрать ответ помощника. Попробуйте ещё раз.")
        val found = (obj["found"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
        val text = (obj["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            .replace("\r", "").lines().map { it.trim() }.joinToString("\n").trim()
        // Стихотворения нет — не сбой формата: повторять запрос незачем
        if (found == "false" || text.isBlank()) {
            throw AiException(AiException.Kind.BAD_REQUEST, "На странице не нашлось стихотворения — сфотографируй страницу, где оно напечатано.")
        }
        val title = (obj["title"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        return PoemText(title, text)
    }

    private fun notFound(m: String) = AiException(AiException.Kind.FORMAT, m)
}
