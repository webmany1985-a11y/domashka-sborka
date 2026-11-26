package by.semya.domashka.core.eschools

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Разделы e-schools, которых не было в приложении (пожелание пользователя 29.10.2026: «все те разделы, которых
 * у нас нет, но они есть в е-скул, перенеси»): итоговые (четвертные и годовые) отметки, предметы с учителями и
 * подгруппами, дополнительное образование (объединения по интересам, дневник ОпИ), питание, задолженность.
 *
 * Адреса берутся из кода сайта ([EschoolsSiteScan]), номера школы, класса и ученика — из загрузки недели; ответы
 * хранятся как есть (файл ученика на телефоне) и показываются [JsonRows]. Формат непустых ответов питания,
 * кружков и задолженности неизвестен (у учеников семьи на 29.10.2026 они пустые), поэтому показ — общий,
 * по полям ответа, а не по догадке о формате.
 */
object EschoolsSections {
    enum class Kind(val title: String) {
        FINAL("Итоговые отметки"),
        SUBJECTS("Предметы и учителя"),
        SUPPLEMENTARY("Доп. образование"),
        MEALS("Питание"),
        PAYMENTS("Задолженность"),
    }

    @Serializable
    data class Part(val kind: Kind, val path: String, val body: String)

    @Serializable
    data class Saved(val at: Long, val parts: List<Part>)

    private val json = Json { ignoreUnknownKeys = true }
    fun encode(s: Saved): String = json.encodeToString(Saved.serializer(), s)
    fun decode(text: String?): Saved? = runCatching { json.decodeFromString(Saved.serializer(), text ?: return null) }.getOrNull()

    /** К какому разделу относится адрес из кода сайта; null — не нужен. */
    fun kindOf(path: String): Kind? {
        val p = path.lowercase()
        if (NEVER.any { p.contains(it) } || p.contains("/page") || p.contains("dt_update")) return null
        return when {
            // «Задолженность» на сайте — счета (billing) питания, доп. образования и библиотеки
            p.contains("billing") || p.contains("debt") -> Kind.PAYMENTS
            p.contains("meal") || p.contains("nutrition") || p.contains("food") -> Kind.MEALS
            p.contains("payments") -> Kind.PAYMENTS
            p.contains("supplementary") || p.contains("section") || p.contains("interest") || p.contains("additional_education") -> Kind.SUPPLEMENTARY
            p.contains("final") -> Kind.FINAL
            p.contains("/students/") && p.trimEnd('/').endsWith("/subjects") -> Kind.SUBJECTS
            else -> null
        }
    }

    /** Адреса для запроса: пути раздела из кода сайта с подставленными номерами ученика. */
    fun urls(paths: Collection<String>, ids: EschoolsSiteScan.Ids, max: Int = 60): List<Pair<Kind, String>> =
        paths.mapNotNull { p -> kindOf(p)?.let { k -> EschoolsSiteScan.fillAll(p, ids).map { k to it } } }
            .flatten().distinctBy { it.second }.take(max)

    /** Ответ стоит показывать: JSON и не пустой (`[]`, `{}`, пустые списки внутри). */
    fun meaningful(body: String): Boolean {
        val e = runCatching { Json.parseToJsonElement(body) }.getOrNull() ?: return false
        return JsonRows.rows(e).any { it.value != null }
    }

    private val NEVER = listOf("auth", "login", "logout", "password", "delete", "remove", "create", "update", "upload", "send", "admin/")

    /** Предмет ученика из `…/students/{id}/classes/{id}/subjects` (сверено с ответом 29.10.2026). */
    data class Subject(val id: String, val title: String, val teacher: String?, val group: String?, val level: String?)

    fun subjects(body: String?): List<Subject> = runCatching {
        (Json.parseToJsonElement(body ?: return emptyList()) as JsonArray).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val title = s(o["subject_title"]) ?: return@mapNotNull null
            Subject(s(o["id"]).orEmpty(), title, s(o["teacher"]), s(o["group_name"]), s(o["level_of_study"]))
        }
    }.getOrDefault(emptyList())

    /** Строка итоговых: предмет и отметки по периодам ([PERIODS] → отметка). */
    data class FinalRow(val subject: String, val marks: Map<String, String>)

    val PERIODS = listOf("FIRST_QUARTER", "SECOND_QUARTER", "THIRD_QUARTER", "FOURTH_QUARTER", "YEAR")
    val PERIOD_SHORT = mapOf("FIRST_QUARTER" to "I", "SECOND_QUARTER" to "II", "THIRD_QUARTER" to "III", "FOURTH_QUARTER" to "IV", "YEAR" to "Год")

    /**
     * Итоговые (`…/final/whole`, сверено 29.10.2026): `{"marks":{"<subject_id>":{"FIRST_QUARTER":{mark,…}}}}`;
     * название предмета — по `id` из списка предметов. Подгруппы одного предмета сливаются. Все предметы ученика —
     * и без отметок (пустые клетки), по алфавиту.
     */
    fun finalRows(finalBody: String?, subjectsBody: String?): List<FinalRow> {
        val subjects = subjects(subjectsBody)
        val title = subjects.associate { it.id to it.title }
        val marks = LinkedHashMap<String, MutableMap<String, String>>()
        runCatching {
            val o = (Json.parseToJsonElement(finalBody ?: "{}") as JsonObject)["marks"] as? JsonObject
            o?.forEach { (subjectId, periods) ->
                val name = title[subjectId] ?: return@forEach
                (periods as? JsonObject)?.forEach { (period, v) ->
                    val m = (v as? JsonObject)?.let { s(it["mark"]) } ?: return@forEach
                    marks.getOrPut(name) { LinkedHashMap() }[period] = m
                }
            }
        }
        val names = (subjects.map { it.title } + marks.keys).distinct().sortedBy { it.lowercase() }
        return names.map { FinalRow(it, marks[it].orEmpty()) }
    }

    private fun s(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.trim()?.ifEmpty { null }
}

/**
 * Ответ сайта — строками для экрана: «Предмет: Математика», «Отметка: 9», вложенные списки с отступом.
 * Служебные поля (идентификаторы, uuid, даты изменения) не показываются; известные поля — по-русски.
 */
object JsonRows {
    data class Row(val depth: Int, val label: String, val value: String?)

    fun rows(body: String): List<Row> = runCatching { rows(Json.parseToJsonElement(body)) }.getOrDefault(emptyList())

    fun rows(e: JsonElement, depth: Int = 0, label: String = ""): List<Row> = when (e) {
        is JsonObject -> {
            val head = title(e)
            val out = ArrayList<Row>()
            if (head != null) out += Row(depth, head, null)
            for ((k, v) in e) {
                if (skip(k) || (head != null && k in TITLE_KEYS)) continue
                val name = if (UUID.matches(k)) "" else LABELS[k.lowercase()] ?: ENUMS[k] ?: human(k)
                when (v) {
                    is JsonPrimitive -> value(v)?.let { out += Row(depth + if (head != null) 1 else 0, name, it) }
                    else -> {
                        val inner = rows(v, depth + (if (name.isEmpty()) 0 else 1) + if (head != null) 1 else 0, name)
                        if (inner.isNotEmpty()) { if (name.isNotEmpty()) out += Row(depth + if (head != null) 1 else 0, name, null); out += inner }
                    }
                }
            }
            out
        }
        is JsonArray -> e.flatMap { rows(it, depth, label) }
        is JsonPrimitive -> value(e)?.let { listOf(Row(depth, label, it)) }.orEmpty()
    }

    private fun title(o: JsonObject): String? = TITLE_KEYS.firstNotNullOfOrNull { k -> (o[k] as? JsonPrimitive)?.let(::value) }

    private fun value(p: JsonPrimitive): String? {
        if (p is JsonNull) return null
        val s = p.content.trim()
        if (s.isEmpty() || s == "null") return null
        if (!p.isString) return when (s) { "true" -> "да"; "false" -> "нет"; else -> s }
        if (UUID.matches(s)) return null
        // Дата «2026-10-29» или «2026-10-29T…» → «29.10.2026»
        DATE.find(s)?.takeIf { it.range.first == 0 }?.let { m -> return "${m.groupValues[3]}.${m.groupValues[2]}.${m.groupValues[1]}" }
        return ENUMS[s] ?: s
    }

    private fun skip(k: String): Boolean {
        val l = k.lowercase()
        return l == "id" || l.endsWith("_id") || l.endsWith("uuid") || l.startsWith("dt_") || l in HIDDEN
    }

    private fun human(k: String) = k.replace('_', ' ').replaceFirstChar { it.uppercase() }

    private val TITLE_KEYS = listOf("subject_title", "subject", "title", "name", "section_title", "meal_type", "period_title")
    private val HIDDEN = setOf("link", "url", "href", "token", "author", "created_by", "updated_by", "sort", "order", "position", "color", "icon")
    private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val DATE = Regex("""(\d{4})-(\d{2})-(\d{2})""")
    private val LABELS = mapOf(
        "mark" to "Отметка", "marks" to "Отметки", "final_mark" to "Итоговая", "average" to "Средний балл", "avg" to "Средний балл",
        "teacher" to "Учитель", "teachers" to "Учителя", "subgroup" to "Подгруппа", "subgroups" to "Подгруппы", "group" to "Группа",
        "level" to "Уровень", "period" to "Период", "periods" to "Периоды", "quarter" to "Четверть", "year" to "Год",
        "date" to "Дата", "start_date" to "Начало", "end_date" to "Окончание", "start_time" to "Начало", "end_time" to "Окончание",
        "sum" to "Сумма", "amount" to "Сумма", "debt" to "Задолженность", "paid" to "Оплачено", "price" to "Цена", "balance" to "Остаток",
        "comment" to "Комментарий", "description" to "Описание", "room" to "Кабинет", "schedule" to "Расписание", "lessons" to "Занятия",
        "absence" to "Пропуски", "absences" to "Пропуски", "dishes" to "Блюда", "menu" to "Меню", "meal_type" to "Питание",
        "kind" to "Вид", "type" to "Тип", "status" to "Состояние", "hours" to "Часов", "count" to "Количество",
        "group_name" to "Подгруппа", "level_of_study" to "Уровень", "partition_type" to "Деление", "summary" to "Итог",
    )
    private val ENUMS = mapOf(
        "FIRST_QUARTER" to "1-я четверть", "SECOND_QUARTER" to "2-я четверть", "THIRD_QUARTER" to "3-я четверть",
        "FOURTH_QUARTER" to "4-я четверть", "YEAR" to "Год", "FIRST_HALF_YEAR" to "1-е полугодие", "SECOND_HALF_YEAR" to "2-е полугодие",
        "BASIC" to "Базовый", "ADVANCED" to "Повышенный", "SINGLE" to "отметка", "CLASS" to "весь класс", "GROUP" to "подгруппа",
        "SUBJECT" to "предмет",
    )
}
