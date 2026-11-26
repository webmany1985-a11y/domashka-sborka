package by.semya.domashka.core.eschools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EschoolsSiteScanTest {
    private val html = """<html><head><script type="module" crossorigin src="/assets/index-AbC1.js"></script>
        <link rel="modulepreload" href="/assets/vendor-9x.js"><script src="https://cdn.example.com/x.js"></script></head></html>"""

    @Test fun scriptsOfThePageOnlyFromTheSite() {
        assertEquals(
            listOf("https://diary.e-schools.by/assets/index-AbC1.js", "https://diary.e-schools.by/assets/vendor-9x.js"),
            EschoolsSiteScan.scripts(html),
        )
    }

    @Test fun lazyChunksAreFound() {
        val js = """const a=()=>import("./Schedule-k2.js"),b="assets/Bells-77.js";"""
        assertEquals(
            listOf("https://diary.e-schools.by/assets/Schedule-k2.js", "https://diary.e-schools.by/assets/Bells-77.js"),
            EschoolsSiteScan.chunks(js, "https://diary.e-schools.by/assets/index-AbC1.js"),
        )
    }

    @Test fun apiPathsWithPlaceholdersButNotStaticFiles() {
        val js = "get(`/education/diary/schools/\${e}/classes/\${t.id}/bells`);get(\"/education/diary/time_activities\");" +
            "x=\"/assets/logo.svg\";y='hello world';z=\"text/plain\""
        val paths = EschoolsSiteScan.apiPaths(js)
        assertEquals(listOf("/education/diary/schools/\${}/classes/\${}/bells", "/education/diary/time_activities"), paths)
    }

    @Test fun idsFromCapturedUrlsAndFill() {
        val ids = EschoolsSiteScan.ids(
            listOf("https://diary.e-schools.by/api/v1/education/diary/schools/S1/classes/C1/students/P1/lessons?week_activity_uuid=W1"),
        )
        assertEquals(EschoolsSiteScan.Ids("S1", "C1", "P1", "W1"), ids)
        assertEquals(
            "https://diary.e-schools.by/api/v1/education/diary/schools/S1/classes/C1/bells",
            EschoolsSiteScan.fill("/education/diary/schools/\${}/classes/\${}/bells", ids),
        )
        assertEquals(
            "https://diary.e-schools.by/api/v1/education/diary/schools/S1/classes/C1/students/P1/schedule?week_activity_id=W1",
            EschoolsSiteScan.fill("/api/v1/education/diary/schools/\${}/classes/\${}/students/\${}/schedule?week_activity_id=\${}", ids),
        )
        // Подстановка, которой нечем заполнить, — адрес не запрашивается
        assertNull(EschoolsSiteScan.fill("/education/subjects/\${}/teachers", ids))
        assertNull(EschoolsSiteScan.fill("/education/diary/schools/\${}/classes/\${}/bells", EschoolsSiteScan.Ids()))
    }

    @Test fun onlySafeSectionsAreWanted() {
        assertTrue(EschoolsSiteScan.wanted("/education/diary/schools/\${}/bells"))
        assertTrue(EschoolsSiteScan.wanted("/education/diary/educational_subjects"))
        assertFalse(EschoolsSiteScan.wanted("/admin/auth/logout"))
        assertFalse(EschoolsSiteScan.wanted("/education/diary/subjects/delete"))
        assertFalse(EschoolsSiteScan.wanted("/admin/schools/parents"))
    }

    @Test fun scanSiteFollowsChunksAndCollectsPaths() = runBlocking {
        val files = mapOf(
            "https://diary.e-schools.by/" to html,
            "https://diary.e-schools.by/assets/index-AbC1.js" to """import("./Schedule-k2.js");get("/admin/auth/me")""",
            "https://diary.e-schools.by/assets/Schedule-k2.js" to "get(`/education/diary/schools/\${s}/bells`)",
        )
        val http = object : EschoolsHttp {
            override suspend fun send(request: EschoolsRequest): EschoolsResponse {
                assertFalse(request.headers.containsKey("Authorization"))
                val body = files[request.url] ?: return EschoolsResponse(404, emptyMap(), "")
                return EschoolsResponse(200, emptyMap(), body)
            }
        }
        val scan = EschoolsProbe(http).scanSite()
        assertEquals(listOf("/admin/auth/me", "/education/diary/schools/\${}/bells"), scan.paths)
        assertEquals(2, scan.scripts)
        assertEquals(1, scan.failed) // vendor-9x.js — 404
    }

    @Test fun replaySkipsUrlsThatAreNotValidUris() = runBlocking {
        val asked = ArrayList<String>()
        val http = object : EschoolsHttp {
            override suspend fun send(request: EschoolsRequest): EschoolsResponse {
                asked += request.url
                return EschoolsResponse(200, emptyMap(), "{}")
            }
        }
        val got = EschoolsProbe(http).replay(
            listOf("https://diary.e-schools.by/api/v1/a?x=\${}", "https://diary.e-schools.by/api/v1/b"), "T",
        )
        assertEquals(listOf("https://diary.e-schools.by/api/v1/b"), asked)
        assertEquals(1, got.size)
    }

    @Test fun idsFromLiveLessonsAndClassesBodies() {
        // Форма живых ответов lessons и classes (журнал с телефона 28.10.2026), номера заменены
        val lessons = """[{"day_of_week":1,"date":1792962000000,"slots":[
            {"lesson_uuid":"L1","subject_id":"S1","subject_title":"Биология","teacher_id":"T1","has_attachments_or_links":false},
            {"lesson_uuid":"L2","subject_id":"S2","subject_title":"Английский язык","teacher_id":"T2","has_attachments_or_links":true,
             "lesson_mark":{"mark":"9","kind":"SINGLE","comment":"","author":"T2"}}]}]"""
        val classes = """[{"uuid":"C","label":"В","level":8,"class_number":"8В"}]"""
        val ids = EschoolsSiteScan.fromBodies(EschoolsSiteScan.Ids(school = "SC", clazz = "C", student = "ST"), listOf(lessons, classes, "не json"))
        assertEquals(listOf("L2"), ids.lessons)
        assertEquals(listOf("T1", "T2"), ids.teachers)
        assertEquals(listOf("S1", "S2"), ids.subjects)
        assertEquals("8", ids.level)
    }

    @Test fun fillAllExpandsNamedAndPositionalSlots() {
        val ids = EschoolsSiteScan.Ids(school = "SC", clazz = "C", student = "ST", level = "8", lessons = listOf("L2"), teachers = listOf("T1", "T2"))
        assertEquals(
            listOf("https://diary.e-schools.by/api/v1/education/diary/schools/SC/classes/C/students/ST/lessons/L2/attachments_and_links"),
            EschoolsSiteScan.fillAll("/education/diary/schools/{school_uuid}/classes/{class_uuid}/students/{student}/lessons/{lesson_uuid}/attachments_and_links", ids),
        )
        assertEquals(
            listOf(
                "https://diary.e-schools.by/api/v1/education/diary/schools/SC/employees/T1/fio",
                "https://diary.e-schools.by/api/v1/education/diary/schools/SC/employees/T2/fio",
            ),
            EschoolsSiteScan.fillAll("/education/diary/schools/{school_uuid}/employees/{employee_uuid}/fio", ids),
        )
        assertEquals(
            listOf("https://diary.e-schools.by/api/v1/education/diary/schools/SC/levels/8/timetables/whole"),
            EschoolsSiteScan.fillAll("/education/diary/schools/\${}/levels/\${}/timetables/whole", ids),
        )
        assertEquals(5, EschoolsSiteScan.fillAll("/education/diary/schools/{school_uuid}/classes/{class_uuid}/students/{student}/diary_signatures/final/activities/{period}", ids).size)
        // Номера нет — адрес не запрашивается
        assertTrue(EschoolsSiteScan.fillAll("/education/diary/schools/{school_uuid}/subjects/{subject_uuid}", ids).isEmpty())
        assertTrue(EschoolsSiteScan.fillAll("/institution/schools/{org_id}/students/{profile_id}", ids).isEmpty())
    }

    @Test fun wantedAllTakesParentSectionsOnly() {
        assertTrue(EschoolsSiteScan.wantedAll("/education/diary/schools/{school_uuid}/employees/{employee_uuid}/fio"))
        assertTrue(EschoolsSiteScan.wantedAll("/library/diary/schools/{school_uuid}/students/{student}/payments/billing"))
        assertFalse(EschoolsSiteScan.wantedAll("/education/journal/schools/{school_uuid}/lessons/{lesson_uuid}/marks"))
        assertFalse(EschoolsSiteScan.wantedAll("/education/journal/schools/{school_uuid}/classes/{class_uuid}/master_messages/{uuid}/dt_update/{version}"))
        assertFalse(EschoolsSiteScan.wantedAll("/admin/auth/logout"))
    }
}
