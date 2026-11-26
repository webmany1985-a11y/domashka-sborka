package by.semya.domashka.core.eschools

import by.semya.domashka.core.eschools.EschoolsException.Kind
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import javax.net.ssl.SSLException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Клиент дневника schools.by поверх [EschoolsHttp]. Алгоритм перенесён из открытого клиента
 * github.com/nadaroot/dnevnik, `src/lib/eschools/client.ts` (чужой код, по документации не сверён;
 * живой обмен из облака недоступен — проверяется на телефоне): порядок входа ученик через РИОС →
 * родитель → старый портал (`login`, строки 277–331), заголовки, порядок кук, Referer/Origin — как там.
 * Отличия от client.ts, сделанные намеренно:
 * - транспорт не следует перенаправлениям, поэтому шаги, где `fetch` их выполнял (страница входа РИОС,
 *   страница входа портала), здесь идут через [getFollowing];
 * - сетевой сбой копится, как и прочие, и идёт к следующему способу (как в client.ts); наружу — только если
 *   сеть подвела на всех шагах;
 * - вместо `new Error(текст)` — [EschoolsException] с видом; пароль в исключения и тексты не попадает.
 */
class HttpEschoolsClient(
    private val http: EschoolsHttp,
    private val portalBase: String = "https://schools.by",
) : EschoolsClient {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    // ---------------------------------------------------------------- вход

    override suspend fun login(login: String, password: String): EschoolsSession {
        val user = login.trim()
        if (user.isEmpty() || password.isEmpty()) {
            throw EschoolsException(Kind.BAD_CREDENTIALS, EschoolsErrors.NO_CREDENTIALS)
        }
        val errors = ArrayList<EschoolsException>()
        // Сетевой сбой на шаге не обрывает вход: в client.ts любой сбой шёл к следующему способу
        // (296–328), и ученик с недоступным РИОС всё равно входил родителем. Сбой копится; наружу как
        // NETWORK он выходит, только если сеть подвела на всех шагах (см. summarize).
        // 1. ученик через РИОС (client.ts 296–305)
        try {
            return EschoolsSession(EschoolsLoginRoute.STUDENT_RIOS, token = loginStudentRios(user, password))
        } catch (e: EschoolsException) {
            errors += e
        }
        // 2. родитель (client.ts 308–317)
        try {
            return EschoolsSession(EschoolsLoginRoute.PARENT, token = loginParent(user, password))
        } catch (e: EschoolsException) {
            errors += e
        }
        // 3. старый портал (client.ts 320–328)
        try {
            return EschoolsSession(EschoolsLoginRoute.PORTAL, portalCookies = loginPortal(user, password))
        } catch (e: EschoolsException) {
            errors += e
        }
        throw summarize(errors)
    }

    /**
     * Какую из ошибок показать. Сеть подвела на всех шагах — сетевая (сбой TLS, если был, — со своим
     * понятным текстом). Ученик и родитель оба отказали по логину/паролю — это и есть ответ
     * (недоступность старого портала его не отменяет). Иначе — содержательная ошибка: профиль без школы,
     * изменившаяся форма, сбой сервера; затем отказ по паролю; сетевой сбой отдельного шага — последним
     * (если шаг не дошёл до сервера, «неверный пароль» по нему не установлен, но другие шаги ответили).
     */
    private fun summarize(errors: List<EschoolsException>): EschoolsException {
        errors.firstOrNull { it.kind == Kind.MAINTENANCE }?.let { return it }
        if (errors.all { it.kind == Kind.NETWORK }) {
            return errors.firstOrNull { it.cause is SSLException } ?: errors.first()
        }
        if (errors.size >= 2 && errors[0].kind == Kind.BAD_CREDENTIALS && errors[1].kind == Kind.BAD_CREDENTIALS) return errors[0]
        // Один способ входа не ответил по сети, остальные отказали по паролю: пароль мог быть верным
        // (логин ученика у входа родителя всегда «неверный») — сказать обе возможные причины.
        val network = errors.firstOrNull { it.kind == Kind.NETWORK }
        if (network != null && errors.all { it.kind == Kind.NETWORK || it.kind == Kind.BAD_CREDENTIALS }) {
            return EschoolsException(
                Kind.BAD_CREDENTIALS,
                "Вход не удался: сервер входа ученика (РИОС) не ответил, другие способы входа отказали. " +
                    "Если логин и пароль верные — попробуйте позже.",
                network.cause ?: network,
            )
        }
        return errors.firstOrNull { it.kind == Kind.NOT_LINKED }
            ?: errors.firstOrNull { it.kind == Kind.PARSE }
            ?: errors.firstOrNull { it.kind == Kind.SERVER }
            ?: errors.firstOrNull { it.kind == Kind.BAD_CREDENTIALS }
            ?: errors.first()
    }

    /** client.ts 51–187: `loginStudentRios`. */
    private suspend fun loginStudentRios(user: String, pass: String): String {
        // 52–57: GET diary…/login/student без перенаправлений → Location на РИОС и куки (cvrf_id)
        val init = exchange("GET", "$DIARY/api/v1/admin/auth/login/student", mapOf("User-Agent" to UA))
        val oauthLoginUrl = init.resp.location
            ?: throw init.fail(Kind.SERVER, "Сервер РИОС SSO временно недоступен.")
        val initCookies = EschoolsCookies().add(init.resp)
        val cvrf = initCookies["cvrf_id"]

        // 66–79: страница входа РИОС (fetch следует перенаправлениям); токен и ReturnUrl из формы
        val page = getFollowing(absolute(init.url, oauthLoginUrl), mapOf("User-Agent" to UA))
        val html = page.resp.body
        val token = EschoolsHtml.inputValue(html, "__RequestVerificationToken")?.ifEmpty { null }
            ?: throw page.fail(Kind.PARSE, "Не удалось получить токен проверки РИОС.")
        val returnUrl = EschoolsHtml.inputValue(html, "Input.ReturnUrl") ?: ""
        // 81–82: куки страницы РИОС по имени
        val rios = page.cookies

        // 84–104: POST формы входа; порядок полей как в client.ts; Referer — адрес входа из Location
        val form = formBody(
            "Input.Username" to user, "Input.Password" to pass, "Input.RememberLogin" to "true",
            "Input.ReturnUrl" to returnUrl, "Input.Button" to "login", "__RequestVerificationToken" to token,
        )
        val post = exchange(
            "POST", "$RIOS/Account/Login",
            mapOf(
                "Content-Type" to "application/x-www-form-urlencoded", "Cookie" to rios.header(),
                "Referer" to oauthLoginUrl, "Origin" to RIOS, "User-Agent" to UA,
            ),
            form,
        )
        rios.add(post.resp)

        // 109–115: нет Location или в нём error= — отказ; текст ошибки со страницы
        val postLocation = post.resp.location
        if (postLocation == null || postLocation.contains("error=")) {
            val err = EschoolsHtml.elementsByClass(post.resp.body, setOf("text-danger", "validation-summary-errors"))
                .joinToString(" ") { it.second }.trim()
            if (err.isNotEmpty()) throw EschoolsException(Kind.BAD_CREDENTIALS, err.take(300))
            // ошибки на странице нет: ответ неожиданный — тело в журнал, пользователю обычный отказ
            throw post.fail(Kind.BAD_CREDENTIALS, "Неверный логин или пароль обучающегося в системе РИОС.")
        }

        // 117–129: переход обратно на шлюз РИОС с куками РИОС
        val authCb = exchange("GET", absolute("$RIOS/", postLocation), mapOf("Cookie" to rios.header(), "User-Agent" to UA))
        val diaryCbUrl = authCb.resp.location
        if (diaryCbUrl == null || diaryCbUrl.contains("error=")) {
            throw authCb.fail(Kind.SERVER, "Доступ отклонён шлюзом РИОС SSO.")
        }

        // 131–140: возврат в дневник с куками дневника (из первого ответа)
        val diaryFinal = exchange("GET", diaryCbUrl, mapOf("Cookie" to initCookies.header(), "User-Agent" to UA))
        // 142–146: uuid данных входа из Location
        val dataUuid = Regex("data=([a-f0-9-]+)").find(diaryFinal.resp.location.orEmpty())?.groupValues?.get(1)
            ?: throw diaryFinal.fail(Kind.PARSE, "Не удалось завершить сессию входа.")

        // 148–164: данные входа: profile_id и школа
        val data = exchange(
            "GET", "$DIARY/api/v1/admin/auth/data_for_login/$dataUuid",
            mapOf("Cookie" to initCookies.header(), "User-Agent" to UA),
        )
        if (!data.resp.ok) throw data.fail(Kind.SERVER, "Не удалось получить данные профиля обучающегося (HTTP ${data.resp.code}).")
        val (profileId, schoolId) = withUrl(data) { EschoolsParser.loginData(data.resp.body) }

        // 166–174: токен входа = base64("profile:school:student"), куки — только cvrf_id
        val base64 = Base64.getEncoder().encodeToString("$profileId:$schoolId:student".toByteArray(Charsets.UTF_8))
        val tokenHeaders = LinkedHashMap<String, String>()
        if (cvrf != null) tokenHeaders["Cookie"] = "cvrf_id=$cvrf"
        tokenHeaders["User-Agent"] = UA
        val tokenRes = exchange("GET", "$DIARY/api/v1/auth/login?token=${enc(base64)}", tokenHeaders)
        if (!tokenRes.resp.ok) {
            throw tokenRes.fail(Kind.SERVER, errorValue(tokenRes.resp.body) ?: "Не удалось получить токен доступа к дневнику.")
        }
        return withUrl(tokenRes) { EschoolsParser.authToken(tokenRes.resp.body) }
    }

    /** client.ts 192–213: `loginParentApi`. */
    private suspend fun loginParent(user: String, pass: String): String {
        val body = buildJsonObject { put("login", user); put("password", pass) }.toString()
        val r = exchange(
            "POST", "$DIARY/api/v1/auth/login/parent",
            mapOf("Content-Type" to "application/json", "User-Agent" to UA), body,
        )
        if (!r.resp.ok) {
            val msg = errorValue(r.resp.body)
            if (r.resp.code >= 500) throw r.fail(Kind.SERVER, msg ?: "Сервер дневника не ответил (HTTP ${r.resp.code}).")
            throw EschoolsException(Kind.BAD_CREDENTIALS, msg ?: "Неверный логин или пароль родителя.")
        }
        return withUrl(r) { EschoolsParser.authToken(r.resp.body) }
    }

    /** client.ts 218–272: `loginDjangoSchoolsBy`. */
    private suspend fun loginPortal(user: String, pass: String): String {
        val loginUrl = "$portalBase/login"
        val page = getFollowing(
            loginUrl,
            mapOf("User-Agent" to UA, "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"),
        )
        if (!page.resp.ok) throw page.fail(Kind.SERVER, "Сервер schools.by временно недоступен (${page.resp.code}).", withBody = false)
        val csrf = EschoolsHtml.inputValue(page.resp.body, "csrfmiddlewaretoken") ?: ""
        val cookies = page.cookies
        var cookieString = cookies.header()
        if ("csrftoken=" !in cookieString && csrf.isNotEmpty()) {
            cookieString += (if (cookieString.isNotEmpty()) "; " else "") + "csrftoken=$csrf"
        }
        val form = formBody("csrfmiddlewaretoken" to csrf, "username" to user, "password" to pass, "|123" to "|123")
        val post = exchange(
            "POST", loginUrl,
            mapOf(
                "Content-Type" to "application/x-www-form-urlencoded", "Cookie" to cookieString,
                "Referer" to loginUrl, "Origin" to portalBase, "User-Agent" to UA,
            ),
            form,
        )
        val combined = cookieString.split(';').map { it.trim() } +
            post.resp.setCookies.map { (k, v) -> "$k=$v" }
        val hasSession = combined.any { it.startsWith("sessionid=") }
        if (hasSession || (post.resp.code == 302 && post.resp.location?.contains("/login") != true)) {
            return combined.filter { it.isNotEmpty() }.joinToString("; ")
        }
        val html = post.resp.body
        val byClass = EschoolsHtml.elementsByClass(html, setOf("error_messages", "alert-danger"))
        val lists = EschoolsHtml.elementsByClass(html, setOf("errorlist")).mapNotNull { (pos, _) ->
            // первый li списка ошибок: берём его из исходного фрагмента
            Regex("""<li[^>]*>(.*?)</li>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
                .find(html, pos)?.let { pos to EschoolsHtml.text(it.groupValues[1]) }
        }
        val err = (byClass + lists).minByOrNull { it.first }?.second.orEmpty()
        if (err.isNotEmpty()) throw EschoolsException(Kind.BAD_CREDENTIALS, err.take(300))
        throw post.fail(Kind.BAD_CREDENTIALS, "Неверный логин или пароль на портале schools.by.")
    }

    // ---------------------------------------------------------------- загрузка недели

    override suspend fun weekLessons(session: EschoolsSession, anyDayIso: String): List<EschoolsLesson> =
        weekData(session, anyDayIso, null).lessons

    /** client.ts 336–409 (`fetchDiaryDataEschools`), только то, что нужно неделе. */
    override suspend fun weekData(session: EschoolsSession, anyDayIso: String, pupilName: String?): EschoolsWeek {
        val token = session.token ?: throw EschoolsException(
            Kind.UNSUPPORTED,
            "Вход удался только через старый портал schools.by, а уроки недели с него приложение пока не загружает.",
        )
        val headers = mapOf("Authorization" to token, "User-Agent" to UA)
        val t = target(headers, pupilName)
        val schoolId = t.school
        val studentId = t.student
        val classId = t.clazz
        val who = t.who
        val className = t.className

        // 369–373: недели года → неделя с нужным днём
        val weeksRes = exchange("GET", "$DIARY/api/v1/education/diary/time_activities/week_activities", headers)
        if (!weeksRes.resp.ok) throw weeksRes.fail(Kind.SERVER, "Не удалось загрузить недели учебного года (HTTP ${weeksRes.resp.code}).", withBody = false)
        val weeks = withUrl(weeksRes) { EschoolsParser.weeks(weeksRes.resp.body) }
        // Недели нет — каникулы (недели дневника их пропускают): пустая неделя, а не сбой. Пустой список недель
        // при этом — сбой: без него не загрузить ни одной недели
        if (weeks.isEmpty()) throw weeksRes.fail(Kind.PARSE, "В дневнике нет ни одной учебной недели.")
        val week = EschoolsParser.weekFor(weeks, anyDayIso)
            ?: return EschoolsWeek(emptyList(), who.fullName, className, holiday = true)

        // 387–391: уроки недели
        val lessonsRes = exchange(
            "GET",
            "$DIARY/api/v1/education/diary/schools/$schoolId/classes/$classId/students/$studentId/lessons?week_activity_uuid=${enc(week.uuid)}",
            headers,
        )
        if (!lessonsRes.resp.ok) throw lessonsRes.fail(Kind.SERVER, "Не удалось загрузить уроки недели (HTTP ${lessonsRes.resp.code}).", withBody = false)
        val lessons = withUrl(lessonsRes) { EschoolsParser.lessons(lessonsRes.resp.body) }
        val teachers = if (lessons.any { it.teacherId != null }) teachers(headers, t) else emptyMap()
        val timetable = if (lessons.isNotEmpty()) timetable(headers, t, anyDayIso) else EschoolsTimetable()
        return EschoolsWeek(
            lessons, who.fullName, className, teachers = teachers, timetable = timetable,
            ids = EschoolsSiteScan.Ids(school = schoolId, clazz = classId, student = studentId, week = enc(week.uuid)),
        )
    }

    /** Школа, ученик и класс для запросов дневника; при родительском входе ученик выбирается по [pupilName]. */
    private class Target(val school: String, val student: String, val clazz: String, val className: String?, val who: EschoolsParser.Me)

    private suspend fun target(headers: Map<String, String>, pupilName: String?): Target {
        // 346–355: профиль
        val me = exchange("GET", "$DIARY/api/v1/admin/auth/me", headers)
        if (me.resp.code >= 500) throw me.fail(Kind.SERVER, "Сервер дневника не ответил (HTTP ${me.resp.code}).", withBody = false)
        if (!me.resp.ok) throw EschoolsException(Kind.SESSION_EXPIRED, "Сессия дневника истекла. Выполните повторный вход.")

        // У родителя в профиле список детей (`students_for_parent`, сверено с живым ответом 21.10.2026) —
        // ребёнок выбирается по имени ученика; у ученика списка нет, и берётся сам профиль (client.ts 352–355).
        val kids = withUrl(me) { EschoolsParser.children(me.resp.body) }
        val who = if (kids != null) {
            EschoolsParser.pickChild(kids, pupilName) ?: run {
                val name = pupilName?.trim().orEmpty()
                val names = kids.mapNotNull { EschoolsParser.firstName(it.fullName) }
                val present = names.distinct().joinToString(", ")
                val several = name.isNotEmpty() && kids.count { EschoolsParser.matches(it, name) } > 1
                val text = when {
                    several -> "В этом аккаунте schools.by несколько учеников с именем $name. Укажите в профиле ученика его собственный логин schools.by."
                    name.isEmpty() -> "В этом аккаунте schools.by несколько учеников ($present). Впишите имя ученика в его профиле."
                    else -> "В этом аккаунте schools.by нет ученика $name" + (if (present.isNotEmpty()) " (в нём: $present)" else "") +
                        ". Укажите в профиле ученика его собственный логин schools.by или логин родителя, к которому он привязан."
                }
                throw EschoolsException(Kind.NOT_LINKED, text, rawBody = EschoolsLogRedactor.skeleton(me.resp.body), rawUrl = me.describe())
            }
        } else if (withUrl(me) { EschoolsParser.isParent(me.resp.body) }) {
            // Пустой список детей — «не привязан»; списка нет вовсе (сервис переименовал поле) или его элементы
            // не разобрались — это сбой разбора, а не отсутствие детей: ответ (без значений) — в журнал.
            if (withUrl(me) { EschoolsParser.hasEmptyChildrenList(me.resp.body) }) throw EschoolsException(
                Kind.NOT_LINKED,
                "К этому родительскому аккаунту schools.by не привязан ни один ученик. Укажите в профиле логин ученика.",
                rawBody = EschoolsLogRedactor.skeleton(me.resp.body), rawUrl = me.describe(),
            )
            throw EschoolsException(
                Kind.PARSE,
                "Не найден список детей в профиле родителя",
                rawBody = EschoolsLogRedactor.skeleton(me.resp.body), rawUrl = me.describe(),
            )
        } else withUrl(me) { EschoolsParser.me(me.resp.body) }
        val schoolId = enc(who.schoolId)
        val studentId = enc(who.profileId)

        // 358–362: класс
        val classes = exchange("GET", "$DIARY/api/v1/education/diary/schools/$schoolId/students/$studentId/classes", headers)
        if (!classes.resp.ok) throw classes.fail(Kind.SERVER, "Не удалось загрузить класс ученика (HTTP ${classes.resp.code}).", withBody = false)
        val classId = enc(withUrl(classes) { EschoolsParser.classId(classes.resp.body) })
        val className = runCatching { EschoolsParser.className(classes.resp.body) }.getOrNull()

        return Target(schoolId, studentId, classId, className, who)
    }

    override suspend fun lessonAttachments(session: EschoolsSession, pupilName: String?, lessonId: String): List<EschoolsAttachment> {
        val token = session.token ?: throw EschoolsException(Kind.UNSUPPORTED, "Файлы урока загружаются только из e-schools.")
        val headers = mapOf("Authorization" to token, "User-Agent" to UA)
        val t = target(headers, pupilName)
        val r = exchange(
            "GET", "$DIARY/api/v1/education/diary/schools/${t.school}/classes/${t.clazz}/students/${t.student}/lessons/${enc(lessonId)}/attachments_and_links",
            headers,
        )
        if (!r.resp.ok) throw r.fail(Kind.SERVER, "Не удалось получить файлы урока (HTTP ${r.resp.code}).", withBody = false)
        return withUrl(r) { EschoolsParser.attachments(r.resp.body) }
    }

    /** Расписание класса с кабинетами; сбой — пусто (конец урока и кабинет в дневнике не обязательны). */
    private suspend fun timetable(headers: Map<String, String>, t: Target, dayIso: String): EschoolsTimetable = try {
        val rooms = try {
            // Запрос — как у сайта (журнал 28.10.2026): кабинеты без удалённых
            val q = enc("""{"expr":{"units":[{"field":"dt_delete","operator":"ISNULL","operands":[]}],"operator":"AND"},"sorting":{"audience_number":"ASC"}}""")
            val r = exchange("GET", "$DIARY/api/v1/institution/schools/${t.school}/premises?q=$q", headers)
            if (r.resp.ok) EschoolsParser.rooms(r.resp.body) else emptyMap()
        } catch (e: EschoolsException) {
            emptyMap()
        }
        val r = exchange("GET", "$DIARY/api/v1/education/diary/schools/${t.school}/classes/${t.clazz}/timetables/whole", headers)
        if (r.resp.ok) EschoolsParser.timetable(r.resp.body, dayIso, rooms) else EschoolsTimetable()
    } catch (e: EschoolsException) {
        EschoolsTimetable()
    }

    /** Учителя предметов ученика; сбой — пусто (учитель в дневнике не обязателен). */
    private suspend fun teachers(headers: Map<String, String>, t: Target): Map<String, String> = try {
        val r = exchange("GET", "$DIARY/api/v1/education/diary/schools/${t.school}/students/${t.student}/classes/${t.clazz}/subjects", headers)
        if (r.resp.ok) EschoolsParser.teachers(r.resp.body) else emptyMap()
    } catch (e: EschoolsException) {
        emptyMap()
    }

    // ---------------------------------------------------------------- обмен

    private class Exchange(val req: EschoolsRequest, val resp: EschoolsResponse) {
        val url: String get() = req.url
        fun describe() = "${req.method} ${req.url} → HTTP ${resp.code}"
        fun fail(kind: Kind, message: String, withBody: Boolean = true) =
            EschoolsException(kind, message, rawBody = if (withBody) resp.body else null, rawUrl = describe())
    }

    private class Followed(val resp: EschoolsResponse, val cookies: EschoolsCookies, val last: Exchange) {
        fun fail(kind: Kind, message: String, withBody: Boolean = true) = last.fail(kind, message, withBody)
    }

    private val EschoolsResponse.ok: Boolean get() = code in 200..299

    private suspend fun exchange(method: String, url: String, headers: Map<String, String>, body: String? = null): Exchange {
        // Пустой Cookie не отправляется
        val h = headers.filter { !(it.key == "Cookie" && it.value.isEmpty()) }
        val req = EschoolsRequest(method, url, h, body)
        val ex = Exchange(req, http.send(req))
        // На регламентных работах сайт на любой адрес отдаёт HTTP 200 со страницей «Регламентные работы» (29.10.2026):
        // это не ошибка входа и не новый формат ответа
        if (MAINTENANCE_PAGE.containsMatchIn(ex.resp.body)) throw ex.fail(Kind.MAINTENANCE, "На e-schools идут регламентные работы.")
        return ex
    }

    /** GET как `fetch` по умолчанию: до [MAX_HOPS] перенаправлений; куки со всех шагов собираются. */
    private suspend fun getFollowing(url: String, headers: Map<String, String>): Followed {
        val cookies = EschoolsCookies()
        var current = url
        repeat(MAX_HOPS) {
            val ex = exchange("GET", current, headers)
            cookies.add(ex.resp)
            val loc = ex.resp.location
            if (ex.resp.code in 300..399 && loc != null) {
                current = absolute(current, loc)
            } else {
                return Followed(ex.resp, cookies, ex)
            }
        }
        throw EschoolsException(Kind.SERVER, "Слишком много перенаправлений при входе.", rawUrl = "GET $url")
    }

    /** Разбор ответа; сбой получает адрес запроса для журнала. */
    private fun <T> withUrl(ex: Exchange, block: () -> T): T = try {
        block()
    } catch (e: EschoolsException) {
        throw e.withUrl(ex.describe())
    }

    private fun absolute(base: String, location: String): String =
        if (location.startsWith("http")) location
        else runCatching { URI(base).resolve(location).toString() }.getOrDefault(base.substringBefore("://") + "://" + base.substringAfter("://").substringBefore('/') + location)

    /** `{"value":"текст"}` — так сервер объясняет отказ (client.ts 178, 204). */
    private fun errorValue(body: String): String? = runCatching {
        ((json.parseToJsonElement(body) as? JsonObject)?.get("value") as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
    }.getOrNull()

    private fun formBody(vararg pairs: Pair<String, String>): String =
        pairs.joinToString("&") { enc(it.first) + "=" + enc(it.second) }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private companion object {
        const val DIARY = "https://diary.e-schools.by"
        const val RIOS = "https://oauth.rios.unibel.by"
        const val MAX_HOPS = 5
        val MAINTENANCE_PAGE = Regex("<title>\\s*Регламентные работы", RegexOption.IGNORE_CASE)
        const val UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0.0.0 Safari/537.36"
    }
}
