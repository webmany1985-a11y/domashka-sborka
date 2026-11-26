package by.semya.domashka.core.ai

import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.SchoolDays
import by.semya.domashka.core.homework.Subject
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeParseException

/**
 * Промпты и разбор ответов «Дневник»: задания из фото страницы, речи и текста
 * электронного дневника. Чистые функции, как [HomeworkPrompts].
 *
 * Правила дат (учебные дни — понедельник–пятница):
 * «на завтра», «на пятницу», «на понедельник» считаются от сегодняшнего дня;
 * «на пятницу» в пятницу — следующая пятница; день не указан — следующий учебный день
 * ([nextSchoolDay]). Модели передаётся календарь на две недели вперёд, а разбор ответа
 * подстраховывает: пустая или не ISO-дата заменяется следующим учебным днём.
 */
object DiaryPrompts {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val WEEKDAYS = mapOf(
        DayOfWeek.MONDAY to "понедельник",
        DayOfWeek.TUESDAY to "вторник",
        DayOfWeek.WEDNESDAY to "среда",
        DayOfWeek.THURSDAY to "четверг",
        DayOfWeek.FRIDAY to "пятница",
        DayOfWeek.SATURDAY to "суббота",
        DayOfWeek.SUNDAY to "воскресенье",
    )

    /** Разбор ISO-даты; null — не дата (в том числе 2026-02-30). */
    fun parseDate(s: String?): LocalDate? =
        try {
            s?.trim()?.takeIf { it.length == 10 }?.let { LocalDate.parse(it) }
        } catch (e: DateTimeParseException) {
            null
        }

    /** Следующий учебный день (пн–пт) после [today]: пятница, суббота и воскресенье дают понедельник. */
    fun nextSchoolDay(today: LocalDate): LocalDate = LocalDate.parse(SchoolDays.nextSchoolDay(today.toString()))

    /** @throws AiException BAD_REQUEST — [today] не дата ГГГГ-ММ-ДД (ошибка программы, не модели). */
    fun requireToday(today: String): LocalDate =
        parseDate(today) ?: throw AiException(AiException.Kind.BAD_REQUEST, "Не удалось определить сегодняшнюю дату.")

    private fun calendar(today: LocalDate): String = buildString {
        appendLine("Календарь (дата — день недели):")
        for (i in 0..14) {
            val d = today.plusDays(i.toLong())
            val mark = when (i) {
                0 -> " — сегодня"
                1 -> " — завтра"
                else -> ""
            }
            appendLine("$d — ${WEEKDAYS.getValue(d.dayOfWeek)}$mark")
        }
    }.trimEnd()

    private fun rules(today: LocalDate): String = """
        Ты разбираешь домашние задания из школьного дневника ученика начальной школы (Беларусь). Задания на русском или беларускай мове.
        Сегодня ${today} (${WEEKDAYS.getValue(today.dayOfWeek)}). Учебные дни — с понедельника по пятницу.
        ${calendar(today)}
        ${Prompts.DATA_NOTE}

        Что сделать: выпиши КАЖДОЕ домашнее задание отдельной записью. Если по предмету несколько заданий на один день, это несколько записей или одна запись с полным текстом — как написано в источнике.
        Поля записи:
        - date — день, НА который задано, строго ГГГГ-ММ-ДД. «На завтра» — завтрашний день из календаря; «на пятницу», «на понедельник» — ближайший такой день ПОСЛЕ сегодняшнего (если сегодня пятница, «на пятницу» — через неделю); дата в источнике (например, «14.10») — эта дата в ближайшем будущем. Если день не указан — следующий учебный день: после пятницы, субботы и воскресенья — понедельник.
        - dateGiven — true, если день в источнике указан («на завтра», «на пятницу», «14.11»); false, если не указан.
        - subject — ровно одно из: MATH (математика), RUSSIAN (русский язык), BELARUSIAN (беларуская мова), READING (литературное чтение), OTHER (всё остальное: английский, человек и мир, труд, музыка, физкультура и т. д.).
        - subjectName — название предмета как в источнике («Человек и мир», «Англ. яз.»).
        - text — само задание, как оно написано, на том же языке (русском или беларуском), без перевода и без переписывания. Не решай задание и не дополняй его.
        - page — страница учебника («34») или null, если не указана.
        - number — номер упражнения или задачи («5», «3, 4») или null, если не указан.
        Не придумывай заданий, которых нет в источнике. Если заданий нет — верни пустой массив [].
        Верни ТОЛЬКО JSON-массив без пояснений до и после:
        [{"date":"2026-10-12","dateGiven":false,"subject":"MATH","subjectName":"Математика","text":"с. 34, № 5","page":"34","number":"5"}]
    """.trimIndent()

    /** Фото страницы бумажного дневника или доски; картинка идёт отдельной частью сообщения. */
    fun photoSystem(today: LocalDate): String =
        rules(today) + "\nИсточник — фото страницы дневника или доски. Читай рукописный текст внимательно; нечитаемое не угадывай."

    fun photoMessage(): String = "Выпиши домашние задания с этого фото."

    /** Распознанная речь: возможны ошибки распознавания и числа словами. */
    fun speechSystem(today: LocalDate): String =
        rules(today) + "\nИсточник — распознанная речь, в ней бывают ошибки распознавания. Числа словами записывай цифрами " +
            "(«страница тридцать четыре» — page \"34\"). Предмет определяй по смыслу («по математике», «по русскому»)."

    fun speechMessage(spoken: String): String = "Что сказали:\n" + Prompts.fence("речь", spoken)

    /** Текст страницы электронного дневника, скопированный с экрана: лишние меню и подписи пропускай. */
    fun pageSystem(today: LocalDate): String =
        rules(today) + "\nИсточник — текст страницы электронного дневника; в нём есть меню, даты, оценки и подписи — " +
            "бери только домашние задания. Дата записи — это день, к которому относится строка расписания (или «на когда» задано)."

    /** Предел текста страницы, уходящего модели: остальное отбрасывается. */
    const val MAX_PAGE_CHARS = 20_000

    fun pageMessage(pageText: String): String =
        "Текст страницы дневника:\n" + Prompts.fence("страница", pageText.take(MAX_PAGE_CHARS))

    // ---------- разбор ответа ----------

    /**
     * Ответ модели → черновики. Терпимо к ```json-обёртке, тексту вокруг, рассуждениям,
     * одиночному объекту вместо массива и к объекту-обёртке {"items":[...]}.
     * Пустой массив — не ошибка. Нет ни массива, ни записей — [AiException.Kind.FORMAT].
     * Записи без текста отбрасываются; неизвестный subject — OTHER; дата не ISO — следующий учебный день.
     */
    fun parse(reply: String, today: LocalDate): List<DiaryDraft> {
        val items = findItems(reply) ?: throw formatError()
        val fallbackDate = nextSchoolDay(today).toString()
        val seen = HashSet<String>()
        return items.mapNotNull { draft(it, fallbackDate) }
            .filter { seen.add(it.date + "|" + it.subject + "|" + norm(it.text)) }
    }

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    private fun draft(o: JsonObject, fallbackDate: String): DiaryDraft? {
        val text = str(o["text"]) ?: return null
        val subject = str(o["subject"])?.uppercase()
            ?.let { s -> Subject.entries.firstOrNull { it.name == s } } ?: Subject.OTHER
        val name = str(o["subjectName"]) ?: subject.title
        val parsed = parseDate(str(o["date"]))?.toString()
        val date = parsed ?: fallbackDate
        // Даты нет или она не ISO — день не указан; иначе — как сказала модель (нет поля — неизвестно)
        val given = if (parsed == null) false else bool(o["dateGiven"])
        return DiaryDraft(date, subject, name, text, str(o["page"]), str(o["number"]), dateGiven = given)
    }

    /** true/false из примитива (в том числе строкой «true»); прочее — null. */
    private fun bool(e: JsonElement?): Boolean? = when (str(e)?.lowercase()) {
        "true" -> true
        "false" -> false
        else -> null
    }

    /** Строка из примитива (число тоже); пустое, «null», «—» — null. */
    private fun str(e: JsonElement?): String? {
        val s = (e as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull?.trim() ?: return null
        return s.takeIf { it.isNotEmpty() && !it.equals("null", true) && it != "-" && it != "—" }
    }

    private fun findItems(reply: String): List<JsonObject>? {
        val s = Prompts.stripThinking(reply)
        var emptyArray = false
        var best: List<JsonObject>? = null
        var i = s.indexOf('[')
        while (i >= 0) {
            val end = balancedEnd(s, i, '[', ']')
            if (end > i) {
                val parsed = runCatching { json.parseToJsonElement(s.substring(i, end + 1)) }.getOrNull()
                if (parsed is JsonArray && parsed.all { it is JsonObject }) {
                    if (parsed.isEmpty()) emptyArray = true else best = parsed.map { it as JsonObject }
                    i = s.indexOf('[', end + 1)
                    continue
                }
            }
            i = s.indexOf('[', i + 1)
        }
        if (best != null) return best
        // Объект-обёртка или одиночная запись
        var o = s.indexOf('{')
        var single: JsonObject? = null
        while (o >= 0) {
            val end = balancedEnd(s, o, '{', '}')
            if (end > o) {
                val parsed = runCatching { json.parseToJsonElement(s.substring(o, end + 1)) }.getOrNull()
                if (parsed is JsonObject) {
                    val inner = parsed.values.firstOrNull { v -> v is JsonArray && v.isNotEmpty() && v.all { it is JsonObject } }
                    if (inner != null) return (inner as JsonArray).map { it as JsonObject }
                    if ("text" in parsed) single = parsed
                }
                o = s.indexOf('{', end + 1)
                continue
            }
            o = s.indexOf('{', o + 1)
        }
        if (single != null) return listOf(single)
        return if (emptyArray) emptyList() else null
    }

    private fun balancedEnd(s: String, start: Int, open: Char, close: Char): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (k in start until s.length) {
            val c = s[k]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else when (c) {
                '"' -> inString = true
                open -> depth++
                close -> { depth--; if (depth == 0) return k }
            }
        }
        return -1
    }

    private fun formatError() =
        AiException(AiException.Kind.FORMAT, "Не удалось разобрать ответ помощника. Попробуйте ещё раз.")
}
