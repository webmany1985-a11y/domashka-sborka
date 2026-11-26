package by.semya.domashka.storage

import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalKind
import java.io.File
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class JournalUploaderTest {
    @get:Rule val tmp = TemporaryFolder()

    private class Call(val url: String, val token: String, val body: String)

    private fun store(withEntry: Boolean = true): JournalStore {
        val s = JournalStore(File(tmp.root, "j.json"), File(tmp.root, "exp"), header = { "Домашка 1.7" })
        if (withEntry) {
            s.record(JournalEntry("1", 1_791_000_000_000L, JournalKind.MODEL_REQUEST, "Беседа", "m", 10, "Вопрос про ёжика", "Ответ", null, 1, 2))
        }
        return s
    }

    private fun uploader(
        s: JournalStore,
        token: String? = "ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4",
        calls: MutableList<Call> = ArrayList(),
        reply: () -> HttpReply,
    ) = JournalUploader(
        journal = s,
        token = { token },
        http = GithubPut { url, t, body -> calls.add(Call(url, t, String(body, Charsets.UTF_8))); reply() },
        clock = { 1_791_000_000_000L },
    )

    private fun resource(name: String) =
        JournalUploaderTest::class.java.getResourceAsStream("/github/$name")!!.use { String(it.readBytes(), Charsets.UTF_8) }

    @Test
    fun successPutsFileInDomashkaDirectoryOnZhurnalyBranch() = runBlocking {
        val calls = ArrayList<Call>()
        val result = uploader(store(), calls = calls) { HttpReply(201, resource("put-201.json")) }.upload()
        assertTrue(result, result.startsWith("Журнал выгружен"))
        val call = calls.single()
        assertTrue(call.url.startsWith("https://api.github.com/repos/webmany1985-a11y/android-team/contents/domashka/"))
        assertTrue(call.url.endsWith(".txt"))
        assertTrue(call.token.startsWith("ghp_"))
        val body = Json.parseToJsonElement(call.body).jsonObject
        assertEquals("zhurnaly", body["branch"]!!.jsonPrimitive.content)
        val content = String(Base64.getDecoder().decode(body["content"]!!.jsonPrimitive.content), Charsets.UTF_8)
        assertTrue(content.startsWith("Журнал «Домашки»: Домашка 1.7"))
        assertTrue(content.contains("Вопрос про ёжика"))
        // токен не уходит в содержимое
        assertFalse(call.body.contains(call.token))
    }

    @Test
    fun noTokenMeansNoNetworkCall() = runBlocking {
        val calls = ArrayList<Call>()
        for (t in listOf(null, "", "  ")) {
            val r = uploader(store(), token = t, calls = calls) { error("не должно вызываться") }.upload()
            assertTrue(r, r.contains("Токен GitHub не задан"))
        }
        assertTrue(calls.isEmpty())
    }

    @Test
    fun emptyJournalIsNotUploaded() = runBlocking {
        val calls = ArrayList<Call>()
        val r = uploader(store(withEntry = false), calls = calls) { error("не должно вызываться") }.upload()
        assertTrue(r, r.contains("Журнал пуст"))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun networkFailureAndGithubErrorsAreExplained() = runBlocking {
        val s = store()
        val noNet = JournalUploader(s, { "ghp_" + "A1b2C3d4E5f6G7h8I9j0K1l2M3n4" }, GithubPut { _, _, _ -> throw IOException("timeout") })
        assertTrue(noNet.upload().contains("Нет сети"))
        assertTrue(uploader(s) { HttpReply(401, resource("put-401.json")) }.upload().contains("неверен"))
        assertTrue(uploader(s) { HttpReply(403, resource("put-403-perm.json")) }.upload().contains("права записи"))
        assertTrue(uploader(s) { HttpReply(404, resource("put-404-branch.json")) }.upload().contains("нет ветки zhurnaly"))
        assertTrue(uploader(s) { HttpReply(500, "") }.upload().contains("временно не отвечает"))
    }

    @Test
    fun unexpectedExceptionIsReportedNotThrown() = runBlocking {
        val r = JournalUploader(store(), { "tok-123456789" }, GithubPut { _, _, _ -> throw IllegalStateException("x") }).upload()
        assertTrue(r, r.startsWith("Выгрузка не удалась"))
    }
}
