package by.semya.domashka.core.eschools

import by.semya.domashka.core.eschools.Samples.DIARY
import by.semya.domashka.core.eschools.Samples.LOGIN_PAGE
import by.semya.domashka.core.eschools.Samples.PASSWORD
import by.semya.domashka.core.eschools.Samples.RIOS
import by.semya.domashka.core.eschools.Samples.STUDENT_TOKEN
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Образцы — «составлено по client.ts» (см. [Samples]). */
class HttpEschoolsClientTest {

    private fun failure(block: suspend () -> Unit): EschoolsException {
        try {
            runBlocking { block() }
        } catch (e: EschoolsException) {
            return e
        }
        fail("ожидалась EschoolsException")
        throw IllegalStateException()
    }

    // ---- вход ученика через РИОС

    @Test fun studentLoginThroughRiosFollowsClientTsStepByStep() {
        val http = ScriptedHttp(Samples::riosOk)
        val s = runBlocking { HttpEschoolsClient(http).login(" marik ", PASSWORD) }
        assertEquals(EschoolsLoginRoute.STUDENT_RIOS, s.route)
        assertEquals(STUDENT_TOKEN, s.token)
        assertEquals(7, http.requests.size)

        // 1: без Cookie, с User-Agent
        assertTrue(http.requests[0].headers.getValue("User-Agent").startsWith("Mozilla/5.0 (Macintosh"))
        assertFalse(http.requests[0].headers.containsKey("Cookie"))
        // 3: POST — поля по порядку, ReturnUrl разобран из &amp;, токен формы, Referer = адрес входа, Origin РИОС
        val post = http.requests[2]
        assertEquals("POST", post.method)
        val fields = post.body!!.split("&")
        assertEquals(
            listOf("Input.Username", "Input.Password", "Input.RememberLogin", "Input.ReturnUrl", "Input.Button", "__RequestVerificationToken"),
            fields.map { it.substringBefore("=") },
        )
        assertTrue(fields[0] == "Input.Username=marik" && fields[2] == "Input.RememberLogin=true" && fields[4] == "Input.Button=login")
        assertTrue(post.body!!.contains("Input.ReturnUrl=%2Fconnect%2Fauthorize%2Fcallback%3Fclient_id%3Ddiary%26redirect_uri%3Dhttps%253A%252F%252Fdiary"))
        assertTrue(post.body!!.contains("__RequestVerificationToken=CfDJ8-ANTIFORGERY_token-1"))
        assertEquals("application/x-www-form-urlencoded", post.headers["Content-Type"])
        assertEquals(LOGIN_PAGE, post.headers["Referer"])
        assertEquals(RIOS, post.headers["Origin"])
        // куки POST — только со страницы входа РИОС, не из первого ответа дневника
        assertEquals(".AspNetCore.Antiforgery.x=AF1; .AspNetCore.Culture=c", post.headers["Cookie"])
        // 4: куки страницы + ответа на POST
        assertEquals(".AspNetCore.Antiforgery.x=AF1; .AspNetCore.Culture=c; idsrv.session=S1", http.requests[3].headers["Cookie"])
        // 5 и 6: куки дневника из первого ответа
        assertEquals("cvrf_id=CV1; other=1", http.requests[4].headers["Cookie"])
        assertEquals("cvrf_id=CV1; other=1", http.requests[5].headers["Cookie"])
        // 7: токен = base64("777:55:student") в адресе, куки — только cvrf_id
        assertEquals("$DIARY/api/v1/auth/login?token=Nzc3OjU1OnN0dWRlbnQ%3D", http.requests[6].url)
        assertEquals("cvrf_id=CV1", http.requests[6].headers["Cookie"])
    }

    @Test fun riosLoginPageRedirectIsFollowed() {
        val http = ScriptedHttp { r ->
            if (r.url == LOGIN_PAGE) resp(302, location = "/Account/Login2", cookies = listOf("early=1; path=/"))
            else if (r.url == "$RIOS/Account/Login2") resp(200, Samples.RIOS_PAGE, cookies = listOf("late=2; path=/"))
            else Samples.riosOk(r)
        }
        assertEquals(STUDENT_TOKEN, runBlocking { HttpEschoolsClient(http).login("m", PASSWORD) }.token)
        assertEquals("early=1; late=2", http.find("/Account/Login", "POST").single().headers["Cookie"])
    }

    @Test fun wrongPasswordGivesServerTextAndKeepsPasswordOut() {
        val http = ScriptedHttp { r ->
            when {
                r.url == "$RIOS/Account/Login" && r.method == "POST" -> resp(
                    200,
                    """<div class="validation-summary-errors text-danger"><ul><li>Неверное имя пользователя или пароль</li></ul></div>""",
                )
                r.url == "$DIARY/api/v1/auth/login/parent" -> resp(401, """{"value":"Неверный логин или пароль"}""")
                r.url == "https://schools.by/login" && r.method == "GET" ->
                    resp(200, """<input type="hidden" name="csrfmiddlewaretoken" value="CSRF1">""", cookies = listOf("csrftoken=CSRF1; path=/"))
                r.url == "https://schools.by/login" ->
                    resp(200, """<ul class="errorlist"><li>Неверный логин или пароль на портале</li></ul>""")
                else -> Samples.riosOk(r)
            }
        }
        val e = failure { HttpEschoolsClient(http).login("marik", PASSWORD) }
        assertEquals(EschoolsException.Kind.BAD_CREDENTIALS, e.kind)
        assertEquals("Неверное имя пользователя или пароль", e.message)
        assertNull(e.rawBody)
        assertFalse(e.toString().contains(PASSWORD))
        // после отказа ученика и родителя — старый портал тоже пробовался
        assertEquals(1, http.find("schools.by/login", "POST").size)
    }

    @Test fun unexpectedRiosAnswerKeepsBodyForJournal() {
        val http = ScriptedHttp { r ->
            if (r.url == "$RIOS/Account/Login" && r.method == "POST") resp(200, "<html>Проверка captcha</html>")
            else if (r.url == "$DIARY/api/v1/auth/login/parent") resp(400, """{"value":"Неверный логин или пароль"}""")
            else if (r.url.startsWith("https://schools.by/login")) resp(200, "<html></html>")
            else Samples.riosOk(r)
        }
        val e = failure { HttpEschoolsClient(http).login("marik", PASSWORD) }
        assertEquals(EschoolsException.Kind.BAD_CREDENTIALS, e.kind)
        assertEquals("<html>Проверка captcha</html>", e.rawBody)
        assertEquals("POST $RIOS/Account/Login → HTTP 200", e.rawUrl)
    }

    @Test fun changedFormGivesParseWithPageBody() {
        val http = ScriptedHttp { r ->
            if (r.url == LOGIN_PAGE) resp(200, "<html>новая форма</html>")
            else if (r.url == "$DIARY/api/v1/auth/login/parent") resp(401, "{}")
            else if (r.url.startsWith("https://schools.by/login")) resp(500)
            else Samples.riosOk(r)
        }
        val e = failure { HttpEschoolsClient(http).login("marik", PASSWORD) }
        assertEquals(EschoolsException.Kind.PARSE, e.kind)
        assertEquals("<html>новая форма</html>", e.rawBody)
    }

    private fun net(msg: String = "Нет связи", cause: Throwable? = null) =
        EschoolsException(EschoolsException.Kind.NETWORK, msg, cause)

    /** Транспорт, у которого сбой на заданных хостах/адресах — сетевой, остальное — по образцу. */
    private class FlakyHttp(
        val failsOn: (EschoolsRequest) -> EschoolsException?,
        val handler: (EschoolsRequest) -> EschoolsResponse?,
    ) : EschoolsHttp {
        val requests = ArrayList<EschoolsRequest>()
        override suspend fun send(request: EschoolsRequest): EschoolsResponse {
            requests += request
            failsOn(request)?.let { throw it }
            return handler(request) ?: resp(404)
        }
    }

    @Test fun networkFailureOnAllStepsSurfacesAsNetwork() {
        val http = FlakyHttp({ net() }, { null })
        val e = failure { HttpEschoolsClient(http).login("m", "p") }
        assertEquals(EschoolsException.Kind.NETWORK, e.kind)
        assertEquals("Нет связи", e.message)
        assertEquals(3, http.requests.size) // РИОС, родитель, портал — каждый шаг опробован
    }

    @Test fun networkFailureOnRiosStepStillTriesParent() {
        // client.ts 296–317: сбой ученического входа ведёт к входу родителя
        val http = FlakyHttp(
            { r -> if (r.url == "$DIARY/api/v1/admin/auth/login/student") net() else null },
            { r -> if (r.url == "$DIARY/api/v1/auth/login/parent") resp(200, """{"auth_token":"TOK-PARENT"}""") else null },
        )
        val s = runBlocking { HttpEschoolsClient(http).login("mama", PASSWORD) }
        assertEquals(EschoolsLoginRoute.PARENT, s.route)
        assertEquals("TOK-PARENT", s.token)
    }

    @Test fun networkFailureOnParentStepStillTriesPortal() {
        val http = FlakyHttp(
            { r -> if (r.url == "$DIARY/api/v1/auth/login/parent") net() else null },
            { r ->
                when {
                    r.url == "$DIARY/api/v1/admin/auth/login/student" -> resp(503)
                    r.url == "https://schools.by/login" && r.method == "GET" ->
                        resp(200, """<form><input type='hidden' name='csrfmiddlewaretoken' value='CSRF1'></form>""", cookies = listOf("csrftoken=CSRF1; path=/"))
                    r.url == "https://schools.by/login" -> resp(302, location = "/", cookies = listOf("sessionid=SESS1; path=/; HttpOnly"))
                    else -> null
                }
            },
        )
        val s = runBlocking { HttpEschoolsClient(http).login("marik", PASSWORD) }
        assertEquals(EschoolsLoginRoute.PORTAL, s.route)
    }

    @Test fun networkFailureOnRiosDoesNotHideWrongPassword() {
        // РИОС недоступен, родитель и портал ответили отказом — это содержательный ответ, а не «нет сети»
        val http = FlakyHttp(
            { r -> if (r.url == "$DIARY/api/v1/admin/auth/login/student") net() else null },
            { r ->
                when {
                    r.url == "$DIARY/api/v1/auth/login/parent" -> resp(400, """{"value":"Неверный логин или пароль"}""")
                    r.url.startsWith("https://schools.by/login") -> resp(200, "<html></html>")
                    else -> null
                }
            },
        )
        val e = failure { HttpEschoolsClient(http).login("m", "p") }
        assertEquals(EschoolsException.Kind.BAD_CREDENTIALS, e.kind)
        // пароль мог быть верным — сообщение называет и недоступность РИОС
        assert(e.message!!.contains("РИОС") && e.message!!.contains("попробуйте позже")) { e.message!! }
    }

    @Test fun tlsFailureKeepsItsOwnMessageWhenAllStepsFail() {
        val tls = EschoolsException(EschoolsException.Kind.NETWORK, "TLS-текст", javax.net.ssl.SSLHandshakeException("x"))
        var n = 0
        val http = FlakyHttp({ if (n++ == 0) net() else tls }, { null })
        val e = failure { HttpEschoolsClient(http).login("m", "p") }
        assertEquals(EschoolsException.Kind.NETWORK, e.kind)
        assertEquals("TLS-текст", e.message)
    }

    @Test fun blankLoginOrPasswordIsRefusedWithoutRequests() {
        val http = ScriptedHttp { null }
        assertEquals(EschoolsException.Kind.BAD_CREDENTIALS, failure { HttpEschoolsClient(http).login("m", "") }.kind)
        assertEquals(0, http.requests.size)
    }

    // ---- родитель и портал

    @Test fun parentLoginAfterStudentRouteFailed() {
        val http = ScriptedHttp { r ->
            when (r.url) {
                "$DIARY/api/v1/admin/auth/login/student" -> resp(200, "нет перенаправления")
                "$DIARY/api/v1/auth/login/parent" -> resp(200, """{"auth_token":"TOK-PARENT","x":1}""")
                else -> null
            }
        }
        val s = runBlocking { HttpEschoolsClient(http).login("mama", PASSWORD) }
        assertEquals(EschoolsLoginRoute.PARENT, s.route)
        assertEquals("TOK-PARENT", s.token)
        assertEquals(listOf("GET", "POST"), http.requests.map { it.method })
        val p = http.requests[1]
        assertEquals("application/json", p.headers["Content-Type"])
        assertEquals("""{"login":"mama","password":"$PASSWORD"}""", p.body)
    }

    @Test fun portalLoginAfterBothApiRoutesFailed() {
        val http = ScriptedHttp { r ->
            when {
                r.url == "$DIARY/api/v1/admin/auth/login/student" -> resp(503)
                r.url == "$DIARY/api/v1/auth/login/parent" -> resp(401, """{"value":"x"}""")
                r.url == "https://schools.by/login" && r.method == "GET" ->
                    resp(200, """<form><input type='hidden' name='csrfmiddlewaretoken' value='CSRF1'></form>""", cookies = listOf("csrftoken=CSRF1; path=/"))
                r.url == "https://schools.by/login" ->
                    resp(302, location = "/", cookies = listOf("sessionid=SESS1; path=/; HttpOnly"))
                else -> null
            }
        }
        val s = runBlocking { HttpEschoolsClient(http).login("old", PASSWORD) }
        assertEquals(EschoolsLoginRoute.PORTAL, s.route)
        assertNull(s.token)
        assertEquals("csrftoken=CSRF1; sessionid=SESS1", s.portalCookies)
        val post = http.requests.last()
        assertEquals("csrfmiddlewaretoken=CSRF1&username=old&password=${java.net.URLEncoder.encode(PASSWORD, "UTF-8")}&%7C123=%7C123", post.body)
        assertEquals("https://schools.by/login", post.headers["Referer"])
        assertEquals("https://schools.by", post.headers["Origin"])
        // уроки недели с портала не загружаются — понятная ошибка, а не пустой список
        val e = failure { HttpEschoolsClient(http).weekData(s, "2026-10-21") }
        assertEquals(EschoolsException.Kind.UNSUPPORTED, e.kind)
    }

    // ---- загрузка недели

    @Test fun weekLoadedWithProfileClassAndLessons() {
        val http = ScriptedHttp(Samples.diaryServer())
        val w = runBlocking {
            HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.STUDENT_RIOS, token = STUDENT_TOKEN), "2026-10-21", "Иван")
        }
        assertEquals("Иванов Иван", w.studentName)
        assertEquals("3Б", w.className)
        assertEquals(3, w.lessons.size)
        assertEquals(EschoolsLesson("2026-10-19", 1, "08:30", "Математика", "с. 34, упр. 5", "9", "Сложение", "u1"), w.lessons[0])
        assertNull(w.lessons[1].homework)
        assertEquals("2026-10-20", w.lessons[2].date)
        // токен — заголовок Authorization как есть
        assertTrue(http.requests.all { it.headers["Authorization"] == STUDENT_TOKEN })
    }

    @Test fun rejectedTokenMeansSessionExpired() {
        val http = ScriptedHttp(Samples.diaryServer())
        val e = failure { HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.STUDENT_RIOS, token = "старый"), "2026-10-21") }
        assertEquals(EschoolsException.Kind.SESSION_EXPIRED, e.kind)
    }

    private val parentMe = """{"profile_id":1,"school_id":55,"children":[
        {"profile_id":777,"full_name":"Иванов Иван Петрович"},{"profile_id":888,"full_name":"Иванова Анна Петровна"}]}"""

    @Test fun parentPicksChildByPupilName() {
        val http = ScriptedHttp(Samples.diaryServer(me = parentMe, studentId = "888"))
        val w = runBlocking {
            HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.PARENT, token = STUDENT_TOKEN), "2026-10-21", "Анна")
        }
        assertEquals("Иванова Анна Петровна", w.studentName)
        assertEquals(3, w.lessons.size)
    }

    @Test fun parentWithUnknownChildGetsClearErrorWithoutNames() {
        val http = ScriptedHttp(Samples.diaryServer(me = parentMe))
        val e = failure {
            HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.PARENT, token = STUDENT_TOKEN), "2026-10-21", "Дима")
        }
        assertEquals(EschoolsException.Kind.NOT_LINKED, e.kind)
        assertEquals(
            "В этом аккаунте schools.by нет ученика Дима (в нём: Иван, Анна). " +
                "Укажите в профиле ученика его собственный логин schools.by или логин родителя, к которому он привязан.",
            e.message,
        )
        assertNotNull(e.rawBody)
        assertFalse(e.rawBody!!.contains("Иванов"))
        assertTrue(e.rawBody!!.contains("children"))
    }

    /**
     * Форма живого ответа `/admin/auth/me` для родителя (журнал с телефона 21.10.2026; значения id и ФИО
     * заменены): у родителя своего profile_id нет, дети — в `students_for_parent`.
     */
    private val liveParentMe = """{"user_id":"u1","school_id":"55","school_name":null,"our_school_id":"55",
        "profile_id":"1","person_kind":"PARENT","full_name":"Иванов А. Л.","roles":["PARENT"],"position":null,
        "students_for_parent":[{"profile_id":"888","full_name":"Иванова Анна Петровна","school_id":"55"}],
        "parent_code":"12345678","first_name":null,"second_name":null,"last_name":null}"""

    @Test fun liveParentProfilePicksChildFromStudentsForParent() {
        val http = ScriptedHttp(Samples.diaryServer(me = liveParentMe, studentId = "888"))
        val w = runBlocking {
            HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.PARENT, token = STUDENT_TOKEN), "2026-10-21", "Анна")
        }
        assertEquals("Иванова Анна Петровна", w.studentName)
        assertEquals(3, w.lessons.size)
    }

    @Test fun liveParentProfileWithoutThisChildNamesWhoIsThere() {
        val http = ScriptedHttp(Samples.diaryServer(me = liveParentMe))
        val e = failure {
            HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.PARENT, token = STUDENT_TOKEN), "2026-10-21", "Иван")
        }
        assertEquals(EschoolsException.Kind.NOT_LINKED, e.kind)
        assertTrue(e.message!!, e.message!!.startsWith("В этом аккаунте schools.by нет ученика Иван (в нём: Анна)."))
        assertFalse(e.rawBody!!.contains("12345678"))
    }

    @Test fun parentWithoutChildrenIsNotLinkedNotParseError() {
        val noKids = liveParentMe.replace(Regex(""""students_for_parent":\[.*?\],"""), "\"students_for_parent\":[],")
        val http = ScriptedHttp(Samples.diaryServer(me = noKids))
        val e = failure {
            HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.PARENT, token = STUDENT_TOKEN), "2026-10-21", "Иван")
        }
        assertEquals(EschoolsException.Kind.NOT_LINKED, e.kind)
        assertTrue(e.message!!.contains("не привязан ни один ученик"))
    }

    @Test fun parentWithRenamedChildrenFieldIsParseNotNotLinked() {
        val renamed = liveParentMe.replace("students_for_parent", "deti_roditelya")
        val http = ScriptedHttp(Samples.diaryServer(me = renamed))
        val e = failure {
            HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.PARENT, token = STUDENT_TOKEN), "2026-10-21", "Анна")
        }
        assertEquals(EschoolsException.Kind.PARSE, e.kind)
        assertNotNull(e.rawBody)
    }

    @Test fun twoChildrenWithSameNameAskForOwnLogin() {
        val twins = liveParentMe.replace(
            """{"profile_id":"888","full_name":"Иванова Анна Петровна","school_id":"55"}""",
            """{"profile_id":"888","full_name":"Иванова Анна Петровна","school_id":"55"},{"profile_id":"889","full_name":"Петрова Анна Ивановна","school_id":"55"}""",
        )
        val http = ScriptedHttp(Samples.diaryServer(me = twins))
        val e = failure {
            HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.PARENT, token = STUDENT_TOKEN), "2026-10-21", "Анна")
        }
        assertEquals(EschoolsException.Kind.NOT_LINKED, e.kind)
        assertTrue(e.message!!, e.message!!.startsWith("В этом аккаунте schools.by несколько учеников с именем Анна."))
    }

    @Test fun garbageLessonsGiveParseWithUrlAndBody() {
        val http = ScriptedHttp(Samples.diaryServer(lessons = "<html>Вход</html>"))
        val e = failure { HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.STUDENT_RIOS, token = STUDENT_TOKEN), "2026-10-21") }
        assertEquals(EschoolsException.Kind.PARSE, e.kind)
        assertEquals("<html>Вход</html>", e.rawBody)
        assertTrue(e.rawUrl!!.contains("lessons?week_activity_uuid=w1"))
    }

    @Test fun noWeekForDayGivesParse() {
        val http = ScriptedHttp(Samples.diaryServer(weeks = "[]"))
        val e = failure { HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.STUDENT_RIOS, token = STUDENT_TOKEN), "2026-10-21") }
        assertEquals(EschoolsException.Kind.PARSE, e.kind)
    }

    @Test fun serverErrorOnLessonsIsServerKind() {
        val base = Samples.diaryServer()
        val http = ScriptedHttp { r -> if ("lessons?" in r.url) resp(500, "oops") else base(r) }
        val e = failure { HttpEschoolsClient(http).weekData(EschoolsSession(EschoolsLoginRoute.STUDENT_RIOS, token = STUDENT_TOKEN), "2026-10-21") }
        assertEquals(EschoolsException.Kind.SERVER, e.kind)
    }

    /** 29.10.2026: e-schools на регламентных работах отдаёт на любой адрес HTTP 200 со страницей «Регламентные работы». */
    @Test fun maintenancePageIsNotWrongPassword() {
        val page = javaClass.getResource("/eschools-reglament.html")!!.readText()
        val http = ScriptedHttp { r -> if (r.url.startsWith(DIARY)) resp(200, page) else Samples.riosOk(r) }
        try {
            runBlocking { HttpEschoolsClient(http).login("m", PASSWORD) }
            org.junit.Assert.fail()
        } catch (e: EschoolsException) {
            assertEquals(EschoolsException.Kind.MAINTENANCE, e.kind)
            val text = EschoolsErrors.userText(e, logged = true)
            assertTrue(text.startsWith("На e-schools идут регламентные работы"))
            assertFalse(text.contains("Проверьте логин"))
        }
    }
}
