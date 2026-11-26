package by.semya.domashka.core.journal

import java.time.ZoneOffset
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Образцы ответов GitHub — каталог src/test/resources/github: сверены с
 * документацией «Create or update file contents» (docs.github.com/rest/repos/contents);
 * живой обмен из облака невозможен (прокси запрещает запись), проверяется на телефоне.
 */
class JournalUploadLogicTest {
    private fun body(name: String) =
        JournalUploadLogicTest::class.java.getResourceAsStream("/github/$name")!!.use { String(it.readBytes(), Charsets.UTF_8) }

    @Test
    fun fileNameIsDomashkaSlashDateTime() {
        assertEquals("domashka/2026-10-03_04-00-00.txt", JournalUploadLogic.fileName(1_791_000_000_000L, ZoneOffset.UTC))
    }

    @Test
    fun urlEncodesEachSegmentKeepingSlashes() {
        assertEquals(
            "https://api.github.com/repos/webmany1985-a11y/android-team/contents/domashka/2026-10-03_04-00-00.txt",
            JournalUploadLogic.contentsUrl("https://api.github.com", "webmany1985-a11y/android-team", "domashka/2026-10-03_04-00-00.txt"),
        )
        assertTrue(JournalUploadLogic.contentsUrl("https://a", "o/r", "domashka/a b.txt").endsWith("/domashka/a%20b.txt"))
    }

    @Test
    fun requestBodyHasBranchBase64AndEscapedMessage() {
        val content = "Журнал: «ответ»\n\"кавычки\"".toByteArray(Charsets.UTF_8)
        val obj = Json.parseToJsonElement(JournalUploadLogic.requestBody("Сообщение \"с кавычками\"\n", content)).jsonObject
        assertEquals("zhurnaly", obj["branch"]!!.jsonPrimitive.content)
        assertEquals("Сообщение \"с кавычками\"\n", obj["message"]!!.jsonPrimitive.content)
        assertEquals(String(content, Charsets.UTF_8), String(Base64.getDecoder().decode(obj["content"]!!.jsonPrimitive.content), Charsets.UTF_8))
    }

    @Test
    fun successIsRecognisedFromRealShape() {
        val o = JournalUploadLogic.parseResponse(201, body("put-201.json"), "domashka/x.txt")
        assertTrue(o.ok)
        assertTrue(o.text.contains("domashka/x.txt"))
        assertTrue(JournalUploadLogic.parseResponse(200, "", null).ok)
    }

    @Test
    fun errorsAreExplainedInRussian() {
        val unauth = JournalUploadLogic.parseResponse(401, body("put-401.json"))
        assertFalse(unauth.ok)
        assertTrue(unauth.text.contains("Токен GitHub неверен"))

        assertTrue(JournalUploadLogic.parseResponse(403, body("put-403-perm.json")).text.contains("Contents: Read and write"))
        assertTrue(JournalUploadLogic.parseResponse(403, body("put-403-rate.json")).text.contains("ограничил число запросов"))
        assertTrue(JournalUploadLogic.parseResponse(404, body("put-404-branch.json")).text.contains("нет ветки zhurnaly"))
        assertTrue(JournalUploadLogic.parseResponse(404, body("put-404.json")).text.contains("права записи"))
        assertTrue(JournalUploadLogic.parseResponse(422, body("put-422-sha.json")).text.contains("уже есть"))
        assertTrue(JournalUploadLogic.parseResponse(503, "<html>").text.contains("временно не отвечает"))
        assertTrue(JournalUploadLogic.parseResponse(418, "").text.contains("418"))
    }

    @Test
    fun garbageBodyDoesNotBreakParsing() {
        assertEquals(null, JournalUploadLogic.githubMessage("<html>Bad gateway</html>"))
        assertEquals(null, JournalUploadLogic.githubMessage(""))
        assertEquals("Bad credentials", JournalUploadLogic.githubMessage(body("put-401.json")))
        assertFalse(JournalUploadLogic.parseResponse(502, "не json").ok)
    }
}
