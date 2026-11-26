package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.diary.DiaryMergeResult
import by.semya.domashka.core.eschools.EschoolsHttp
import by.semya.domashka.core.eschools.EschoolsProbe
import by.semya.domashka.core.eschools.EschoolsRequest
import by.semya.domashka.core.eschools.EschoolsResponse
import by.semya.domashka.core.eschools.SchoolsSync
import by.semya.domashka.core.eschools.SchoolsSyncResult
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalSink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EschoolsRecorderViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private val journal = ArrayList<JournalEntry>()
    private val http = object : EschoolsHttp {
        override suspend fun send(request: EschoolsRequest) =
            EschoolsResponse(200, emptyMap(), """{"profile_id":777,"token":"SECRET-TOKEN-1","bells":[{"number":1,"start":"08:00","end":"08:45"}]}""")
    }

    private fun vm(secrets: FakePupilSecrets, sync: SchoolsSync? = null) = EschoolsRecorderViewModel(
        FakePupilStore(), secrets, sync, EschoolsProbe(http), JournalSink { journal += it }, io = main.dispatcher, clock = { 1L },
    )

    @Test
    fun zapis_otvetov_v_zhurnal_bez_sekretov() {
        val secrets = FakePupilSecrets().apply { saveSchoolsToken("1", "SECRET-TOKEN-1"); saveSchoolsPassword("1", "parol-123") }
        val v = vm(secrets)
        v.onRequest("https://diary.e-schools.by/api/v1/education/diary/bells?x=1")
        v.onRequest("https://diary.e-schools.by/api/v1/education/diary/bells?x=1")
        v.onRequest("https://diary.e-schools.by/static/main.js")
        v.onRequest("https://diary.e-schools.by/api/v1/auth/login/parent")
        assertEquals(1, v.state.value.urls.size)
        v.save()
        assertEquals(listOf("Окно сайта e-schools", "Адреса разделов e-schools", "Обмен e-schools"), journal.map { it.operation })
        val e = journal.last()
        assertTrue(e.request.contains("/api/v1/education/diary/bells"))
        assertTrue(e.response!!.contains("08:45"))
        assertFalse(e.response!!.contains("SECRET-TOKEN-1"))
        assertFalse(e.response!!.contains("777"))
    }

    @Test
    fun bez_tokena_vhod_cherez_zagruzku_nedeli() {
        val secrets = FakePupilSecrets()
        var synced = 0
        val sync = object : SchoolsSync {
            override suspend fun syncWeek(pupilId: String, anyDayIso: String): SchoolsSyncResult {
                synced++
                secrets.saveSchoolsToken(pupilId, "NEW-TOKEN-XYZ")
                return SchoolsSyncResult(0, DiaryMergeResult(0, 0))
            }
        }
        val v = vm(secrets, sync)
        v.onRequest("https://diary.e-schools.by/api/v1/education/diary/timetable")
        v.save()
        assertEquals(1, synced)
        assertEquals(1, journal.count { it.operation == "Обмен e-schools" })
    }

    @Test
    fun net_ni_tokena_ni_vhoda() {
        val v = vm(FakePupilSecrets())
        v.onRequest("https://diary.e-schools.by/api/v1/education/diary/timetable")
        v.save()
        assertNotNull(v.state.value.error)
        assertTrue(journal.isEmpty())
    }

    @Test
    fun adresa_razdelov_iz_koda_sajta_zaprashivayutsya_s_nomerami_iz_pojmannyh() {
        val asked = ArrayList<String>()
        val site = object : EschoolsHttp {
            override suspend fun send(request: EschoolsRequest): EschoolsResponse {
                asked += request.url
                val body = when (request.url) {
                    "https://diary.e-schools.by/" -> """<script type="module" src="/assets/index-1.js"></script>"""
                    "https://diary.e-schools.by/assets/index-1.js" ->
                        "a=`/education/diary/schools/\${s}/classes/\${c}/bells`;b=`/admin/auth/logout`"
                    else -> """{"ok":1}"""
                }
                return EschoolsResponse(200, emptyMap(), body)
            }
        }
        val secrets = FakePupilSecrets().apply { saveSchoolsToken("1", "T") }
        val v = EschoolsRecorderViewModel(
            FakePupilStore(), secrets, null, EschoolsProbe(site), JournalSink { journal += it }, io = main.dispatcher, clock = { 1L },
        )
        v.onRequest("https://diary.e-schools.by/api/v1/education/diary/schools/S1/classes/C1/students/P1/lessons?week_activity_uuid=W1")
        v.save()
        assertTrue(asked.contains("https://diary.e-schools.by/api/v1/education/diary/schools/S1/classes/C1/bells"))
        assertFalse(asked.any { it.contains("logout") })
        assertTrue(journal.first { it.operation == "Адреса разделов e-schools" }.response!!.contains("/bells"))
        assertEquals(2, journal.count { it.operation == "Обмен e-schools" })
    }

    @Test
    fun nepredvidennyj_sboj_v_zhurnal_s_tipom_i_oshibki_stranicy_tozhe() {
        val bad = object : EschoolsHttp {
            override suspend fun send(request: EschoolsRequest): EschoolsResponse = throw IllegalStateException("plохо")
        }
        val secrets = FakePupilSecrets().apply { saveSchoolsToken("1", "T") }
        val v = EschoolsRecorderViewModel(
            FakePupilStore(), secrets, null, EschoolsProbe(bad), JournalSink { journal += it }, io = main.dispatcher, clock = { 1L },
            webInfo = { "com.google.android.webview 120" },
        )
        v.onPageError("Консоль ERROR: x is not a function")
        v.onRequest("https://diary.e-schools.by/api/v1/education/diary/timetable")
        v.save()
        assertNotNull(v.state.value.error)
        assertTrue(journal.first { it.operation == "Окно сайта e-schools" }.response!!.contains("is not a function"))
        val err = journal.last()
        assertEquals("Запись обмена e-schools", err.operation)
        assertTrue(err.error!!.contains("IllegalStateException"))
        assertTrue(err.request.contains("webview 120"))
    }
}
