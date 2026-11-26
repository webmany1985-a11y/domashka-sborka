package by.semya.domashka.core.eschools

import by.semya.domashka.core.eschools.Samples.PASSWORD
import by.semya.domashka.core.eschools.Samples.STUDENT_TOKEN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EschoolsHtmlAndLogTest {
    @Test fun inputValueReadsAnyAttributeOrderQuotesAndEntities() {
        val html = """<input value="a&amp;b&#39;c&#x41;" name="X"><input type=hidden name='Y' value='два'><input name="Z"><input name="X" value="second">"""
        assertEquals("a&b'cA", EschoolsHtml.inputValue(html, "X"))
        assertEquals("два", EschoolsHtml.inputValue(html, "Y"))
        assertNull(EschoolsHtml.inputValue(html, "Z"))
        assertNull(EschoolsHtml.inputValue(html, "Нет"))
    }

    @Test fun inputValueSurvivesGreaterThanInsideQuotes() {
        assertEquals("v", EschoolsHtml.inputValue("""<input title="a > b" name="N" value="v">""", "N"))
    }

    @Test fun elementsByClassTextWithoutTagsAndNesting() {
        val html = """<div class="x text-danger y"><span class="text-danger">Ошибка</span> &amp; ещё</div><p class="other">нет</p>"""
        assertEquals(listOf("Ошибка & ещё"), EschoolsHtml.elementsByClass(html, setOf("text-danger")).map { it.second })
    }

    private val loginPage = """
        <input name="__RequestVerificationToken" type="hidden" value="CfDJ8-SECRET-FORM-TOKEN" />
        <input type="hidden" value="CSRF-SECRET-2" name="csrfmiddlewaretoken">
        <input name="Input.Username" value="marik" /><input name="Input.Password" value="$PASSWORD" />
    """.trimIndent()

    @Test fun redactorRemovesTokensPasswordsAndCookies() {
        val text = listOf(
            """{"auth_token":"$STUDENT_TOKEN","profile_id":777,"password":"$PASSWORD","name":"ok"}""",
            loginPage,
            "Set-Cookie: sessionid=SESS-SECRET; Path=/; HttpOnly",
            "Cookie: cvrf_id=CV-SECRET; other=1",
            "csrftoken=CSRF-SECRET-3 and .AspNetCore.Antiforgery.x=AF-SECRET",
            "GET https://diary.e-schools.by/api/v1/auth/login?token=Nzc3OjU1OnN0dWRlbnQ%3D → HTTP 200",
            "https://diary.e-schools.by/auth/preauth?data=0f3a-91bc-22",
            "Authorization: $STUDENT_TOKEN",
            "Input.Password=$PASSWORD&__RequestVerificationToken=FORM-TOKEN-QS",
        ).joinToString("\n")
        val out = EschoolsLogRedactor.redact(text, listOf(PASSWORD, STUDENT_TOKEN))
        for (secret in listOf(
            STUDENT_TOKEN, PASSWORD, "CfDJ8-SECRET-FORM-TOKEN", "CSRF-SECRET-2", "SESS-SECRET", "CV-SECRET", "CSRF-SECRET-3",
            "AF-SECRET", "Nzc3OjU1OnN0dWRlbnQ", "0f3a-91bc-22", "FORM-TOKEN-QS",
        )) assertFalse("осталось: $secret\n$out", out.contains(secret))
        // всё остальное — для разбора — на месте
        // (profile_id теперь вырезается — см. redactorRemovesProfileSchoolAndStudentIds)
        assertFalse(out.contains("777"))
        assertTrue(out.contains(""""profile_id":""""))
        assertTrue(out.contains(""""name":"ok""""))
        assertTrue(out.contains("""name="Input.Username" value="marik""""))
        assertTrue(out.contains("Set-Cookie: ${by.semya.domashka.core.journal.SecretRedactor.MASK}"))
    }

    @Test fun redactorCapsLengthAfterRedaction() {
        val long = "x".repeat(30_000) + """{"auth_token":"$STUDENT_TOKEN"}"""
        val out = EschoolsLogRedactor.redact(long)
        assertTrue(out.length < 20_100)
        assertTrue(out.contains("обрезано, всего"))
        // секрет, оказавшийся на границе обрезки, не остаётся половинкой
        val edge = "y".repeat(19_990) + STUDENT_TOKEN
        assertFalse(EschoolsLogRedactor.redact(edge, listOf(STUDENT_TOKEN)).contains("TOK-STU"))
    }

    @Test fun skeletonKeepsShapeWithoutValues() {
        val s = EschoolsLogRedactor.skeleton("""{"children":[{"profile_id":7,"full_name":"Иванов Иван"}],"school_id":"55"}""")
        assertEquals("""{"children":[{"profile_id":7,"full_name": "…"}],"school_id": "…"}""", s)
    }

    @Test fun redactorRemovesProfileSchoolAndStudentIds() {
        val uuid = "3f2b8c1e-9a4d-4e7b-8c55-1a2b3c4d5e6f"
        val body = """{"profile_id":"7712345","school_id": 4401,"student_id":"88001","id":"9911","uuid":"$uuid",""" +
            """"schools":[{"id":5521,"name":"Гимназия"}],"full_name":"Иванов Иван","class_id":"c-77"}"""
        val urls = "GET https://diary.e-schools.by/api/v1/education/diary/schools/4401/classes/c-77/students/88001/lessons?week_activity_uuid=11111111-2222-3333-4444-555555555555 → HTTP 200\n" +
            "GET https://diary.e-schools.by/api/v1/admin/auth/data_for_login/$uuid → HTTP 200\n" +
            "GET https://diary.e-schools.by/api/v1/education/diary/schools/4401/students/88001/classes → HTTP 200"
        val out = EschoolsLogRedactor.redact(body + "\n" + urls)
        for (secret in listOf("7712345", "4401", "88001", "9911", uuid, "5521", "c-77")) {
            assertFalse("в журнале остался $secret: $out", out.contains(secret))
        }
        // форма и несекретное остаются: слова пути, имя поля, название школы; ФИО с 29.10.2026 вырезается
        assertTrue(out.contains("/schools/") && out.contains("/students/") && out.endsWith("/classes → HTTP 200"))
        assertTrue(out.contains("\"profile_id\"") && out.contains("Гимназия"))
        assertFalse(out.contains("Иванов Иван"))
        // токен входа, собранный из этих id по схеме client.ts, восстановить не из чего
        val token = java.util.Base64.getEncoder().encodeToString("7712345:4401:student".toByteArray())
        assertFalse(out.contains(token))
    }

    @Test fun redactorHidesParentCode() {
        val r = EschoolsLogRedactor.redact("""{"parent_code":"26290557","full_name":"Иванов А. Л."}""")
        assertFalse(r.contains("26290557"))
        assertTrue(r.contains("parent_code"))
    }

    @Test fun hugeResponseIsCutBeforeRedactionAndStaysClean() {
        // Список всех школ — мегабайты (запись обмена 28.10.2026 зависла на нём)
        val one = """{"uuid":"6e08e4a6-0a34-41b8-a6bb-8cb5b1928d38","title":"Средняя школа","auth_token":"$STUDENT_TOKEN"},"""
        val body = "[" + one.repeat(5_000_000 / one.length) + "]"
        val head = EschoolsLogRedactor.head(body)
        assertEquals(EschoolsLogRedactor.LIMIT * 3, head.length)
        val r = EschoolsLogRedactor.redact(head)
        assertTrue(r.length < EschoolsLogRedactor.LIMIT + 100)
        assertFalse(r.contains(STUDENT_TOKEN))
        assertFalse(r.contains("6e08e4a6"))
        assertEquals("[]", EschoolsLogRedactor.head("[]"))
    }

    @Test fun parentLoginIsCut() {
        // Ответ /admin/schools/parents/{uuid} (журнал с телефона 28.10.2026)
        val r = EschoolsLogRedactor.redact("""{"status":"ACTIVE","login":"26290557","fio":"Иванов А. Л."}""")
        assertFalse(r.contains("26290557"))
        assertTrue(r.contains("\"login\""))
    }

    /** Ответ о законном представителе (журнал 29.10.2026): ФИО, телефон и код в журнал не попадают. */
    @Test fun redactorRemovesPersonalData() {
        val body = """{"uuid":"a1","name":"Иван","surname":"Петров","patronymic":"Сергеевич","full_name":"Петров И.С.",""" +
            """"dt_delete":null,"contact_number":"+375 29 1234567","email":"x@y.by","code":"26290557"},""" +
            """{"subject":{"name":"Математика","ic_code":"1314100002"}} Звоните +375 (29) 123-45-67"""
        val r = EschoolsLogRedactor.redact(body)
        for (bad in listOf("Иван", "Петров", "Сергеевич", "1234567", "x@y.by", "26290557", "123-45-67")) assertFalse(bad, r.contains(bad))
        // Название предмета и код предмета — не личные данные, остаются
        assertTrue(r.contains("Математика"))
        assertTrue(r.contains("1314100002"))
    }
}
