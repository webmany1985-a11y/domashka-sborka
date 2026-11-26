package by.semya.domashka.core.eschools

/**
 * Образцы ответов СОСТАВЛЕНЫ по client.ts (github.com/nadaroot/dnevnik, src/lib/eschools/client.ts), а не записаны
 * с живого сервера: diary.e-schools.by, oauth.rios.unibel.by и schools.by из облака недоступны.
 * Заменить записанными ответами с телефона (журнал приложения хранит тело при сбое разбора).
 */
class ScriptedHttp(private val handler: (EschoolsRequest) -> EschoolsResponse?) : EschoolsHttp {
    val requests = ArrayList<EschoolsRequest>()

    override suspend fun send(request: EschoolsRequest): EschoolsResponse {
        requests += request
        return handler(request) ?: EschoolsResponse(404, emptyMap(), "нет образца для ${request.method} ${request.url}")
    }

    fun find(urlPart: String, method: String? = null) =
        requests.filter { urlPart in it.url && (method == null || it.method == method) }
}

fun resp(code: Int, body: String = "", location: String? = null, cookies: List<String> = emptyList()): EschoolsResponse {
    val h = LinkedHashMap<String, List<String>>()
    if (location != null) h["Location"] = listOf(location)
    if (cookies.isNotEmpty()) h["Set-Cookie"] = cookies
    return EschoolsResponse(code, h, body)
}

object Samples {
    const val DIARY = "https://diary.e-schools.by"
    const val RIOS = "https://oauth.rios.unibel.by"
    const val LOGIN_PAGE = "$RIOS/Account/Login?ReturnUrl=%2Fconnect%2Fauthorize%2Fcallback%3Fclient_id%3Ddiary"
    const val PASSWORD = "Секрет-Пароль-77"
    const val STUDENT_TOKEN = "TOK-STUDENT-1234567890"

    /** Страница входа РИОС: атрибуты в разном порядке, ReturnUrl с &amp;. */
    val RIOS_PAGE = """
        <html><body><form method="post" action="/Account/Login">
        <input name="Input.ReturnUrl" type="hidden" value="/connect/authorize/callback?client_id=diary&amp;redirect_uri=https%3A%2F%2Fdiary" />
        <input name="Input.Username" class="form-control" />
        <input type="password" name='Input.Password' />
        <input name="__RequestVerificationToken" type="hidden" value="CfDJ8-ANTIFORGERY_token-1" /></form></body></html>
    """.trimIndent()

    const val WEEK = """
        [{"date":"2026-10-19T00:00:00+03:00","day_of_week":1,"slots":[
          {"lesson_uuid":"u1","number":1,"start_time":"8:30:00","subject_title":"Математика","homework":"с. 34, упр. 5","topic":"Сложение","lesson_mark":{"uuid":"m1","mark":9}},
          {"lesson_uuid":"u2","number":2,"start_time":"09:25:00","subject_title":"Русский язык","homework":"","lesson_mark":null}]},
         {"date":"2026-10-20T00:00:00+03:00","day_of_week":2,"slots":[
          {"lesson_uuid":"u3","number":1,"start_time":"08:30:00","subject_title":"Математика","homework":"с. 36, упр. 1","lesson_mark":null}]}]
    """

    /** Сервер дневника с токеном: профиль → класс → недели → уроки. */
    fun diaryServer(
        me: String = """{"profile_id":777,"school_id":55,"full_name":"Иванов Иван","extra":{"a":1}}""",
        lessons: String = WEEK,
        weeks: String = """[{"uuid":"w1","start_ts":1792357200,"end_ts":1792961999}]""",
        studentId: String = "777",
    ): (EschoolsRequest) -> EschoolsResponse? = { r ->
        when {
            r.url == "$DIARY/api/v1/admin/auth/me" ->
                if (r.headers["Authorization"] == STUDENT_TOKEN) resp(200, me) else resp(401, """{"value":"no"}""")
            r.url == "$DIARY/api/v1/education/diary/schools/55/students/$studentId/classes" ->
                resp(200, """[{"uuid":"cls-1","class_number":"3Б","level":3,"label":"Б"}]""")
            r.url == "$DIARY/api/v1/education/diary/time_activities/week_activities" -> resp(200, weeks)
            r.url == "$DIARY/api/v1/education/diary/schools/55/classes/cls-1/students/$studentId/lessons?week_activity_uuid=w1" ->
                resp(200, lessons)
            else -> null
        }
    }

    /** Вход ученика через РИОС: семь шагов client.ts (строки 51–187). */
    fun riosOk(r: EschoolsRequest): EschoolsResponse? = when {
        r.url == "$DIARY/api/v1/admin/auth/login/student" ->
            resp(302, location = LOGIN_PAGE, cookies = listOf("cvrf_id=CV1; Path=/; HttpOnly", "other=1; Path=/"))
        r.url == LOGIN_PAGE ->
            resp(200, RIOS_PAGE, cookies = listOf(".AspNetCore.Antiforgery.x=AF1; path=/; httponly", ".AspNetCore.Culture=c; path=/"))
        r.url == "$RIOS/Account/Login" && r.method == "POST" ->
            resp(302, location = "/connect/authorize/callback?x=1&y=2", cookies = listOf("idsrv.session=S1; path=/"))
        r.url == "$RIOS/connect/authorize/callback?x=1&y=2" ->
            resp(302, location = "$DIARY/api/v1/admin/auth/callback?code=abc")
        r.url == "$DIARY/api/v1/admin/auth/callback?code=abc" ->
            resp(302, location = "$DIARY/auth/preauth?data=0f3a-91bc-22")
        r.url == "$DIARY/api/v1/admin/auth/data_for_login/0f3a-91bc-22" -> resp(200, """{"profile_id":777,"schools":[{"id":55,"name":"Школа"}]}""")
        r.url.startsWith("$DIARY/api/v1/auth/login?token=") -> resp(200, """{"auth_token":"$STUDENT_TOKEN"}""")
        else -> null
    }
}
