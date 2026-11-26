package by.semya.domashka.core.diary

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Разбор HTML страницы дневника ученика schools.by (недельная сетка: заголовок дня
 * «Понедельник, 13 октября», под ним строки таблицы «предмет | задание | отметка»).
 *
 * ВАЖНО: разметка живой страницы НЕ проверена. schools.by из облака недоступен
 * (геоблокировка), открытого описания разметки (репозитории, статьи) найти не удалось —
 * поиск по GitHub и в сети 11.10.2026 ничего по schools.by не дал. Поэтому разбор написан
 * устойчивым к виду, а не к конкретным классам: заголовок дня опознаётся по тексту
 * (день недели/число/месяц, русский и белорусский), строки — по таблице (`tr`/`td`);
 * предмет и задание берутся по подсказкам в классах ячеек (subject/predmet, homework/task/ht/dz),
 * а если их нет — по порядку столбцов после номера урока и времени. Образцы в
 * `src/test/resources/diary/` составлены по этому допущению, не сняты с живой страницы.
 * Первая выгрузка на телефоне покажет, узнана ли разметка; нет — приложение отдаёт текст
 * страницы модели (null отсюда).
 *
 * @return null — разметка не опознана (нет ни одного заголовка дня или ни одной строки с предметом);
 *   пустой список — разметка опознана, заданий нет. Пустые задания («», «-», «нет») пропускаются.
 */
object SchoolsByDiaryParser {
    fun parse(html: String, todayIso: String): List<DiaryDraft>? {
        val today = LocalDate.parse(todayIso)
        val src = html.replace(Regex("(?is)<script.*?</script>|<style.*?</style>|<!--.*?-->"), " ")

        val drafts = LinkedHashSet<DiaryDraft>()
        var day: LocalDate? = null
        var days = 0
        var lessonRows = 0

        val outside = StringBuilder()
        var cells: MutableList<Cell>? = null
        var cell: Cell? = null

        fun flushOutside() {
            if (outside.isNotEmpty()) {
                parseDayHeader(clean(outside.toString()), today)?.let { day = it.first; if (it.second) days++ }
                outside.setLength(0)
            }
        }

        fun finishRow() {
            val row = cells ?: return
            cells = null; cell = null
            val texts = row.map { clean(it.text.toString()) }
            val nonBlank = texts.count { it.isNotEmpty() }
            if (nonBlank == 0) return
            if (nonBlank == 1) {
                val header = parseDayHeader(texts.first { it.isNotEmpty() }, today)
                if (header != null) { day = header.first; if (header.second) days++; return }
            }
            if (row.filter { it.text.isNotBlank() }.all { it.header }) return // шапка столбцов
            val d = day ?: return
            val lesson = lessonOf(row, texts) ?: return
            lessonRows++
            val (subjectName, homework) = lesson
            if (isEmptyHomework(homework)) return
            val (page, number) = HomeworkRefs.extract(homework)
            drafts += DiaryDraft(d.toString(), SubjectNames.match(subjectName), subjectName, homework, page, number)
        }

        var last = 0
        for (m in TAG.findAll(src)) {
            val text = src.substring(last, m.range.first)
            last = m.range.last + 1
            if (text.isNotEmpty()) {
                val c = cell
                if (c != null) c.text.append(text) else if (cells == null) outside.append(text)
            }
            val closing = m.groupValues[1] == "/"
            val tag = m.groupValues[2].lowercase()
            val attrs = m.groupValues[3]
            val c0 = cell
            when {
                tag == "tr" && !closing -> { flushOutside(); finishRow(); cells = mutableListOf() }
                tag == "tr" -> finishRow()
                (tag == "td" || tag == "th") && !closing -> {
                    if (cells != null) {
                        cell = Cell(tag == "th", StringBuilder(), StringBuilder(classOf(attrs))).also { cells!!.add(it) }
                    }
                }
                tag == "td" || tag == "th" -> cell = null
                tag == "table" -> { finishRow(); flushOutside() }
                c0 != null -> { // внутри ячейки: классы вложенных тегов и пробел на границе блоков
                    if (!closing) c0.classes.append(' ').append(classOf(attrs))
                    c0.text.append(' ')
                }
                cells == null && tag in INLINE -> Unit
                cells == null -> flushOutside()
                else -> Unit
            }
        }
        if (last < src.length && cell == null && cells == null) outside.append(src.substring(last))
        finishRow()
        flushOutside()

        if (days == 0 || lessonRows == 0) return null
        return drafts.toList()
    }

    private class Cell(val header: Boolean, val text: StringBuilder, val classes: StringBuilder)

    private val TAG = Regex("(?s)<(/?)([a-zA-Z][a-zA-Z0-9]*)([^>]*)>")
    private val CLASS_ATTR = Regex("(?is)\\bclass\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")
    private val INLINE = setOf("span", "b", "i", "strong", "em", "a", "font", "u", "small", "sup", "sub", "label", "br")

    private val SUBJECT_CLASS = Regex("(?i)subject|predmet|discipline|lesson[-_]?name")
    private val HOMEWORK_CLASS = Regex("(?i)home[-_]?work|home[-_]?task|task|zadan|domashn|(^|[\\s_-])(ht|dz)([\\s_-]|$)")

    private fun classOf(attrs: String): String =
        CLASS_ATTR.find(attrs)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } } ?: ""

    private fun lessonOf(row: List<Cell>, texts: List<String>): Pair<String, String>? {
        val si = row.indexOfFirst { SUBJECT_CLASS.containsMatchIn(it.classes) }
        val hi = row.indexOfFirst { HOMEWORK_CLASS.containsMatchIn(it.classes) }
        val subjectIdx: Int
        val homework: String
        if (si >= 0 && hi >= 0 && si != hi) {
            subjectIdx = si; homework = texts[hi]
        } else {
            var i = 0
            while (i < texts.size && (texts[i].isEmpty() || isNumberOrTime(texts[i]))) i++
            if (i >= texts.size) return null
            subjectIdx = i
            homework = texts.getOrElse(i + 1) { "" }
        }
        val subject = texts[subjectIdx].replace(Regex("^\\d{1,2}[.)]?\\s+"), "").trim()
        if (subject.length > 60 || subject.none { it.isLetter() }) return null
        return subject to homework
    }

    private fun isNumberOrTime(s: String) =
        s.matches(Regex("\\d{1,2}[.)]?")) || s.matches(Regex("\\d{1,2}[:.]\\d{2}\\s*[-–—]\\s*\\d{1,2}[:.]\\d{2}"))

    private fun isEmptyHomework(s: String): Boolean {
        val t = s.lowercase().trim { !it.isLetterOrDigit() }
        return t.isEmpty() || t in setOf("нет", "не задано", "не задана", "няма", "не задана")
    }

    /** Текст без тегов-мусора: сущности раскрыты, пробелы схлопнуты. */
    private fun clean(s: String): String = decode(s.replace(Regex("(?s)<[^>]*>"), " "))
        .replace('\u00A0', ' ').replace(Regex("\\s+"), " ").trim()

    private fun decode(s: String): String {
        if ('&' !in s) return s
        return Regex("&(#x[0-9a-fA-F]+|#\\d+|[a-zA-Z]+);").replace(s) { m ->
            val g = m.groupValues[1]
            when {
                g.startsWith("#x") -> g.drop(2).toIntOrNull(16)?.let { String(Character.toChars(it)) }
                g.startsWith("#") -> g.drop(1).toIntOrNull()?.let { String(Character.toChars(it)) }
                else -> when (g) {
                    "nbsp" -> " "; "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
                    "laquo" -> "«"; "raquo" -> "»"; "ndash" -> "–"; "mdash" -> "—"; "hellip" -> "…"; "numero" -> "№"
                    else -> null
                }
            } ?: m.value
        }
    }

    // --- заголовок дня ---

    private const val WEEKDAYS = "понедельник|вторник|сред[аы]|четверг|пятниц[аы]|суббот[аы]|воскресень[ея]|" +
        "панядзелак|аўторак|серада|чацвер|пятніца|субота|нядзеля"
    private val MONTHS = mapOf(
        "января" to 1, "февраля" to 2, "марта" to 3, "апреля" to 4, "мая" to 5, "июня" to 6,
        "июля" to 7, "августа" to 8, "сентября" to 9, "октября" to 10, "ноября" to 11, "декабря" to 12,
        "студзеня" to 1, "лютага" to 2, "сакавіка" to 3, "красавіка" to 4, "чэрвеня" to 6,
        "ліпеня" to 7, "жніўня" to 8, "верасня" to 9, "кастрычніка" to 10, "лістапада" to 11, "снежня" to 12,
    )
    private val TEXT_DATE = Regex(
        "(?iu)^(?:(?:$WEEKDAYS)\\W{0,4})?(\\d{1,2})\\s+(${MONTHS.keys.joinToString("|")})\\W*(?:(?:$WEEKDAYS)\\W*)?$",
    )
    private val NUM_DATE = Regex("(?iu)^(?:$WEEKDAYS|пн|вт|ср|чт|пт|сб|вс|пн|аў|чц|пт)\\W{0,4}(\\d{1,2})[./](\\d{1,2})(?:[./]\\d{2,4})?\\W*$")

    /** (дата, это заголовок дня); null — не заголовок. */
    private fun parseDayHeader(text: String, today: LocalDate): Pair<LocalDate?, Boolean>? {
        if (text.isEmpty() || text.length > 60) return null
        val (dd, mm) = TEXT_DATE.find(text)?.let { it.groupValues[1].toInt() to MONTHS.getValue(it.groupValues[2].lowercase()) }
            ?: NUM_DATE.find(text)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }
            ?: return null
        val date = nearest(dd, mm, today)
        return date to (date != null)
    }

    /** Год — ближайший к сегодняшнему дню из «прошлый, этот, следующий»: переход через Новый год. */
    private fun nearest(day: Int, month: Int, today: LocalDate): LocalDate? =
        (today.year - 1..today.year + 1).mapNotNull { y -> runCatching { LocalDate.of(y, month, day) }.getOrNull() }
            .minByOrNull { abs(ChronoUnit.DAYS.between(today, it)) }
}
