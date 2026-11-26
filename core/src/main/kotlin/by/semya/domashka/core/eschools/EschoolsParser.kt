package by.semya.domashka.core.eschools

import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.HomeworkRefs
import by.semya.domashka.core.diary.SubjectNames
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Разбор JSON-ответов diary.e-schools.by — по дереву, а не по классам: неизвестные поля пропускаются,
 * число в кавычках и строка-число читаются одинаково, лишний уровень вложенности не роняет разбор.
 * Поля — по открытому клиенту (client.ts); живых ответов из облака не получить (нет соединения),
 * поэтому каждая функция при непонятном ответе бросает PARSE с телом — для журнала и подстройки.
 *
 * Каркас (arhitektura): минимальный разбор уроков недели и служебных ответов; dannye дополняет его
 * по образцам живых ответов, не меняя сигнатур.
 */
object EschoolsParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Часовой пояс школы: метки недель сравниваются с полднем дня по Минску. */
    val ZONE: ZoneId = ZoneId.of("Europe/Minsk")

    /** Неделя учебного года: [uuid] и границы в мс от эпохи. */
    data class Week(val uuid: String, val startMs: Long, val endMs: Long)

    /** Профиль из `/api/v1/admin/auth/me`. */
    data class Me(val profileId: String, val schoolId: String, val fullName: String?)

    /** `auth_token` из ответа входа. */
    fun authToken(body: String): String =
        str(obj(body)["auth_token"]) ?: throw parse("Сервер не выдал токен входа", body)

    /** `/api/v1/admin/auth/data_for_login/{uuid}` → profile_id и id первой школы. */
    fun loginData(body: String): Pair<String, String> {
        val o = obj(body)
        val profile = str(o["profile_id"])
        val school = (o["schools"] as? JsonArray)?.firstOrNull()?.let { str((it as? JsonObject)?.get("id")) }
        if (profile == null || school == null) {
            throw EschoolsException(EschoolsException.Kind.NOT_LINKED, "Аккаунт не привязан к школе", rawBody = body)
        }
        return profile to school
    }

    /** Профиль родителя (`person_kind`/`roles` = PARENT) — без списка детей ученика из него не выбрать. */
    fun isParent(body: String): Boolean {
        val o = obj(body)
        if (str(o["person_kind"]).equals("PARENT", ignoreCase = true)) return true
        return (o["roles"] as? JsonArray)?.any { str(it).equals("PARENT", ignoreCase = true) } == true
    }

    /** Имя ребёнка для сообщения: из ФИО «Фамилия Имя Отчество» — второе слово, иначе всё ФИО. */
    fun firstName(fullName: String?): String? {
        val w = fullName.orEmpty().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            w.isEmpty() -> null
            w.size >= 2 -> w[1]
            else -> w[0]
        }
    }

    fun me(body: String): Me {
        val o = obj(body)
        val profile = str(o["profile_id"]) ?: throw parse("Не разобран профиль ученика", body)
        val school = str(o["school_id"]) ?: throw EschoolsException(EschoolsException.Kind.NOT_LINKED, "Аккаунт не привязан к школе", rawBody = body)
        val name = str(o["full_name"]) ?: listOfNotNull(str(o["last_name"]), str(o["first_name"])).joinToString(" ").ifBlank { null }
        return Me(profile, school, name)
    }

    /**
     * Дети из профиля родителя. Живой ответ `/admin/auth/me` для родителя (журнал с телефона 21.10.2026):
     * `"person_kind":"PARENT"`, дети — в `students_for_parent` [{profile_id, full_name, school_id}].
     * Прочие названия (`children` / `students` / `pupils` / `kids`) оставлены на случай другой версии сервиса.
     * null — списка нет (профиль ученика); пустой список тоже null.
     * Школа ребёнка — его `school_id`, иначе школа профиля.
     */
    private val CHILD_KEYS = listOf("students_for_parent", "children", "students", "pupils", "kids")

    fun children(body: String): List<Me>? {
        val o = obj(body)
        val list = CHILD_KEYS.firstNotNullOfOrNull { o[it] as? JsonArray }
        if (list.isNullOrEmpty()) return null
        return list.mapNotNull { e ->
            val c = e as? JsonObject ?: return@mapNotNull null
            val id = str(c["profile_id"]) ?: str(c["student_id"]) ?: str(c["id"]) ?: str(c["uuid"]) ?: return@mapNotNull null
            val school = str(c["school_id"]) ?: str(o["school_id"]) ?: return@mapNotNull null
            val name = str(c["full_name"]) ?: listOfNotNull(str(c["last_name"]), str(c["first_name"]), str(c["middle_name"]))
                .joinToString(" ").ifBlank { null }
            Me(id, school, name)
        }.ifEmpty { null } // элементы есть, но ни один не разобрался — пусть решает вызывающий (сбой разбора)
    }

    /**
     * Ребёнок с именем ученика приложения: каждое слово имени («Иван») есть среди слов ФИО без учёта
     * регистра и ё/е. Ровно один такой — он; иначе null. Имя пустое — подходит единственный ребёнок.
     */
    /** Список детей есть и пуст (у элементов, которые не разобрались, список не считается пустым). */
    fun hasEmptyChildrenList(body: String): Boolean {
        val o = obj(body)
        val list = CHILD_KEYS.firstNotNullOfOrNull { o[it] as? JsonArray } ?: return false
        return list.isEmpty()
    }

    /** Ребёнок подходит под имя ученика приложения (правило [pickChild]). */
    fun matches(child: Me, pupilName: String): Boolean = words(child.fullName.orEmpty()).containsAll(words(pupilName))

    fun pickChild(children: List<Me>, pupilName: String?): Me? {
        val want = words(pupilName.orEmpty())
        if (want.isEmpty()) return children.singleOrNull()
        return children.filter { c -> words(c.fullName.orEmpty()).containsAll(want) }.singleOrNull()
    }

    private fun words(s: String): Set<String> =
        s.lowercase().replace('ё', 'е').split(Regex("[^\\p{L}]+")).filter { it.length >= 2 }.toSet()

    /** Класс первого в списке: `class_number`, иначе `level` + `label`; null — сервер не дал. */
    fun className(body: String): String? {
        val c = arr(body).firstOrNull() as? JsonObject ?: return null
        str(c["class_number"])?.trim()?.ifEmpty { null }?.let { return it }
        val level = str(c["level"])?.trim().orEmpty()
        val label = str(c["label"])?.trim().orEmpty()
        return (level + label).ifEmpty { null }
    }

    /** uuid текущего класса (первый в списке). */
    fun classId(body: String): String =
        (arr(body).firstOrNull() as? JsonObject)?.let { str(it["uuid"]) }
            ?: throw EschoolsException(EschoolsException.Kind.NOT_LINKED, "У ученика не найден класс", rawBody = body)

    fun weeks(body: String): List<Week> = arr(body).mapNotNull { e ->
        val o = e as? JsonObject ?: return@mapNotNull null
        val uuid = str(o["uuid"]) ?: return@mapNotNull null
        val start = str(o["start_ts"])?.toLongOrNull() ?: return@mapNotNull null
        val end = str(o["end_ts"])?.toLongOrNull() ?: return@mapNotNull null
        Week(uuid, ms(start), ms(end))
    }

    /**
     * Четверти и каникулы из `/api/v1/education/diary/time_activities` (сверено с журналом с телефона 22.10.2026):
     * `[{type: QUARTER|HOLIDAYS, title: FIRST_QUARTER…, description, start_date, end_date, school_year}]`.
     * Даты — мс полуночи по Минску; `end_date` — полночь последнего дня (он входит в период).
     * null — периодов не нашлось.
     */
    fun calendar(body: String): by.semya.domashka.core.diary.SchoolYearCalendar? {
        val items = arr(body).mapNotNull { it as? JsonObject }
        fun day(e: JsonElement?): LocalDate? = str(e)?.toLongOrNull()?.let { java.time.Instant.ofEpochMilli(it).atZone(ZONE).toLocalDate() }
        fun period(o: JsonObject): Pair<Int, by.semya.domashka.core.diary.CalendarPeriod>? {
            val from = day(o["start_date"]) ?: return null
            val to = day(o["end_date"]) ?: return null
            val title = str(o["title"]).orEmpty()
            val (order, name) = PERIOD_NAMES[title] ?: (99 to title.ifEmpty { "Период" })
            return order to by.semya.domashka.core.diary.CalendarPeriod(name, from, to, str(o["description"])?.trim()?.ifEmpty { null })
        }
        val quarters = items.filter { str(it["type"]).equals("QUARTER", true) }.mapNotNull(::period).sortedBy { it.second.from }.map { it.second }
        val holidays = items.filter { str(it["type"]).equals("HOLIDAYS", true) }.mapNotNull(::period).sortedBy { it.second.from }.map { it.second }
        if (quarters.isEmpty() && holidays.isEmpty()) return null
        val year = items.firstNotNullOfOrNull { str(it["school_year"])?.take(4)?.toIntOrNull() }
            ?: by.semya.domashka.core.diary.GradeBook.schoolYearOf((quarters + holidays).first().from)
        return by.semya.domashka.core.diary.SchoolYearCalendar(
            schoolYear = year, quarters = quarters, holidays = holidays,
            notes = (quarters + holidays).mapNotNull { p -> p.note?.let { "${p.name} — $it" } },
            source = "schools.by (e-schools), раздел «Расписание четвертей и каникул»",
        )
    }

    private val PERIOD_NAMES = mapOf(
        "FIRST_QUARTER" to (1 to "1-я четверть"), "SECOND_QUARTER" to (2 to "2-я четверть"),
        "THIRD_QUARTER" to (3 to "3-я четверть"), "FOURTH_QUARTER" to (4 to "4-я четверть"),
        "AUTUMN_HOLIDAYS" to (11 to "Осенние каникулы"), "WINTER_HOLIDAYS" to (12 to "Зимние каникулы"),
        "ADDITIONAL_HOLIDAYS" to (13 to "Дополнительные каникулы"), "SPRING_HOLIDAYS" to (14 to "Весенние каникулы"),
        "SUMMER_HOLIDAYS" to (15 to "Летние каникулы"),
    )

    /**
     * Неделя, в которую входит полдень дня [dayIso] по Минску. Не нашлась — неделя дневника, в которую входит
     * любой другой день той же календарной недели (пн–вс): учебная неделя дневника может начинаться не с
     * понедельника — «01 сентября – 06 сентября» начинается со вторника (журнал с телефона 22.10.2026).
     * null — в эту календарную неделю учёбы нет (каникулы).
     */
    fun weekFor(weeks: List<Week>, dayIso: String): Week? {
        fun at(d: LocalDate): Week? {
            val noon = d.atTime(12, 0).atZone(ZONE).toInstant().toEpochMilli()
            return weeks.firstOrNull { noon in it.startMs..it.endMs }
        }
        val day = LocalDate.parse(dayIso)
        at(day)?.let { return it }
        val monday = day.with(java.time.DayOfWeek.MONDAY)
        return (0L..6L).asSequence().map { monday.plusDays(it) }.filter { it != day }.firstNotNullOfOrNull(::at)
    }

    /**
     * Уроки недели: массив дней `{date, day_of_week, slots:[{lesson_uuid, number, start_time,
     * subject_title, homework, topic, lesson_mark:{mark}}]}`. Слот без предмета пропускается.
     * День без понятной даты — PARSE (иначе уроки легли бы не на тот день).
     */
    fun lessons(body: String): List<EschoolsLesson> = arr(body).flatMap { d ->
        val day = d as? JsonObject ?: return@flatMap emptyList()
        val date = isoDate(str(day["date"])) ?: throw parse("Не разобран день в дневнике", body)
        (day["slots"] as? JsonArray).orEmpty().mapNotNull { s ->
            val slot = s as? JsonObject ?: return@mapNotNull null
            val title = str(slot["subject_title"])?.trim()?.ifEmpty { null } ?: return@mapNotNull null
            EschoolsLesson(
                date = date,
                number = str(slot["number"])?.toIntOrNull(),
                startTime = str(slot["start_time"])?.let(::hhmm),
                subjectTitle = title,
                homework = str(slot["homework"])?.trim()?.ifEmpty { null },
                mark = ((slot["lesson_mark"] as? JsonObject)?.get("mark"))?.let(::str)?.trim()?.ifEmpty { null },
                topic = str(slot["topic"])?.trim()?.ifEmpty { null },
                lessonId = str(slot["lesson_uuid"]),
                teacherId = str(slot["teacher_id"]),
                message = str(slot["message"])?.trim()?.ifEmpty { null },
                markComment = ((slot["lesson_mark"] as? JsonObject)?.get("comment"))?.let(::str)?.trim()?.ifEmpty { null },
                hasAttachments = str(slot["has_attachments_or_links"]) == "true",
                templateId = str(slot["lesson_template_id"]),
                substitution = substitution(slot["substitution"]),
            )
        }
    }

    /**
     * Замена урока: во всех записанных ответах `substitution: null` (29.10.2026), форма заполненного неизвестна.
     * Объект — берётся, что в нём понятно (предмет, учитель, примечание); строка — она сама; иначе просто «замена».
     */
    private fun substitution(e: JsonElement?): String? {
        if (e == null || e is kotlinx.serialization.json.JsonNull) return null
        if (e is JsonPrimitive) return e.contentOrNull?.trim()?.ifEmpty { null }?.let { if (it == "false") null else "замена" }
        val o = e as? JsonObject ?: return "замена"
        val parts = listOf("subject_title", "subject", "teacher", "teacher_name", "summary", "comment")
            .mapNotNull { k -> (o[k] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } }
        return if (parts.isEmpty()) "замена" else "замена: " + parts.distinct().joinToString(", ")
    }

    /**
     * Уроки → черновики дневника. Предмет — [SubjectNames.match], название — как в дневнике; страница и
     * номер — [HomeworkRefs]. Урок без задания даёт черновик с пустым текстом: строка урока (№, время,
     * отметка) для сетки недели — как его сохранять, решает слияние (см. README, раздел об устройстве).
     */
    /**
     * Учителя из предметов ученика: `[{subject_title, teacher_id, teacher, group_name}]` (живой ответ 28.10.2026).
     * Не разобралось — пусто: учитель в дневнике не обязателен.
     */
    fun teachers(body: String): Map<String, String> = runCatching {
        arr(body).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = str(o["teacher_id"]) ?: return@mapNotNull null
            val name = str(o["teacher"])?.trim()?.ifEmpty { null } ?: return@mapNotNull null
            id to name
        }.toMap()
    }.getOrDefault(emptyMap())

    /**
     * Файлы и ссылки урока: `{"attachments":[{name,size,link,author}],"links":[…]}` (живой ответ 28.10.2026).
     * Ссылки (`links`) — образца нет: берутся `link`/`url`/`href` и `name`/`title`.
     */
    fun attachments(body: String): List<EschoolsAttachment> {
        val o = obj(body)
        fun list(key: String, isLink: Boolean) = (o[key] as? JsonArray).orEmpty().mapNotNull { e ->
            val a = e as? JsonObject ?: return@mapNotNull null
            val link = str(a["link"]) ?: str(a["url"]) ?: str(a["href"]) ?: return@mapNotNull null
            val name = (str(a["name"]) ?: str(a["title"]))?.trim()?.ifEmpty { null } ?: link
            EschoolsAttachment(name, str(a["size"])?.toLongOrNull(), link, isLink)
        }
        return list("attachments", false) + list("links", true)
    }

    /**
     * Кабинеты школы: `[{uuid, audience_number, hull, audience_name, summary}]` (`institution/schools/{id}/premises`,
     * живой ответ 28.10.2026) → uuid → «каб. 101, корпус Г». Не разобралось — пусто.
     */
    fun rooms(body: String): Map<String, String> = runCatching {
        arr(body).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = str(o["uuid"]) ?: return@mapNotNull null
            val num = str(o["audience_number"])?.trim()?.ifEmpty { null } ?: return@mapNotNull null
            val hull = str(o["hull"])?.trim()?.ifEmpty { null }
            id to ("каб. $num" + (hull?.let { ", корпус $it" } ?: ""))
        }.toMap()
    }.getOrDefault(emptyMap())

    /**
     * Расписание класса (`classes/{id}/timetables/whole`, живой ответ 28.10.2026): `[{period: FIRST_HALF_YEAR…,
     * days_of_week:[{day_of_week, timetable_slots:[{time_of_bells:{number,start_time,end_time},
     * slots:[{number, room_id, lesson_template_id, summary}]}]}]}]`. Берётся полугодие дня [dayIso]
     * (сентябрь–декабрь — первое), нет такого — первое. Кабинет — по [rooms]. Не разобралось — пусто.
     */
    fun timetable(body: String, dayIso: String, rooms: Map<String, String>): EschoolsTimetable = runCatching {
        val all = arr(body).mapNotNull { it as? JsonObject }
        val month = LocalDate.parse(dayIso).monthValue
        val want = if (month >= 9) "FIRST_HALF_YEAR" else "SECOND_HALF_YEAR"
        val t = all.firstOrNull { str(it["period"]) == want } ?: all.firstOrNull() ?: return@runCatching EschoolsTimetable()
        val byTemplate = HashMap<String, EschoolsSlot>()
        val byDayNumber = HashMap<Pair<Int, Int>, EschoolsSlot>()
        for (d in (t["days_of_week"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }) {
            val dow = str(d["day_of_week"])?.toIntOrNull() ?: continue
            for (ts in (d["timetable_slots"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }) {
                val bell = ts["time_of_bells"] as? JsonObject
                val end = str(bell?.get("end_time"))?.let(::hhmm)
                val num = str(bell?.get("number"))?.toIntOrNull()
                val slots = (ts["slots"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                for (s in slots) {
                    val room = str(s["room_id"])?.let { rooms[it] }
                    val slot = EschoolsSlot(end, room)
                    // Шаблон урока один на предмет на всю неделю (16.11.2026: конец брался из чужого дня) —
                    // ключ только вместе с днём и номером урока
                    if (num != null) str(s["lesson_template_id"])?.let { byTemplate[templateKey(dow, num, it)] = slot }
                }
                // По (день, №) — кабинет только если он у всех подгрупп один
                if (num != null) {
                    val roomsHere = slots.mapNotNull { s -> str(s["room_id"])?.let { rooms[it] } }.distinct()
                    byDayNumber[dow to num] = EschoolsSlot(end, roomsHere.singleOrNull())
                }
            }
        }
        EschoolsTimetable(byTemplate, byDayNumber)
    }.getOrDefault(EschoolsTimetable())

    fun toDrafts(
        lessons: List<EschoolsLesson>,
        teachers: Map<String, String> = emptyMap(),
        timetable: EschoolsTimetable = EschoolsTimetable(),
    ): List<DiaryDraft> = lessons.map { l ->
        val text = l.homework.orEmpty()
        val (page, number) = if (text.isBlank()) null to null else HomeworkRefs.extract(text)
        DiaryDraft(
            date = l.date, subject = SubjectNames.match(l.subjectTitle), subjectName = l.subjectTitle,
            text = text, page = page, number = number,
            lessonNumber = l.number, startTime = l.startTime, mark = l.mark,
            topic = l.topic, teacherMessage = l.message, markComment = l.markComment,
            teacher = l.teacherId?.let { teachers[it] }, lessonId = l.lessonId, hasAttachments = l.hasAttachments,
            endTime = slotOf(l, timetable)?.endTime?.takeIf { endAfterStart(l.startTime, it) }, room = slotOf(l, timetable)?.room,
            substitution = l.substitution,
        )
    }

    private fun slotOf(l: EschoolsLesson, t: EschoolsTimetable): EschoolsSlot? {
        val dow = runCatching { LocalDate.parse(l.date).dayOfWeek.value }.getOrNull() ?: return null
        val num = l.number ?: return null
        l.templateId?.let { id -> t.byTemplate[templateKey(dow, num, id)]?.let { return it } }
        return t.byDayNumber[dow to num]
    }

    private fun templateKey(dow: Int, num: Int, templateId: String) = "$dow|$num|$templateId"

    /** Конец не позже начала — заведомо чужое время, лучше без конца (тогда начало + 45 мин). */
    private fun endAfterStart(start: String?, end: String): Boolean {
        val s = start?.let { runCatching { java.time.LocalTime.parse(it) }.getOrNull() } ?: return true
        val e = runCatching { java.time.LocalTime.parse(end) }.getOrNull() ?: return false
        return e.isAfter(s)
    }

    // --- дерево ---

    private fun tree(body: String): JsonElement = try {
        json.parseToJsonElement(body)
    } catch (e: SerializationException) {
        throw parse("Ответ дневника не разобран", body, e)
    } catch (e: IllegalArgumentException) {
        throw parse("Ответ дневника не разобран", body, e)
    }

    private fun obj(body: String): JsonObject = tree(body) as? JsonObject ?: throw parse("Ответ дневника не разобран", body)

    /** Массив; также `{"results":[…]}` / `{"data":[…]}` — частая обёртка. */
    private fun arr(body: String): JsonArray = when (val t = tree(body)) {
        is JsonArray -> t
        is JsonObject -> listOf("results", "data", "items").firstNotNullOfOrNull { t[it] as? JsonArray }
            ?: throw parse("Ответ дневника не разобран", body)
        else -> throw parse("Ответ дневника не разобран", body)
    }

    /** Строка из примитива (число — тоже строкой); объект, массив, null — null. */
    private fun str(e: JsonElement?): String? = when (e) {
        null, JsonNull -> null
        is JsonPrimitive -> e.contentOrNull
        else -> null
    }

    /** Метки бывают в секундах и в мс: меньше 10^11 — секунды. */
    private fun ms(v: Long): Long = if (v < 100_000_000_000L) v * 1000 else v

    /** «2026-10-20», «2026-10-20T00:00:00+03:00» → «2026-10-20»; метка времени — по Минску. */
    private fun isoDate(s: String?): String? {
        if (s == null) return null
        Regex("^(\\d{4}-\\d{2}-\\d{2})").find(s)?.let { return it.groupValues[1] }
        return s.toLongOrNull()?.let { Instant.ofEpochMilli(ms(it)).atZone(ZONE).toLocalDate().toString() }
    }

    /** «8:30:00» → «08:30». */
    private fun hhmm(s: String): String? {
        val m = Regex("^(\\d{1,2}):(\\d{2})").find(s.trim()) ?: return null
        return m.groupValues[1].padStart(2, '0') + ":" + m.groupValues[2]
    }

    private fun parse(message: String, body: String, cause: Throwable? = null) =
        EschoolsException(EschoolsException.Kind.PARSE, message, cause, rawBody = body)
}
