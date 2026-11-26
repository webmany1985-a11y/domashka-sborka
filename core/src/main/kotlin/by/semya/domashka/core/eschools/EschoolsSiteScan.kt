package by.semya.domashka.core.eschools

/**
 * Адреса разделов дневника из кода самого сайта diary.e-schools.by (задача 2026-10-22-domashka-ocenki).
 * В окне сайта на телефоне разделы «Расписание» не открылись (журнал 22.10.2026), и адреса звонков,
 * расписания уроков и предметов с преподавателями не попали в запись. Сайт — одностраничное приложение:
 * все адреса его программного интерфейса записаны строками в его скриптах. Скрипты скачиваются, строки,
 * похожие на адреса интерфейса, выбираются, а адреса с номерами школы, класса и ученика — подставляются
 * из адресов, которые сайт уже запрашивал, и повторяются с токеном ученика.
 */
object EschoolsSiteScan {
    const val SITE = "https://diary.e-schools.by/"
    const val API = "https://diary.e-schools.by/api/v1"

    /** Скрипты страницы: `<script src>` и `<link rel="modulepreload" href>` того же сайта. */
    fun scripts(html: String, base: String = SITE): List<String> {
        val src = Regex("""<script[^>]*\ssrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE).findAll(html).map { it.groupValues[1] }
        val pre = Regex("""<link[^>]*\shref\s*=\s*["']([^"']+\.js)["']""", RegexOption.IGNORE_CASE).findAll(html).map { it.groupValues[1] }
        return (src + pre).mapNotNull { absolute(base, it) }.filter(::sameSite).distinct().toList()
    }

    /** Части скрипта, подгружаемые при переходе в раздел: строки `….js` внутри скрипта. */
    fun chunks(js: String, scriptUrl: String): List<String> =
        Regex("""["'`]((?:\./|/|assets/|static/|js/)?[\w./-]*?[\w-]+\.js)["'`]""").findAll(js)
            .map { it.groupValues[1] }
            .filterNot { it.startsWith("//") || it.contains("node_modules") }
            .mapNotNull { ref ->
                // «assets/x.js» в Vite — от корня сайта, «./x.js» — от каталога скрипта
                if (ref.startsWith("./") || !ref.contains('/')) absolute(scriptUrl, ref) else absolute(SITE, ref)
            }
            .filter(::sameSite).distinct().toList()

    /**
     * Строки скрипта, похожие на адреса программного интерфейса: путь из латиницы, цифр и подстановок
     * `${…}`, со словом из перечня разделов дневника. Статические файлы отбрасываются.
     */
    fun apiPaths(js: String): List<String> {
        val literal = Regex("""(["'`])(/?[A-Za-z0-9_${'$'}\{\}().:?=&/-]{3,200})\1""")
        return literal.findAll(js).map { it.groupValues[2] }
            .filter { it.count { c -> c == '/' } >= 1 && !it.contains("//") }
            .filter { p -> HINTS.any { p.lowercase().contains(it) } }
            .filterNot { p -> STATIC.any { p.lowercase().substringBefore('?').endsWith(it) } }
            .map { normalize(it) }
            .distinct().sorted().toList()
    }

    /**
     * Номера школы, класса, ученика и недели из адресов, которые сайт уже запрашивал; уроки с файлами, учителя,
     * предметы и параллель — из ответов сайта ([fromBodies]): по ним запрашиваются файлы урока, ФИО учителя,
     * предметы (задача 2026-10-28-domashka-eschools-polnota — «нужна вся информация, которая там присутствует»).
     */
    data class Ids(
        val school: String? = null,
        val clazz: String? = null,
        val student: String? = null,
        val week: String? = null,
        val level: String? = null,
        val lessons: List<String> = emptyList(),
        val teachers: List<String> = emptyList(),
        val subjects: List<String> = emptyList(),
        val periods: List<String> = PERIODS,
    )

    fun ids(urls: Collection<String>): Ids {
        var ids = Ids()
        for (u in urls) {
            Regex("""/schools/([^/?#]+)/classes/([^/?#]+)/students/([^/?#]+)""").find(u)?.let {
                ids = ids.copy(school = ids.school ?: it.groupValues[1], clazz = ids.clazz ?: it.groupValues[2], student = ids.student ?: it.groupValues[3])
            }
            Regex("""/schools/([^/?#]+)/students/([^/?#]+)""").find(u)?.let {
                ids = ids.copy(school = ids.school ?: it.groupValues[1], student = ids.student ?: it.groupValues[2])
            }
            Regex("""[?&]week_activity_(?:uuid|id)=([^&#]+)""").find(u)?.let { ids = ids.copy(week = ids.week ?: it.groupValues[1]) }
        }
        return ids
    }

    /**
     * Уроки с файлами (`has_attachments_or_links`), учителя (`teacher_id`), предметы (`subject_id`) из ответа
     * `lessons` и параллель (`level`) из ответа `classes` — сверено с живыми ответами 28.10.2026. Не JSON — пропуск.
     */
    fun fromBodies(ids: Ids, bodies: Collection<String>): Ids {
        val lessons = LinkedHashSet(ids.lessons)
        val teachers = LinkedHashSet(ids.teachers)
        val subjects = LinkedHashSet(ids.subjects)
        var level = ids.level
        for (b in bodies) {
            val tree = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(b) }.getOrNull() ?: continue
            walk(tree) { o ->
                val lesson = str(o["lesson_uuid"])
                if (lesson != null && o["has_attachments_or_links"]?.let(::str) == "true") lessons += lesson
                str(o["teacher_id"])?.let { teachers += it }
                if (lesson != null) str(o["subject_id"])?.let { subjects += it }
                if (level == null && o.containsKey("class_number")) level = str(o["level"])
            }
        }
        return ids.copy(level = level, lessons = lessons.toList(), teachers = teachers.toList(), subjects = subjects.toList())
    }

    private fun walk(e: kotlinx.serialization.json.JsonElement, f: (kotlinx.serialization.json.JsonObject) -> Unit) {
        when (e) {
            is kotlinx.serialization.json.JsonObject -> { f(e); e.values.forEach { walk(it, f) } }
            is kotlinx.serialization.json.JsonArray -> e.forEach { walk(it, f) }
            else -> Unit
        }
    }

    private fun str(e: kotlinx.serialization.json.JsonElement?): String? =
        (e as? kotlinx.serialization.json.JsonPrimitive)?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.content

    /**
     * Все полные адреса для пути из скрипта: подстановки `${…}` (по слову перед ними) и `{имя}` (по имени)
     * заменяются номерами из [ids]; подстановка урока, учителя, предмета или периода даёт адрес на каждый номер
     * (не больше [perSlot]). Подстановку, которой нечем заполнить, — пустой список.
     */
    fun fillAll(path: String, ids: Ids, perSlot: Int = 15): List<String> {
        val segs = path.substringBefore('?').trim('/').split('/')
        var variants = listOf(emptyList<String>())
        for ((i, s) in segs.withIndex()) {
            val values: List<String> = when {
                s.contains("\${") -> slot(segs.getOrNull(i - 1)?.lowercase(), ids)
                s.startsWith("{") && s.endsWith("}") -> named(s.trim('{', '}').lowercase(), ids)
                else -> listOf(s)
            }.take(perSlot)
            if (values.isEmpty()) return emptyList()
            variants = variants.flatMap { v -> values.map { v + it } }
        }
        val query = path.substringAfter('?', "")
        val q = if (query.isEmpty()) "" else {
            val parts = query.split('&').map { kv ->
                val k = kv.substringBefore('=')
                val v = kv.substringAfter('=', "")
                if (!v.contains("\${") && !v.contains('{')) kv
                else if (k.startsWith("week_activity")) "$k=" + (ids.week ?: return emptyList())
                else return emptyList()
            }
            "?" + parts.joinToString("&")
        }
        return variants.map { v ->
            var p = v.joinToString("/")
            if (p.startsWith("api/v1/")) p = p.removePrefix("api/v1/")
            "$API/$p$q"
        }.distinct()
    }

    private fun slot(prev: String?, ids: Ids): List<String> = when (prev) {
        "schools" -> listOfNotNull(ids.school)
        "classes" -> listOfNotNull(ids.clazz)
        "students" -> listOfNotNull(ids.student)
        "levels" -> listOfNotNull(ids.level)
        "lessons" -> ids.lessons
        "employees", "teachers" -> ids.teachers
        "subjects" -> ids.subjects
        "activities" -> ids.periods
        else -> emptyList()
    }

    private fun named(name: String, ids: Ids): List<String> = when (name) {
        "school_uuid", "school_id", "school_key" -> listOfNotNull(ids.school)
        "class_uuid", "class_id", "class_key" -> listOfNotNull(ids.clazz)
        "student", "student_id", "student_uuid" -> listOfNotNull(ids.student)
        "level" -> listOfNotNull(ids.level)
        "lesson_uuid", "lesson_id" -> ids.lessons
        "employee_uuid", "teacher_uuid", "teacher_id" -> ids.teachers
        "subject_uuid", "subject_id", "subject_key" -> ids.subjects
        "period" -> ids.periods
        else -> emptyList()
    }

    /**
     * Полный адрес для пути из скрипта: подстановки после `schools/`, `classes/`, `students/` и в параметре
     * недели заменяются номерами из [ids]. Подстановку, которой нечем заполнить, — null (адрес не запрашивается).
     */
    fun fill(path: String, ids: Ids): String? {
        val segs = path.substringBefore('?').trim('/').split('/')
        val out = ArrayList<String>()
        for ((i, s) in segs.withIndex()) {
            if (!s.contains("\${")) { out += s; continue }
            val prev = segs.getOrNull(i - 1)?.lowercase()
            out += when (prev) {
                "schools" -> ids.school
                "classes" -> ids.clazz
                "students" -> ids.student
                else -> null
            } ?: return null
        }
        val query = path.substringAfter('?', "")
        val q = if (query.isEmpty()) "" else {
            val parts = query.split('&').map { kv ->
                val k = kv.substringBefore('=')
                val v = kv.substringAfter('=', "")
                if (!v.contains("\${")) kv
                else if (k.startsWith("week_activity")) "$k=" + (ids.week ?: return null)
                else return null
            }
            "?" + parts.joinToString("&")
        }
        var p = out.joinToString("/")
        if (p.startsWith("api/v1/")) p = p.removePrefix("api/v1/")
        return "$API/$p$q"
    }

    /** Пути, которые стоит запросить: разделы расписания, предметов, преподавателей и итоговых отметок. */
    fun wanted(path: String): Boolean {
        val p = path.lowercase()
        if (NEVER.any { p.contains(it) }) return false
        return WANTED.any { p.contains(it) }
    }

    /**
     * Всё, что сайт показывает родителю об ученике (указание пользователя 28.10.2026 — «нужна вся информация»):
     * раздел дневника (`/diary/`) и платежи ученика; разделы журнала учителя и администрирования — нет.
     */
    fun wantedAll(path: String): Boolean {
        val p = path.lowercase()
        if (NEVER.any { p.contains(it) }) return false
        if (p.contains("dt_update") || p.contains("/batch") || p.contains("/page")) return false
        return p.contains("/diary/") || p.contains("diary-") || ALSO.any { p.contains(it) }
    }

    // Фигурные скобки экранированы: регулярные выражения Android (ICU) не принимают голую «}» — запись обмена
    // падала PatternSyntaxException (журнал 22.10.2026), тогда как на компьютере (JVM) это проходит
    private fun normalize(p: String): String = p.replace(Regex("""\$\{[^\}]*\}""")) { "\${}" }

    private fun sameSite(u: String) = u.startsWith("https://diary.e-schools.by/")

    private fun absolute(base: String, ref: String): String? = try {
        java.net.URI(base).resolve(ref.trim()).toString()
    } catch (e: Exception) {
        null
    }

    private val HINTS = listOf(
        "api/", "admin/", "institution", "diary", "education", "schedule", "bell", "call", "timetable", "subject", "teacher", "final",
        "mark", "quarter", "lesson", "time_activit", "classes", "students", "schools/", "period", "holiday",
    )
    private val STATIC = listOf(".js", ".css", ".svg", ".png", ".jpg", ".woff", ".woff2", ".ttf", ".ico", ".json", ".map")
    private val WANTED = listOf(
        "bell", "call", "schedule", "timetable", "subject", "teacher", "final", "quarter", "period", "holiday",
        "time_activit", "lessons", "cabinet", "room",
    )
    /** Разделы вне `/diary/`, которые родитель видит в кабинете: питание, задолженность, доп. образование. */
    private val ALSO = listOf("payments/billing", "payments/details", "nutrition", "food", "meal", "debt", "interest", "additional_education", "extracurricular")

    /** Периоды итоговых отметок (`title` четвертей в time_activities, журнал 22.10.2026) и год. */
    val PERIODS = listOf("FIRST_QUARTER", "SECOND_QUARTER", "THIRD_QUARTER", "FOURTH_QUARTER", "YEAR")

    private val NEVER = listOf("auth", "login", "logout", "password", "delete", "remove", "create", "update", "upload", "send")
}
