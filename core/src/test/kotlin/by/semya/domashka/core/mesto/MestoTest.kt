package by.semya.domashka.core.mesto

import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MestoTest {
    private val home = Point(53.700000, 27.400000) // Примерная, 1
    private val school = Point(53.858400, 27.487800)
    private val rules = WatchRules(home, school, afterLessonsMin = 60, staleMin = 20)
    private val day = LocalDate.of(2026, 10, 29)
    private val t0 = 1_800_000_000_000L
    private val minsk = java.time.ZoneId.of("Europe/Minsk")

    /** Мс эпохи для 13.11.2026 [hhmm] по Минску. */
    private fun nov13(hhmm: String, day: Int = 13): Long =
        java.time.LocalDate.of(2026, 11, day).atTime(LocalTime.parse(hhmm)).atZone(minsk).toInstant().toEpochMilli()

    private fun at(p: Point, min: Long = 0, sentMin: Long = min) =
        Mesto("Иван", p.lat, p.lon, 20f, t0 + min * 60_000, t0 + sentMin * 60_000, 57)

    @Test fun jsonAndPoint() {
        val m = at(home)
        assertEquals(m, MestoJson.decode(MestoJson.encode(m)))
        assertNull(MestoJson.decode("мусор"))
        assertEquals("deti/Иван.json", MestoJson.path(" Иван "))
        assertEquals(home, MestoJson.parsePoint(MestoJson.formatPoint(home)))
        assertNull(MestoJson.parsePoint("95,1"))
        // Приморская — Студенческая деревня ≈ 13,6 км
        assertEquals(13_600.0, Geo.distanceM(home, school), 300.0)
        assertEquals("2,3 км", Geo.describe(2_340.0))
        assertEquals("140 м", Geo.describe(147.0))
    }

    @Test fun schoolToHomeDay() {
        var s = WatchState()
        fun go(m: Mesto, time: String, end: LocalTime? = LocalTime.of(13, 5)): List<WatchEvent> {
            val (n, ev) = Watch.step(s, m, rules, m.sentAt, day, LocalTime.parse(time), end)
            s = n
            return ev
        }
        // первое наблюдение — без событий, только зона
        assertEquals(emptyList<WatchEvent>(), go(at(school, 0), "12:00"))
        assertEquals(true, s.atSchool)
        assertEquals(false, s.atHome)
        assertEquals(listOf(WatchEvent.LeftSchool("Иван")), go(at(Point(53.8530, 27.4878), 70), "13:10"))
        // точка дрожит у дома: 200 м — ещё не «дома» (вход ближе 150 м)
        val near = Point(home.lat + 0.0018, home.lon)
        assertEquals(emptyList<WatchEvent>(), go(at(near, 100), "13:40"))
        assertEquals(listOf(WatchEvent.CameHome("Иван")), go(at(home, 110), "13:50"))
        // дома 200 м — ещё дома (выход дальше 250 м)
        assertEquals(emptyList<WatchEvent>(), go(at(near, 120), "14:00"))
        assertEquals(true, s.atHome)
        // после уроков +60 мин он дома — тревоги нет
        assertEquals(emptyList<WatchEvent>(), go(at(home, 130), "14:10"))
    }

    @Test fun notHomeAfterLessonsOncePerDay() {
        var s = WatchState(atHome = false)
        val far = Point(53.80, 27.45)
        val (s1, e1) = Watch.step(s, at(far), rules, t0, day, LocalTime.of(14, 4), LocalTime.of(13, 5))
        assertEquals(emptyList<WatchEvent>(), e1)
        val (s2, e2) = Watch.step(s1, at(far), rules, t0, day, LocalTime.of(14, 5), LocalTime.of(13, 5))
        assertTrue(e2.single() is WatchEvent.NotHomeAfterLessons)
        assertTrue(Watch.text(e2.single()).startsWith("⚠️ Иван не дома: уроки кончились в 13:05, до дома"))
        val (_, e3) = Watch.step(s2, at(far), rules, t0, day, LocalTime.of(15, 0), LocalTime.of(13, 5))
        assertEquals(emptyList<WatchEvent>(), e3)
        // без расписания на сегодня — не тревожиться
        s = WatchState(atHome = false)
        assertEquals(emptyList<WatchEvent>(), Watch.step(s, at(far), rules, t0, day, LocalTime.of(20, 0), null).second)
    }

    @Test fun noSignalAndBack() {
        val m = at(home, 0, sentMin = 0)
        val (s1, e1) = Watch.step(WatchState(atHome = true), m, rules, t0 + 25 * 60_000, day, LocalTime.NOON, null)
        assertEquals(listOf(WatchEvent.NoSignal("Иван", 25)), e1)
        assertEquals(emptyList<WatchEvent>(), Watch.step(s1, m, rules, t0 + 40 * 60_000, day, LocalTime.NOON, null).second)
        val (s3, e3) = Watch.step(s1, at(home, 41), rules, t0 + 41 * 60_000, day, LocalTime.NOON, null)
        assertEquals(listOf(WatchEvent.SignalBack("Иван")), e3)
        assertFalse(s3.noSignal)
        // состояние переживает перезапуск
        assertEquals(mapOf("Иван" to s3), Watch.decodeState(Watch.encodeState(mapOf("Иван" to s3))))
    }

    @Test fun imprecisePointDoesNotMoveZones() {
        val rough = at(Point(53.80, 27.45)).copy(acc = 1500f)
        val (s, e) = Watch.step(WatchState(atHome = true), rough, rules, rough.sentAt, day, LocalTime.NOON, null)
        assertEquals(emptyList<WatchEvent>(), e)
        assertEquals(true, s.atHome)
    }

    @Test fun repoWritesWithShaAndReadsAll() {
        val calls = ArrayList<String>()
        val files = HashMap<String, Pair<String, String>>() // путь → (sha, json)
        val http = GhHttp { method, url, _, body ->
            calls += "$method $url"
            val path = java.net.URLDecoder.decode(url.substringAfter("/contents/", ""), "UTF-8")
            when {
                url.endsWith("/repos/sem/mesto") -> GhReply(200, "{}")
                method == "GET" && path == "deti" ->
                    if (files.isEmpty()) GhReply(404, "{}")
                    else GhReply(200, files.keys.joinToString(",", "[", "]") { """{"name":"x","path":"$it","type":"file"}""" })
                method == "GET" -> files[path]?.let { (sha, j) ->
                    val b64 = java.util.Base64.getMimeEncoder().encodeToString(j.toByteArray())
                    GhReply(200, """{"sha":"$sha","encoding":"base64","content":"${b64.replace("\r\n", "\\n")}"}""")
                } ?: GhReply(404, "{}")
                method == "PUT" -> {
                    val o = kotlinx.serialization.json.Json.parseToJsonElement(body!!) as kotlinx.serialization.json.JsonObject
                    val sent = (o["sha"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                    if (files[path] != null && sent != files[path]!!.first) GhReply(409, "{}")
                    else {
                        val sha = "s" + (calls.size)
                        val j = String(java.util.Base64.getDecoder().decode((o["content"] as kotlinx.serialization.json.JsonPrimitive).content))
                        files[path] = sha to j
                        GhReply(201, """{"content":{"sha":"$sha"}}""")
                    }
                }
                else -> GhReply(500, "")
            }
        }
        val repo = MestoRepo("sem/mesto", "t", http, api = "https://x")
        assertEquals(MestoRepo.Check.OK, repo.check())
        assertEquals(emptyList<Mesto>(), repo.readAll())
        assertTrue(repo.put(at(home)))
        assertTrue(repo.put(at(school, 2)))
        assertTrue("путь кириллицей кодируется", calls.any { it.contains("/contents/deti/%D0%9C%D0%B0%D1%80%D0%BA.json") })
        // другой телефон переписал файл — sha устарел: перечитать и записать
        files["deti/Иван.json"] = "chuzhoj" to files["deti/Иван.json"]!!.second
        assertTrue(repo.put(at(home, 3)))
        val all = MestoRepo("sem/mesto", "t", http, api = "https://x").readAll()
        assertEquals(listOf(at(home, 3)), all)
    }

    @Test fun lessonsEndFromChildPhoneCountsOnlyForToday() {
        val m = at(home).copy(lessonsEnd = "14:30", lessonsDay = "2026-10-29")
        assertEquals(LocalTime.of(14, 30), LessonsEnd.pick(LocalTime.of(13, 5), m, "2026-10-29"))
        assertEquals(LocalTime.of(13, 5), LessonsEnd.pick(LocalTime.of(13, 5), m, "2026-10-30"))
        assertEquals(LocalTime.of(14, 30), LessonsEnd.pick(null, m, "2026-10-29"))
        assertEquals(LocalTime.of(15, 0), LessonsEnd.pick(LocalTime.of(15, 0), m, "2026-10-29"))
        assertEquals(m, MestoJson.decode(MestoJson.encode(m)))
    }

    @Test fun childTracksOnlyAfterLessonsUntilHome() {
        val end = java.time.LocalTime.of(13, 40)
        val d = "2026-10-29"
        org.junit.Assert.assertEquals(ChildWindow.Mode.Sleep(ChildWindow.BEFORE, java.time.LocalTime.of(13, 30)),
            ChildWindow.decide(java.time.LocalTime.of(10, 0), d, end, null))
        org.junit.Assert.assertEquals(ChildWindow.Mode.Track, ChildWindow.decide(java.time.LocalTime.of(13, 35), d, end, null))
        org.junit.Assert.assertEquals(ChildWindow.Mode.Sleep(ChildWindow.HOME), ChildWindow.decide(java.time.LocalTime.of(14, 30), d, end, d))
        // вчерашний приход домой не считается
        org.junit.Assert.assertEquals(ChildWindow.Mode.Track, ChildWindow.decide(java.time.LocalTime.of(14, 30), d, end, "2026-10-28"))
        org.junit.Assert.assertEquals(ChildWindow.Mode.Sleep(ChildWindow.NO_LESSONS), ChildWindow.decide(java.time.LocalTime.of(14, 30), d, null, null))
        org.junit.Assert.assertEquals(ChildWindow.Mode.Sleep(ChildWindow.LATE), ChildWindow.decide(java.time.LocalTime.of(21, 5), d, end, null))
        val home = Point(53.9, 27.56)
        org.junit.Assert.assertTrue(ChildWindow.atHome(home, Point(53.9005, 27.56), 30f))
        org.junit.Assert.assertFalse(ChildWindow.atHome(home, Point(53.9005, 27.56), 400f))
        org.junit.Assert.assertFalse(ChildWindow.atHome(null, Point(53.9005, 27.56), 30f))
    }

    @Test fun pausedChildIsNotNoSignal() {
        // Сборка 66: выключенное место в силе до утра следующего дня — запись того же дня, проверка через час
        val sent = java.time.ZonedDateTime.of(2026, 10, 29, 11, 0, 0, 0, minsk).toInstant().toEpochMilli()
        val m = Mesto("Иван", 53.9, 27.56, 20f, sent, sent, paused = ChildWindow.HOME)
        val (_, ev) = Watch.step(WatchState(), m, WatchRules(null, null), sent + 60 * 60_000L, java.time.LocalDate.of(2026, 10, 29), java.time.LocalTime.NOON, null, minsk)
        org.junit.Assert.assertTrue(ev.none { it is WatchEvent.NoSignal })
        val (_, ev2) = Watch.step(WatchState(), m.copy(paused = null), WatchRules(null, null), sent + 60 * 60_000L, java.time.LocalDate.of(2026, 10, 29), java.time.LocalTime.NOON, null, minsk)
        org.junit.Assert.assertTrue(ev2.any { it is WatchEvent.NoSignal })
    }

    // ---- Сборка 66: «не приходит информация о месте нахождения Ивана» (13.11.2026) ----

    /** Запись из репозитория семьи 13.11.2026 (deti/Иван.json): место выключено «до конца уроков», уроки до 12:55. */
    private val mark13 = MestoJson.decode(
        """{"name":"Иван","lat":53.7000123,"lon":27.4000456,"acc":28.1,"at":1794543394144,"sentAt":1794543558227,""" +
            """"battery":100,"charging":false,"lessonsEnd":"12:55","lessonsDay":"2026-11-13","paused":"before"}""",
    )!!

    private fun noSignalAt(m: Mesto, nowMs: Long, prev: WatchState = WatchState()): List<WatchEvent.NoSignal> =
        Watch.step(prev, m, WatchRules(home, school), nowMs, LocalDate.of(2026, 11, 13), java.time.Instant.ofEpochMilli(nowMs).atZone(minsk).toLocalTime(), null, minsk)
            .second.filterIsInstance<WatchEvent.NoSignal>()

    @Test fun realRecordOfNov13IsReadAsPausedBeforeLessonsEnd() {
        assertEquals(ChildWindow.BEFORE, mark13.paused)
        assertEquals("07:19", java.time.Instant.ofEpochMilli(mark13.sentAt).atZone(minsk).toLocalTime().toString().take(5))
        // Место должно было включиться в 12:45 (за 10 мин до конца уроков)
        assertEquals(nov13("12:45"), ChildWindow.pauseEndsAt(mark13, minsk))
    }

    @Test fun pausedBeforeLessonsIsQuietOnlyUntilTrackingMustStart() {
        // На уроках молчание законно
        assertTrue(ChildWindow.pauseHolds(mark13, nov13("12:30"), minsk))
        assertEquals(emptyList<WatchEvent.NoSignal>(), noSignalAt(mark13, nov13("12:30")))
        // 12:45 — место должно включиться; 20 мин запаса — ещё не тревога
        assertFalse(ChildWindow.pauseHolds(mark13, nov13("12:45"), minsk))
        assertEquals(emptyList<WatchEvent.NoSignal>(), noSignalAt(mark13, nov13("13:04")))
        // 13:05 — новой записи нет: родителю «не выходит на связь» (до сборки 66 — тишина до вечера)
        val ev = noSignalAt(mark13, nov13("13:05"))
        assertEquals(1, ev.size)
        assertEquals((nov13("13:05") - mark13.sentAt) / 60_000, ev[0].minutes)
        assertTrue(Watch.text(ev[0]).contains("Иван"))
    }

    @Test fun freshRecordAfterLessonsClearsNoSignal() {
        val (s1, _) = Watch.step(WatchState(), mark13, WatchRules(home, school), nov13("13:10"), LocalDate.of(2026, 11, 13), LocalTime.of(13, 10), null, minsk)
        assertTrue(s1.noSignal)
        val fresh = mark13.copy(at = nov13("13:11"), sentAt = nov13("13:11"), paused = null)
        val (s2, ev) = Watch.step(s1, fresh, WatchRules(home, school), nov13("13:12"), LocalDate.of(2026, 11, 13), LocalTime.of(13, 12), null, minsk)
        assertFalse(s2.noSignal)
        assertEquals(listOf<WatchEvent>(WatchEvent.SignalBack("Иван")), ev.filter { it is WatchEvent.SignalBack || it is WatchEvent.NoSignal })
    }

    @Test fun pauseFromYesterdayEndsNextMorning() {
        // 11.11 в 00:01 пришло «до конца уроков» за 11.11, а потом — ничего весь день: тревога к 13:05 того же дня
        val wed = mark13.copy(sentAt = nov13("00:01", 11), at = nov13("00:01", 11), lessonsDay = "2026-11-11")
        assertFalse(Watch.isStale(wed, nov13("12:40", 11), 20, minsk))
        assertTrue(Watch.isStale(wed, nov13("13:05", 11), 20, minsk))
        // «Дома» вечером — молчит законно до 08:00 следующего дня, с 08:20 — нет связи
        val home10 = mark13.copy(sentAt = nov13("21:00", 10), paused = ChildWindow.HOME, lessonsDay = "2026-11-10")
        assertFalse(Watch.isStale(home10, nov13("07:59", 11), 20, minsk))
        assertFalse(Watch.isStale(home10, nov13("08:19", 11), 20, minsk))
        assertTrue(Watch.isStale(home10, nov13("08:20", 11), 20, minsk))
        // «Уроков нет» без конца уроков — так же до утра
        val noLessons = home10.copy(paused = ChildWindow.NO_LESSONS, lessonsEnd = null, lessonsDay = null)
        assertEquals(nov13("08:00", 11), ChildWindow.pauseEndsAt(noLessons, minsk))
        // «до конца уроков» без конца уроков в записи — тоже до утра, а не навсегда
        assertEquals(nov13("08:00", 11), ChildWindow.pauseEndsAt(home10.copy(paused = ChildWindow.BEFORE, lessonsEnd = null), minsk))
    }

    @Test fun notPausedStaleRuleUnchanged() {
        val m = mark13.copy(paused = null, sentAt = nov13("13:00"))
        assertNull(ChildWindow.pauseEndsAt(m, minsk))
        assertFalse(Watch.isStale(m, nov13("13:19"), 20, minsk))
        assertTrue(Watch.isStale(m, nov13("13:20"), 20, minsk))
    }

    @Test fun childPhoneWakesExactlyWhenTrackingMustStart() {
        val before = ChildWindow.decide(LocalTime.of(7, 19), "2026-11-13", LocalTime.of(12, 55), null)
        assertEquals(ChildWindow.Mode.Sleep(ChildWindow.BEFORE, LocalTime.of(12, 45)), before)
        // Утром — проверка не реже чем раз в 15 мин (будильник поднимает и выгруженную службу)
        assertEquals(15 * 60_000L, ChildWindow.nextWakeMs(before, LocalTime.of(7, 19)))
        // В 12:38 — будильник ровно на 12:45, а не через 15 мин
        assertEquals(7 * 60_000L, ChildWindow.nextWakeMs(before, LocalTime.of(12, 38)))
        // Не короче минуты
        assertEquals(60_000L, ChildWindow.nextWakeMs(before, LocalTime.of(12, 44, 50)))
        // В 12:45 — уже следит, проверка раз в минуту
        val track = ChildWindow.decide(LocalTime.of(12, 45), "2026-11-13", LocalTime.of(12, 55), null)
        assertEquals(ChildWindow.Mode.Track, track)
        assertEquals(60_000L, ChildWindow.nextWakeMs(track, LocalTime.of(12, 45)))
        // Дома / вечер / уроков нет — раз в 15 мин, чтобы в новый день прислать новую запись
        assertEquals(15 * 60_000L, ChildWindow.nextWakeMs(ChildWindow.Mode.Sleep(ChildWindow.HOME), LocalTime.of(15, 0)))
        assertEquals(15 * 60_000L, ChildWindow.nextWakeMs(ChildWindow.Mode.Sleep(ChildWindow.BEFORE, LocalTime.of(12, 45)), LocalTime.of(13, 0)))
    }

    // 16.11.2026: телефон ученика на связи каждые 5 мин, а точка — 09:50 (сборка 78)
    @Test fun noFixWhileOnlineAndBack() {
        val old = at(school, 0, sentMin = 20) // точка 20 мин назад, на связи сейчас
        val (s1, e1) = Watch.step(WatchState(), old, rules, t0 + 20 * 60_000, day, LocalTime.NOON, null)
        assertEquals(listOf<WatchEvent>(WatchEvent.NoFix("Иван", 20, false)), e1.filter { it is WatchEvent.NoFix })
        assertTrue(s1.noFix)
        // повторно не напоминает
        assertTrue(Watch.step(s1, at(school, 0, sentMin = 25), rules, t0 + 25 * 60_000, day, LocalTime.NOON, null).second.none { it is WatchEvent.NoFix })
        // свежая точка — «снова определяется»
        val (s3, e3) = Watch.step(s1, at(school, 30), rules, t0 + 30 * 60_000, day, LocalTime.NOON, null)
        assertTrue(e3.contains(WatchEvent.FixBack("Иван")))
        assertFalse(s3.noFix)
        // место выключено законно (до конца уроков) — не тревожить
        assertFalse(Watch.noFix(at(school, 0, sentMin = 60).copy(paused = ChildWindow.BEFORE)))
        // нет связи — только «нет связи», без «не определяется»
        val (_, e5) = Watch.step(WatchState(), old, rules, t0 + 60 * 60_000, day, LocalTime.NOON, null)
        assertTrue(e5.none { it is WatchEvent.NoFix })
        assertTrue(Watch.text(WatchEvent.NoFix("Иван", 20, true)).contains("выключено «Местоположение»"))
    }

    @Test fun oldRecordWithoutLocOffReads() {
        val m = MestoJson.decode("""{"name":"Иван","lat":53.8,"lon":27.5,"acc":48.6,"at":1,"sentAt":2,"paused":null}""")
        assertEquals(false, m?.locOff)
        assertEquals(true, MestoJson.decode(MestoJson.encode(at(home).copy(locOff = true)))?.locOff)
    }

    /** Сборка 91: 18.11.2026 уходила точка 15:40, пока Иван ехал домой — свежую просить, если старше 90 с. */
    @Test fun askFreshAfter90s() {
        val now = 1_763_000_000_000L
        assertTrue(ChildWindow.needFresh(now, null))
        assertFalse(ChildWindow.needFresh(now, now - 60_000))
        assertFalse(ChildWindow.needFresh(now, now - 90_000))
        assertTrue(ChildWindow.needFresh(now, now - 91_000))
        assertTrue(ChildWindow.needFresh(now, now - 40 * 60_000))
    }

    @Test fun fixTimeLabel() {
        val minsk = java.time.ZoneId.of("Europe/Minsk")
        val at = java.time.ZonedDateTime.of(2026, 11, 18, 15, 40, 33, 0, minsk).toInstant().toEpochMilli()
        val sameDay = java.time.ZonedDateTime.of(2026, 11, 18, 16, 10, 0, 0, minsk).toInstant().toEpochMilli()
        val nextDay = java.time.ZonedDateTime.of(2026, 11, 19, 8, 0, 0, 0, minsk).toInstant().toEpochMilli()
        assertEquals("15:40", ChildWindow.fixTime(at, sameDay, minsk))
        assertEquals("18.11 15:40", ChildWindow.fixTime(at, nextDay, minsk))
    }
}
