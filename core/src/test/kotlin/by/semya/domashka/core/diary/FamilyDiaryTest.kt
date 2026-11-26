package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.mesto.GhHttp
import by.semya.domashka.core.mesto.GhReply
import by.semya.domashka.core.mesto.MestoRepo
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Сборка 57: задание, вписанное на телефоне родителя, попадает в дневник на телефоне ребёнка. */
class FamilyDiaryTest {
    private val dir: File = Files.createTempDirectory("family").toFile()
    private var seq = 0
    private fun store(name: String) = FileDiaryStore(File(dir, "$name.json"), clock = { 1000L }, newId = { "id${++seq}" })

    /** Репозиторий семьи в памяти: GET/PUT `contents/…` с sha, как у GitHub. */
    private class FakeGh : GhHttp {
        val files = HashMap<String, Pair<String, String>>()
        var n = 0
        override fun call(method: String, url: String, token: String, body: String?): GhReply {
            val path = java.net.URLDecoder.decode(url.substringAfter("/contents/", ""), "UTF-8")
            return when (method) {
                "GET" -> files[path]?.let { (sha, t) ->
                    val b64 = java.util.Base64.getMimeEncoder().encodeToString(t.toByteArray())
                    GhReply(200, """{"sha":"$sha","encoding":"base64","content":"${b64.replace("\r\n", "\\n")}"}""")
                } ?: GhReply(404, "{}")
                "PUT" -> {
                    val o = Json.parseToJsonElement(body!!) as JsonObject
                    val sent = (o["sha"] as? JsonPrimitive)?.content
                    if (files[path] != null && sent != files[path]!!.first) GhReply(409, "{}")
                    else {
                        val t = String(java.util.Base64.getDecoder().decode((o["content"] as JsonPrimitive).content))
                        files[path] = "s${++n}" to t
                        GhReply(201, "{}")
                    }
                }
                else -> GhReply(500, "")
            }
        }
    }

    private fun entry(id: String, text: String, source: DiarySource, date: String = "2026-11-13") = DiaryEntry(
        id = id, date = date, subject = Subject.MATH, subjectName = "Математика", text = text, source = source, createdAt = 1L,
    )

    @Test fun pathByNameAndRole() {
        assertEquals("dnevnik/иван.parent.json", FamilyDiary.path(" Иван ", "parent"))
        assertEquals("dnevnik/анна.child.json", FamilyDiary.path("Анна", "child"))
        assertEquals("child", FamilyDiary.other("parent"))
        assertEquals("parent", FamilyDiary.other("child"))
    }

    @Test fun shareOnlyOwnRecentHomework() {
        val text = FamilyDiary.share(
            listOf(
                entry("a", "с. 34, упр. 5", DiarySource.PHOTO),
                entry("b", "из e-schools", DiarySource.SCHOOLS_BY),
                entry("c", "", DiarySource.MANUAL),
                entry("d", "старое", DiarySource.VOICE, date = "2026-10-01"),
            ),
            today = "2026-11-12", now = 5L,
        )
        val items = FamilyDiary.parse(text)
        assertEquals(listOf("с. 34, упр. 5"), items.map { it.draft.text })
        assertEquals(DiarySource.PHOTO, items.single().source)
    }

    @Test fun brokenFileIsEmpty() {
        assertEquals(emptyList<FamilyDiary.Item>(), FamilyDiary.parse("{не json"))
        assertEquals(emptyList<FamilyDiary.Item>(), FamilyDiary.parse(null))
    }

    @Test fun parentPhotoReachesChildAndEchoDoesNotDuplicate() = runBlocking {
        val gh = FakeGh()
        val parent = store("parent")
        val child = store("child")
        parent.put(entry("p1", "с. 34, упр. 5", DiarySource.PHOTO))
        val repo = MestoRepo("sem/mesto", "t", gh, api = "https://x")

        // телефон родителя отдаёт свои задания
        assertTrue(repo.putText(FamilyDiary.path("Иван", "parent"), FamilyDiary.share(parent.load(), "2026-11-12", 1L), "дневник"))
        // телефон ребёнка забирает и вливает
        val got = FamilyDiary.parse(repo.getText(FamilyDiary.path("Иван", FamilyDiary.other("child"))))
        assertEquals(1, FamilyDiary.mergeInto(child, got))
        assertEquals(listOf("с. 34, упр. 5"), child.load().map { it.text })
        // повторный обмен — без дублей
        assertEquals(0, FamilyDiary.mergeInto(child, got))
        // ребёнок отдаёт своё (в том числе полученное), родитель вливает — эхо не задваивается
        assertTrue(repo.putText(FamilyDiary.path("Иван", "child"), FamilyDiary.share(child.load(), "2026-11-12", 2L), "дневник"))
        assertEquals(0, FamilyDiary.mergeInto(parent, FamilyDiary.parse(repo.getText(FamilyDiary.path("Иван", "child")))))
        assertEquals(1, parent.load().size)
        // перезапись файла (sha читается заново) работает
        parent.put(entry("p2", "выучить правило", DiarySource.MANUAL))
        assertTrue(repo.putText(FamilyDiary.path("Иван", "parent"), FamilyDiary.share(parent.load(), "2026-11-12", 3L), "дневник"))
        assertEquals(1, FamilyDiary.mergeInto(child, FamilyDiary.parse(repo.getText(FamilyDiary.path("Иван", "parent")))))
        assertEquals(2, child.load().size)
    }

    @Test fun missingFileIsNull() {
        assertNull(MestoRepo("sem/mesto", "t", FakeGh(), api = "https://x").getText("dnevnik/нет.parent.json"))
    }
}
