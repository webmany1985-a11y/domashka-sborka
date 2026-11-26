package by.semya.domashka.core.update

import by.semya.domashka.core.update.UpdateLogic.Decision
import by.semya.domashka.core.update.UpdateLogic.UpdateException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Разбор выпусков GitHub и выбор сборки (О2, О4, О6).
 *
 * Образцы перенесены из JARVIS. github-releases-jarvis-real.json — настоящий
 * ответ GET /repos/.../releases закрытого репозитория (выпуск jarvis-4);
 * для «Домашки» он чужой. github-releases-real.json — тот же ответ с
 * заменой jarvis- на domashka- (настоящего выпуска «Домашки» ещё нет; после
 * первого выпуска образец стоит заменить живым). github-releases-mixed.json —
 * тот же вид, размноженный: чужое приложение, черновик, выпуск без файла,
 * посторонний тег, чужое имя файла, порядок не по номерам.
 */
class UpdateLogicTest {

    private fun sample(name: String): String =
        javaClass.classLoader!!.getResourceAsStream(name)!!.readBytes().toString(Charsets.UTF_8)

    @Test
    fun `настоящий ответ — один выпуск domashka-4 с файлом`() {
        val releases = UpdateLogic.parseReleases(sample("github-releases-real.json"))
        assertEquals(1, releases.size)
        val r = releases.single()
        assertEquals("domashka-4", r.tag)
        assertEquals(4, r.number)
        assertEquals("domashka-4.apk", r.assetName)
        assertEquals(600172638L, r.assetId)
        assertEquals(60925867L, r.assetSize)
    }

    @Test
    fun `настоящий ответ с выпуском JARVIS — для Домашки выпусков нет`() {
        assertTrue(UpdateLogic.parseReleases(sample("github-releases-jarvis-real.json")).isEmpty())
    }

    @Test
    fun `выпуски других приложений, черновики и выпуски без файла игнорируются`() {
        val releases = UpdateLogic.parseReleases(sample("github-releases-mixed.json"))
        assertEquals(listOf("domashka-9", "domashka-10", "domashka-4"), releases.map { it.tag })
    }

    @Test
    fun `выбирается наибольший номер, а не первый в списке и не лексикографический`() {
        val latest = UpdateLogic.latest(UpdateLogic.parseReleases(sample("github-releases-mixed.json")))
        assertNotNull(latest)
        // domashka-9 в списке раньше, а строка "domashka-9" больше "domashka-10"
        assertEquals("domashka-10", latest!!.tag)
        assertEquals(100L, latest.assetId)
        assertEquals(61_000_000L, latest.assetSize)
    }

    @Test
    fun `выпусков domashka нет — latest равен null`() {
        assertNull(UpdateLogic.latest(UpdateLogic.parseReleases("[]")))
        val onlyForeign = """[{"tag_name":"pravo-1","draft":false,"assets":[{"id":1,"name":"pravo-1.apk","size":5}]}]"""
        assertNull(UpdateLogic.latest(UpdateLogic.parseReleases(onlyForeign)))
    }

    @Test
    fun `сравнение с установленной сборкой`() {
        val latest = UpdateLogic.latest(UpdateLogic.parseReleases(sample("github-releases-real.json")))!!
        assertEquals(Decision.UpToDate(4), UpdateLogic.decide(4, latest))
        assertEquals(Decision.UpToDate(7), UpdateLogic.decide(7, latest))
        assertEquals(Decision.Available(latest), UpdateLogic.decide(3, latest))
        // Локальная сборка без номера (versionCode 1) — обновление предлагается
        assertTrue(UpdateLogic.decide(1, latest) is Decision.Available)
    }

    @Test
    fun `номер из тега`() {
        assertEquals(12, UpdateLogic.tagNumber("domashka-12"))
        assertNull(UpdateLogic.tagNumber("domashka-"))
        assertNull(UpdateLogic.tagNumber("domashka-1a"))
        assertNull(UpdateLogic.tagNumber("domashka-1.2"))
        assertNull(UpdateLogic.tagNumber("domashka-99999999999"))
        assertNull(UpdateLogic.tagNumber("pravo-3"))
        assertNull(UpdateLogic.tagNumber("v4"))
    }

    @Test
    fun `не JSON и не массив — ошибка для человека`() {
        for (bad in listOf("", "<html>", "{\"message\":\"Bad credentials\"}", "[{", "[1,]")) {
            try {
                UpdateLogic.parseReleases(bad)
                fail("ожидалась ошибка для: $bad")
            } catch (e: UpdateException) {
                assertTrue(e.message!!.startsWith("Ответ GitHub"))
            }
        }
    }

    @Test
    fun `тексты ошибок по кодам`() {
        assertTrue(UpdateLogic.httpErrorText(401).contains("неверен или просрочен"))
        assertTrue(UpdateLogic.httpErrorText(403).contains("Нет доступа к репозиторию"))
        assertTrue(UpdateLogic.httpErrorText(404).contains("Нет доступа к репозиторию"))
        assertTrue(UpdateLogic.httpErrorText(503).contains("временно не отвечает"))
        assertTrue(UpdateLogic.httpErrorText(418).contains("418"))
        assertTrue(UpdateLogic.NO_NETWORK.startsWith("Нет сети"))
        assertTrue(UpdateLogic.NO_TOKEN.contains("Токен GitHub не задан"))
        assertTrue(UpdateLogic.NO_RELEASES.contains("нет выпусков"))
    }

    @Test
    fun `проценты хода скачивания`() {
        assertEquals(0, UpdateLogic.percent(10, 0))
        assertEquals(0, UpdateLogic.percent(0, 100))
        assertEquals(50, UpdateLogic.percent(30_462_934, 60_925_867))
        assertEquals(100, UpdateLogic.percent(60_925_867, 60_925_867))
        assertEquals(100, UpdateLogic.percent(200, 100))
    }

    @Test
    fun `редирект только по https`() {
        assertEquals(
            "https://objects.githubusercontent.com/x?sig=1",
            UpdateLogic.redirectTarget(" https://objects.githubusercontent.com/x?sig=1 ")
        )
        assertNull(UpdateLogic.redirectTarget("http://evil.example/x"))
        assertNull(UpdateLogic.redirectTarget(null))
        assertNull(UpdateLogic.redirectTarget(""))
    }

    @Test
    fun `разбор JSON — вложенность, escape, числа, литералы`() {
        val v = MiniJson.parse(
            """ {"a":[1,-2,3.5,1e2,true,false,null],"s":"x\"y\\zЖ\n","o":{}} """
        ) as Map<*, *>
        assertEquals(listOf(1L, -2L, 3.5, 100.0, true, false, null), v["a"])
        assertEquals("x\"y\\zЖ\n", v["s"])
        assertEquals(emptyMap<String, Any?>(), v["o"])
    }

    /** Ветка со сборкой (сборка 62): описание читается, битое и чужое — нет; больший номер из двух источников. */
    @Test fun branchManifest() {
        val b = UpdateLogic.parseBranchManifest("""{"nomer": 62, "fajl": "domashka-62.apk", "razmer": 11820427}""")!!
        assertEquals(62, b.number)
        assertEquals("domashka-62.apk", b.path)
        assertEquals(11820427L, b.assetSize)
        assertNull(UpdateLogic.parseBranchManifest("""{"nomer": 62, "fajl": "domashka-61.apk"}"""))
        assertNull(UpdateLogic.parseBranchManifest("""{"nomer": 0, "fajl": "domashka-0.apk"}"""))
        assertNull(UpdateLogic.parseBranchManifest("не json"))
        assertNull(UpdateLogic.parseBranchManifest(null))
        val old = UpdateLogic.Release("domashka-57", 57, 1L, "domashka-57.apk", 1L)
        assertEquals(b, UpdateLogic.latest(listOf(old, b)))
        assertTrue(UpdateLogic.decide(61, b) is Decision.Available)
        assertTrue(UpdateLogic.decide(62, b) is Decision.UpToDate)
    }

    /** Раздача без ключа (сборка 64): тот же формат, файл — прямым адресом. */
    @Test fun publicManifest() {
        UpdateLogic.publicBase = "https://example.org/razdacha"
        val p = UpdateLogic.parsePublicManifest("""{"nomer": 64, "fajl": "domashka-64.apk", "razmer": 5}""")!!
        assertEquals(64, p.number)
        assertNull(p.path)
        assertEquals(UpdateLogic.publicBase + "/domashka-64.apk", p.url)
        assertTrue(UpdateLogic.publicBase.isNotEmpty())
        assertNull(UpdateLogic.parsePublicManifest("""{"nomer": 64, "fajl": "evil.apk"}"""))
    }
}
