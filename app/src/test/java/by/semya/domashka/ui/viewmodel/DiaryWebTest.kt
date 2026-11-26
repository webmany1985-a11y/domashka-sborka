package by.semya.domashka.ui.viewmodel

import by.semya.domashka.ui.screens.decodeJsString
import by.semya.domashka.ui.screens.JS_TIMEOUT_MS
import by.semya.domashka.ui.screens.awaitWithTimeout
import by.semya.domashka.ui.screens.isAllowedUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Окно schools.by: разбор ответа скрипта и допустимые адреса (критерий 5, без живого сайта). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DiaryWebTest {
    @Test
    fun otvet_skripta_dekodiruetsya_iz_json() {
        assertEquals("<p class=\"a\">Алгебра\nстр. 5</p>", decodeJsString("\"<p class=\\\"a\\\">\\u0410лгебра\\nстр. 5</p>\""))
        assertEquals("", decodeJsString("\"\""))
    }

    @Test
    fun net_otveta_null() {
        assertNull(decodeJsString(null))
        assertNull(decodeJsString("null"))
        assertNull(decodeJsString("{oops"))
    }

    @Test
    fun tolko_https_i_schools_by() {
        assertTrue(isAllowedUrl("https://schools.by/login"))
        assertTrue(isAllowedUrl("https://school12.schools.by/diary?week=1"))
        assertTrue(isAllowedUrl("https://diary.e-schools.by/"))
        assertTrue(isAllowedUrl("https://oauth.rios.unibel.by/Account/Login"))
        assertFalse(isAllowedUrl("https://diary.e-schools.by.evil.com/"))
        assertFalse(isAllowedUrl("http://diary.e-schools.by/"))
        assertTrue(isAllowedUrl("HTTPS://Gymn1.Schools.By/"))
        assertFalse(isAllowedUrl("https://evil.com/"))
        assertFalse(isAllowedUrl("https://schools.by.evil.com/"))
        assertFalse(isAllowedUrl("https://notschools.by/"))
        assertFalse(isAllowedUrl("https://schools.by@evil.com/"))
        assertFalse(isAllowedUrl("https://evil.com/?u=https://schools.by/"))
        assertFalse(isAllowedUrl("https:///nohost"))
        assertFalse(isAllowedUrl(""))
        assertFalse(isAllowedUrl("http://schools.by/"))
        assertFalse(isAllowedUrl("file:///data/data/by.semya.domashka/files/diary.json"))
        assertFalse(isAllowedUrl("javascript:alert(1)"))
        assertFalse(isAllowedUrl("intent://scan/#Intent;scheme=zxing;end"))
    }

    @Test
    fun zhdem_otvet_stranitsy_no_ne_vechno() = kotlinx.coroutines.test.runTest {
        // ответ пришёл
        assertEquals("ok", awaitWithTimeout<String?>(1_000) { done -> done("ok") })
        // ответа нет: понятная ошибка вместо вечного «Читаю…»
        try {
            awaitWithTimeout<String?>(JS_TIMEOUT_MS) { _ -> }
            org.junit.Assert.fail("ожидалась ошибка")
        } catch (e: by.semya.domashka.ui.viewmodel.UiIOException) {
            assertEquals(by.semya.domashka.R.string.diary_schools_timeout, (e.text as by.semya.domashka.ui.UiText.Res).id)
        }
    }
}
