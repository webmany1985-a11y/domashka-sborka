package by.semya.domashka.core.ai

import by.semya.domashka.core.Language
import by.semya.domashka.core.homework.NotebookReview
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.journal.JournalSink
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** Задание из дневника, по которому проверяется тетрадь. */
data class DiaryTask(
    val subject: Subject,
    /** Название предмета, как в дневнике («Физика», «Человек и мир»). */
    val subjectName: String,
    /** Текст задания из дневника («упр. 45, с. 30»). */
    val text: String,
    val language: Language,
    /** Класс ученика; null — неизвестен (тогда — начальная школа). */
    val grade: Int? = null,
    /** Текст страницы учебника с заданием, если дневник нашёл её сам; null — без учебника. */
    val pageText: String? = null,
)

/**
 * Проверка тетради по фото для «Проверить» из дневника (сборка 74): одно обращение к модели с картинкой
 * (config(VISION)), ответ — три оценки и разбор ([NotebookReview]). Транспорт, ключ, повторы при сбое сети
 * и журнал — общие ([ModelCaller], операция «Проверка тетради»). Ответ не в формате — один повтор.
 */
class NotebookReviewer(
    transport: AiTransport,
    usageSink: (AiUsage) -> Unit = {},
    journal: JournalSink = JournalSink.NONE,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    config: (AiTask) -> AiConfig?,
) {
    private val caller = ModelCaller(transport, usageSink, journal, pause, config)

    suspend fun review(task: DiaryTask, notebook: PageImage): NotebookReview {
        val system = NotebookReviewPrompts.system(task)
        val messages = listOf(
            AiMessage(AiMessage.Role.USER, listOf(AiPart.Image(notebook), AiPart.Text(NotebookReviewPrompts.MESSAGE))),
        )
        suspend fun once() = NotebookReviewPrompts.parse(
            caller.ask(AiTask.VISION, AiOperation.CHECK_NOTEBOOK, system, messages, MAX_TOKENS),
            task.language,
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
        const val MAX_TOKENS = 1600
    }
}

/** Промпт и разбор ответа проверки тетради из дневника. Чистые функции. */
object NotebookReviewPrompts {
    /** Предел текста страницы учебника в запросе: страница целиком редко длиннее, оглавление не нужно. */
    const val MAX_PAGE_CHARS = 6000

    const val MESSAGE = "Вот фото тетради с домашним заданием. Оцени по правилам и верни JSON."

    private fun pupil(grade: Int?): String = when {
        grade == null || grade <= 4 -> "ученика ${grade ?: 2} класса начальной школы (Беларусь, учебники Республики Беларусь)"
        else -> "ученика $grade класса (Беларусь, учебники и программа Республики Беларусь)"
    }

    private fun subjectRule(task: DiaryTask): String = when (task.subject) {
        Subject.MATH -> "Предмет — математика: все вычисления и задачи реши САМ и сверь с записью."
        Subject.RUSSIAN -> "Предмет — русский язык: правила русской орфографии и пунктуации."
        Subject.BELARUSIAN -> "Предмет — беларуская мова: афіцыйны правапіс (не тарашкевіца)."
        Subject.READING -> "Предмет — литература: точность и полнота ответа по произведению."
        Subject.OTHER -> "Предмет — «${task.subjectName.trim()}»: оценивай по школьной программе этого предмета."
    }

    fun system(task: DiaryTask): String {
        val page = task.pageText?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_PAGE_CHARS)
        return """
            Ты проверяешь домашнее задание в тетради ${pupil(task.grade)} по фотографии. Это рукописная работа: возможны детский почерк и зачёркивания.
            ${Prompts.languageRule(task.language)}
            ${subjectRule(task)}
            ${Prompts.DATA_NOTE}

            Что задано (запись в дневнике):
            ${Prompts.fence("задание_из_дневника", task.text.ifBlank { task.subjectName })}
            ${if (page != null) "Страница учебника, на которой задание (текст из учебника):\n" + Prompts.fence("страница_учебника", page) else "Страницы учебника нет: само задание определи по тетради (номер, условие) и по записи в дневнике."}

            Поставь три оценки от 1 до 5 (5 — отлично):
            - correctness — «Правильность»: задание выполнено верно и полностью (ответы, вычисления, всё ли сделано, то ли упражнение).
            - neatness — «Аккуратность»: почерк, помарки, зачёркивания, поля, ровность записи. Для младших классов не строго.
            - literacy — «Корректность»: грамотность и оформление по правилам — орфография, пунктуация, заглавная буква, точка, «Ответ:» и единицы в задаче, дата и номер упражнения, если они нужны.

            Правила:
            - Не выдумывай ошибок. Неразборчивое место — не ошибка: отдельный пункт «Неразборчиво: …» с местом.
            - Фото нельзя прочитать (темно, смазано, не тетрадь): legible=false, оценки null, mistakes=[], reply — «Не могу разобрать — сфотографируй ближе и ровнее, при хорошем свете».
            - mistakes — разбор ошибок по местам, по порядку: «во второй строке — слово ...: проверь букву после ж». Слово называй так, как его написал ученик. Готовый ответ и исправленное слово не пиши — ученик исправляет сам.
            - Ошибок нет — mistakes=[] и correctness=5.
            - reply — итог ученику, 1–3 коротких предложения: что получилось и что исправить. Не ругай.
            ${Prompts.SPOKEN}
            Верни ТОЛЬКО один JSON без пояснений до и после:
            {"legible":true,"correctness":4,"neatness":5,"literacy":3,"reply":"...","mistakes":["..."]}
        """.trimIndent()
    }

    /** @throws AiException FORMAT — ответ не разобрался либо пуст. */
    fun parse(reply: String, language: Language): NotebookReview {
        val obj = Prompts.findJsonObject(reply, "correctness")
            ?: Prompts.findJsonObject(reply, "legible")
            ?: throw formatError()
        val legible = (obj["legible"] as? JsonPrimitive)?.let { p ->
            p.booleanOrNull ?: p.contentOrNull?.trim()?.lowercase()?.let { it != "false" && it != "нет" }
        } ?: true
        val said = Prompts.cleanText((obj["reply"] as? JsonPrimitive)?.contentOrNull.orEmpty())
        if (!legible) {
            return NotebookReview(false, null, null, null, said.ifBlank { unreadable(language) }, emptyList())
        }
        val mistakes = Prompts.stringList(obj["mistakes"]).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .take(HomeworkPrompts.MAX_MISTAKES)
        val correctness = score(obj["correctness"])
        val neatness = score(obj["neatness"])
        val literacy = score(obj["literacy"])
        if (correctness == null && neatness == null && literacy == null && said.isBlank()) throw formatError()
        // «Всё верно» вместе с замечаниями не бывает: правильность не выше 4, если есть ошибки по делу
        val realMistakes = mistakes.any { !it.startsWith("Неразборчиво") && !it.startsWith("Нечытэльна") }
        val fixedCorrectness = if (realMistakes && correctness == NotebookReview.MAX_SCORE) NotebookReview.MAX_SCORE - 1 else correctness
        return NotebookReview(true, fixedCorrectness, neatness, literacy, said.ifBlank { summary(language, realMistakes) }, mistakes)
    }

    /** 1..5; «4.5» → 5, «4/5» → 4, вне шкалы — в пределы; не число — null. */
    internal fun score(e: kotlinx.serialization.json.JsonElement?): Int? {
        val p = e as? JsonPrimitive ?: return null
        if (p is kotlinx.serialization.json.JsonNull) return null
        val d = p.doubleOrNull ?: p.contentOrNull?.let { Regex("\\d+(?:[.,]\\d+)?").find(it)?.value?.replace(',', '.')?.toDoubleOrNull() }
            ?: return null
        return Math.round(d).toInt().coerceIn(1, NotebookReview.MAX_SCORE)
    }

    private fun unreadable(l: Language) = HomeworkPrompts.Texts.unreadablePhoto(l)

    private fun summary(l: Language, mistakes: Boolean) = when {
        !mistakes -> HomeworkPrompts.Texts.praise(l)
        l == Language.BE -> "Ёсць памылкі — паглядзі разбор ніжэй і выпраў."
        else -> "Есть ошибки — посмотри разбор ниже и исправь."
    }

    private fun formatError() = AiException(AiException.Kind.FORMAT, "Не удалось разобрать ответ помощника. Попробуйте ещё раз.")
}
