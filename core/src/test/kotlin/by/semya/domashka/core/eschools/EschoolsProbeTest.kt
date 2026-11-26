package by.semya.domashka.core.eschools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EschoolsProbeTest {
    @Test fun replaysOnlyApiGetsWithToken() = runBlocking {
        val seen = ArrayList<EschoolsRequest>()
        val http = object : EschoolsHttp {
            override suspend fun send(request: EschoolsRequest): EschoolsResponse {
                seen += request
                return EschoolsResponse(200, emptyMap(), """{"ok":1}""")
            }
        }
        val got = EschoolsProbe(http).replay(
            listOf(
                "https://diary.e-schools.by/api/v1/education/diary/bells",
                "https://diary.e-schools.by/api/v1/education/diary/bells",
                "https://diary.e-schools.by/api/v1/auth/login/parent",
                "https://diary.e-schools.by/static/app.js",
                "https://evil.example/api/x",
            ),
            "TOKEN",
        )
        assertEquals(1, got.size)
        assertEquals("TOKEN", seen.single().headers["Authorization"])
        assertEquals("GET", seen.single().method)
        assertTrue(EschoolsProbe.isApi("https://diary.e-schools.by/api/v1/x"))
        assertFalse(EschoolsProbe.isReplayable("https://diary.e-schools.by/api/v1/admin/auth/data_for_login/1"))
    }
}
