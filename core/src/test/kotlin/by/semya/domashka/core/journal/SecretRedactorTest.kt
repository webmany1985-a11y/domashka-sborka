package by.semya.domashka.core.journal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretRedactorTest {
    // Ключи собраны из частей нарочно: это образцы для проверки вырезания,
    // а не настоящие ключи. Целиком в исходнике они выглядели бы как утечка,
    // и защита GitHub не дала бы отправить репозиторий.
    private val orKey = "sk-or-v1-" + "0123456789abcdef".repeat(4)
    private val antKey = "sk-ant-api03-" + "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-AbCd"
    private val ghp = "ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q7r8"
    private val pat = "github_" + "pat_" + "11ABCDEFG0abcdefghijkl_mnopqrstuvwxyz0123456789ABCDEFGHIJKLMNOPQRSTUVWX"

    private fun assertGone(text: String, vararg secrets: String) {
        val out = SecretRedactor.redact(text)
        for (s in secrets) assertFalse("осталось «$s» в «$out»", out.contains(s))
        assertTrue(out.contains(SecretRedactor.MASK))
    }

    @Test
    fun serviceKeys() {
        assertGone("ключ $orKey закончился", orKey)
        assertGone("x $antKey y", antKey)
    }

    @Test
    fun githubTokens() {
        assertGone("token=$ghp", ghp)
        assertGone("использован $pat для записи", pat)
    }

    @Test
    fun headersAndFields() {
        assertGone("Authorization: Bearer abc.def-123", "abc.def-123")
        assertGone("Bearer abcdefghijklmnop", "abcdefghijklmnop")
        assertGone("x-api-key: secretvalue123", "secretvalue123")
        assertGone("""{"api_key":"qwerty-12345-asdf"}""", "qwerty-12345-asdf")
        assertGone("""{"apiKey": "qwerty-12345-asdf"}""", "qwerty-12345-asdf")
        assertGone("https://example.test/v1?key=AbCdEf123456&x=1", "AbCdEf123456")
        assertGone("AIzaSyA-1234567890abcdefghijklmnopqrstuv", "AIzaSyA-1234567890abcdefghijklmnopqrstuv")
    }

    @Test
    fun ordinaryTextIsUntouched() {
        val text = "Ребёнок прочитал: «Риск-менеджер и task-force выбрали ask-режим». Токен доступа не нужен. sk-1"
        assertEquals(text, SecretRedactor.redact(text))
        assertEquals("", SecretRedactor.redact(""))
    }

    @Test
    fun exactSecretsAreRemovedLiterally() {
        val out = SecretRedactor.redactExact("ошибка: ключ myCustomKey-123 неверен, короткий abc", listOf("myCustomKey-123", "abc"))
        assertFalse(out.contains("myCustomKey-123"))
        assertTrue("короткие значения не трогаем", out.contains("abc"))
    }
}
