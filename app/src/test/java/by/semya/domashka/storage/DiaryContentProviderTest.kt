package by.semya.domashka.storage

import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryLink
import by.semya.domashka.core.diary.DiaryMergeResult
import by.semya.domashka.core.diary.DiaryProviderContract
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.diary.DiaryStoreException
import by.semya.domashka.core.homework.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DiaryContentProviderTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val uri = Uri.parse("content://${DiaryProviderContract.AUTHORITY}/${DiaryProviderContract.PATH}")

    private fun entry(id: String, date: String, subject: Subject, text: String, checked: Boolean = false, name: String = subject.title) =
        DiaryEntry(id, date, subject, name, text, source = DiarySource.MANUAL, createdAt = 0, checked = checked)

    private class FakeStore(val entries: List<DiaryEntry>, val fail: Boolean = false) : DiaryStore {
        override suspend fun load(): List<DiaryEntry> = if (fail) throw DiaryStoreException("битый файл") else entries
        override suspend fun put(entry: DiaryEntry) = Unit
        override suspend fun merge(drafts: List<DiaryDraft>, source: DiarySource) = DiaryMergeResult(0, 0)
        override suspend fun update(id: String, transform: (DiaryEntry) -> DiaryEntry): DiaryEntry? = null
        override suspend fun setChecked(id: String, checked: Boolean, outcome: by.semya.domashka.core.homework.TaskOutcome?) = Unit
        override suspend fun delete(id: String) = Unit
    }

    private fun provider(store: DiaryStore): DiaryContentProvider =
        Robolectric.buildContentProvider(DiaryContentProvider::class.java)
            .create(DiaryProviderContract.AUTHORITY).get().apply {
                storeOverride = store
                todayOverride = LocalDate.parse("2026-10-12")
            }

    @Test
    fun queryReturnsTodayAndLaterSortedByDay() {
        provider(
            FakeStore(
                listOf(
                    entry("1", "2026-10-13", Subject.RUSSIAN, "упр. 12"),
                    entry("2", "2026-10-11", Subject.MATH, "вчерашнее"),
                    entry("3", "2026-10-12", Subject.MATH, "с. 34, № 5", checked = true),
                    entry("4", "2026-10-13", Subject.OTHER, "рисунок", name = "Человек и мир"),
                    entry("5", "2026-10-12", Subject.READING, "с. 20 читать"),
                ),
            ),
        )
        // Через ContentResolver — как обратится JARVIS
        val rows = mutableListOf<List<Any>>()
        context.contentResolver.query(uri, null, null, null, null)!!.use { c ->
            assertEquals(
                listOf(
                    DiaryProviderContract.COL_DATE, DiaryProviderContract.COL_SUBJECT,
                    DiaryProviderContract.COL_TEXT, DiaryProviderContract.COL_CHECKED,
                    DiaryProviderContract.COL_PUPIL_ID, DiaryProviderContract.COL_PUPIL,
                    DiaryProviderContract.COL_OUTCOME, DiaryProviderContract.COL_MARK, DiaryProviderContract.COL_LESSON,
                ),
                c.columnNames.toList(),
            )
            while (c.moveToNext()) {
                rows += listOf(
                    c.getString(c.getColumnIndexOrThrow(DiaryProviderContract.COL_DATE)),
                    c.getString(c.getColumnIndexOrThrow(DiaryProviderContract.COL_SUBJECT)),
                    c.getString(c.getColumnIndexOrThrow(DiaryProviderContract.COL_TEXT)),
                    c.getInt(c.getColumnIndexOrThrow(DiaryProviderContract.COL_CHECKED)),
                )
            }
        }
        assertEquals(
            listOf(
                listOf("2026-10-12", "Математика", "с. 34, № 5", 1),
                listOf("2026-10-12", "Литературное чтение", "с. 20 читать", 0),
                listOf("2026-10-13", "Русский язык", "упр. 12", 0),
                listOf("2026-10-13", "Человек и мир", "рисунок", 0),
            ),
            rows,
        )
    }

    @Test
    fun emptyDiaryGivesEmptyCursor() {
        provider(FakeStore(emptyList()))
        context.contentResolver.query(uri, null, null, null, null)!!.use { assertEquals(0, it.count) }
    }

    @Test
    fun storeFailureGivesNullNotEmpty() {
        provider(FakeStore(emptyList(), fail = true))
        assertNull(context.contentResolver.query(uri, null, null, null, null))
    }

    @Test
    fun unknownPathGivesNull() {
        val p = provider(FakeStore(emptyList()))
        assertNull(p.query(Uri.parse("content://${DiaryProviderContract.AUTHORITY}/drugoe"), null, null, null, null))
    }

    @Test
    fun writesAreRejected() {
        val p = provider(FakeStore(emptyList()))
        listOf<() -> Unit>(
            { p.insert(uri, ContentValues()) },
            { p.update(uri, ContentValues(), null, null) },
            { p.delete(uri, null, null) },
        ).forEach {
            try {
                it(); fail("запись должна быть запрещена")
            } catch (_: UnsupportedOperationException) {
            }
        }
    }

    @Test
    fun manifestDeclaresReadOnlyExportedProviderWithPermission() {
        val info = context.packageManager.getProviderInfo(
            ComponentName(context, DiaryContentProvider::class.java), PackageManager.GET_META_DATA,
        )
        assertEquals(DiaryProviderContract.AUTHORITY, info.authority)
        assertTrue(info.exported)
        assertEquals(DiaryProviderContract.PERMISSION, info.readPermission)
        assertNull(info.writePermission)

        val perm = context.packageManager.getPermissionInfo(DiaryProviderContract.PERMISSION, 0)
        assertEquals(android.content.pm.PermissionInfo.PROTECTION_NORMAL, perm.protection)
    }

    @Test
    fun deepLinkResolvesToMainActivity() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(DiaryLink.build(Subject.MATH, check = true)))
            .setPackage(context.packageName)
        val found = context.packageManager.queryIntentActivities(intent, 0)
        assertFalse(found.isEmpty())
        assertNotNull(found.firstOrNull { it.activityInfo.name == "by.semya.domashka.ui.MainActivity" })
    }

    @Test
    fun rowsFunctionKeepsOrderWithinDay() {
        val rows = DiaryProviderRows.rows(
            listOf(
                entry("a", "2026-10-14", Subject.MATH, "второй день"),
                entry("b", "2026-10-13", Subject.BELARUSIAN, "практ. 7"),
                entry("c", "2026-10-13", Subject.MATH, "№ 3"),
            ),
            "2026-10-13",
        )
        assertEquals(listOf("Беларуская мова", "Математика", "Математика"), rows.map { it[1] })
        assertEquals(listOf("практ. 7", "№ 3", "второй день"), rows.map { it[2] })
    }

    @Test
    fun twoPupilsWithNameOutcomeMarkAndNoLessonOnlyRows() {
        val p = provider(FakeStore(emptyList()))
        val mark = by.semya.domashka.core.pupil.Pupil(by.semya.domashka.core.pupil.Pupil.FIRST_ID, "Иван")
        val anna = by.semya.domashka.core.pupil.Pupil("abc-1", "Анна", "1 «А»")
        p.pupilsOverride = listOf(
            mark to FakeStore(listOf(
                entry("m1", "2026-10-13", Subject.MATH, "№ 5", checked = true)
                    .copy(outcome = by.semya.domashka.core.homework.TaskOutcome.DONE_WITH_MISTAKES, mark = "8", lessonNumber = 2),
            )),
            anna to FakeStore(listOf(
                entry("s1", "2026-10-12", Subject.RUSSIAN, "упр. 3"),
                entry("s2", "2026-10-12", Subject.OTHER, "", name = "Физкультура").copy(lessonNumber = 4, mark = "9"),
            )),
        )
        val rows = mutableListOf<List<Any?>>()
        context.contentResolver.query(uri, null, null, null, null)!!.use { c ->
            fun s(col: String) = c.getColumnIndexOrThrow(col).let { if (c.isNull(it)) null else c.getString(it) }
            while (c.moveToNext()) rows += listOf(
                s(DiaryProviderContract.COL_DATE), s(DiaryProviderContract.COL_PUPIL_ID), s(DiaryProviderContract.COL_PUPIL),
                s(DiaryProviderContract.COL_TEXT), s(DiaryProviderContract.COL_OUTCOME), s(DiaryProviderContract.COL_MARK),
                s(DiaryProviderContract.COL_LESSON),
            )
        }
        assertEquals(
            listOf(
                listOf("2026-10-12", "abc-1", "Анна", "упр. 3", null, null, null),
                listOf("2026-10-13", "1", "Иван", "№ 5", "DONE_WITH_MISTAKES", "8", "2"),
            ),
            rows,
        )
    }

    @Test
    fun uchenikiPathListsAllPupilsEvenWhenDiaryIsBroken() {
        val p = Robolectric.buildContentProvider(DiaryContentProvider::class.java)
            .create(DiaryProviderContract.AUTHORITY).get().apply {
                pupilsOverride = listOf(
                    by.semya.domashka.core.pupil.Pupil("1", "Иван") to FakeStore(emptyList(), fail = true),
                    by.semya.domashka.core.pupil.Pupil("p2", "Анна") to FakeStore(emptyList()),
                )
            }
        val pupilsUri = Uri.parse("content://${DiaryProviderContract.AUTHORITY}/${DiaryProviderContract.PATH_PUPILS}")
        val c = p.query(pupilsUri, null, null, null, null)!!
        assertEquals(listOf("uchenik_id", "uchenik"), c.columnNames.toList())
        val rows = ArrayList<Pair<String, String>>()
        while (c.moveToNext()) rows += c.getString(0) to c.getString(1)
        assertEquals(listOf("1" to "Иван", "p2" to "Анна"), rows)
        try { p.insert(pupilsUri, ContentValues()); fail() } catch (e: UnsupportedOperationException) { }
        try { p.delete(pupilsUri, null, null); fail() } catch (e: UnsupportedOperationException) { }
    }

    // ---- кто может читать

    private val pupilsUri = Uri.parse("content://${DiaryProviderContract.AUTHORITY}/${DiaryProviderContract.PATH_PUPILS}")
    private val ownUid: Int get() = android.os.Process.myUid()

    private fun callerProvider(uid: Int, pkg: String?, signers: Set<String> = emptySet()): DiaryContentProvider =
        provider(FakeStore(listOf(entry("1", "2026-10-12", Subject.MATH, "с. 34")))).apply {
            callerOverride = uid to pkg
            signersOverride = { signers }
        }

    private fun denied(p: DiaryContentProvider) {
        for (u in listOf(uri, pupilsUri)) {
            try {
                p.query(u, null, null, null, null); fail("чужому приложению дневник не отдаётся: $u")
            } catch (_: SecurityException) {
            }
        }
    }

    private fun allowed(p: DiaryContentProvider) {
        for (u in listOf(uri, pupilsUri)) p.query(u, null, null, null, null)!!.use { assertEquals(1, it.count) }
    }

    @Test
    fun foreignPackageIsRefusedOnBothPaths() {
        denied(callerProvider(10123, "com.evil.reader", setOf(DiaryCallerPolicy.JARVIS_CERT_SHA256)))
        denied(callerProvider(10123, null))
    }

    @Test
    fun jarvisNameWithForeignSignatureIsRefused() {
        denied(callerProvider(10123, DiaryCallerPolicy.JARVIS_PACKAGE, setOf("00".repeat(32))))
        denied(callerProvider(10123, DiaryCallerPolicy.JARVIS_PACKAGE, emptySet()))
    }

    @Test
    fun jarvisWithItsSignatureIsAllowed() {
        // пакет в PackageManager теста не установлен, поэтому uid-принадлежность задаётся установкой ниже
        val pm = org.robolectric.Shadows.shadowOf(context.packageManager)
        val info = android.content.pm.PackageInfo().apply { packageName = DiaryCallerPolicy.JARVIS_PACKAGE; applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = DiaryCallerPolicy.JARVIS_PACKAGE } }
        pm.installPackage(info)
        pm.setPackagesForUid(10123, DiaryCallerPolicy.JARVIS_PACKAGE)
        allowed(callerProvider(10123, DiaryCallerPolicy.JARVIS_PACKAGE, setOf(DiaryCallerPolicy.JARVIS_CERT_SHA256)))
    }

    @Test
    fun rootShellAndOwnUidAreAllowed() {
        allowed(callerProvider(0, null))
        allowed(callerProvider(2000, null))
        allowed(callerProvider(ownUid, null))
    }

    @Test
    fun policyIsAStrictAllowList() {
        val ok = DiaryCallerPolicy.JARVIS_CERT_SHA256
        val j = DiaryCallerPolicy.JARVIS_PACKAGE
        assertTrue(DiaryCallerPolicy.isAllowed(10123, 10200, j, listOf(j), setOf(ok.uppercase())))
        // чужой uid, подпись JARVIS чужого пакета
        assertFalse(DiaryCallerPolicy.isAllowed(10123, 10200, "com.x", listOf("com.x"), setOf(ok)))
        // имя JARVIS заявлено, но uid принадлежит другому пакету
        assertFalse(DiaryCallerPolicy.isAllowed(10123, 10200, j, listOf("com.x"), setOf(ok)))
        // соседние uid не root и не shell
        assertFalse(DiaryCallerPolicy.isAllowed(1, 10200, null, emptyList(), emptySet()))
        assertFalse(DiaryCallerPolicy.isAllowed(1000, 10200, null, emptyList(), emptySet()))
        assertFalse(DiaryCallerPolicy.isAllowed(2001, 10200, null, emptyList(), emptySet()))
        assertEquals(64, ok.length)
    }

    @Test
    @Config(sdk = [33])
    fun signerDigestsFromSigningInfoOnApi33() = checkSignerDigests()

    @Test
    @Config(sdk = [27])
    fun signerDigestsFromSignaturesOnApi27() = checkSignerDigests()

    private fun checkSignerDigests() {
        val sig = android.content.pm.Signature(byteArrayOf(1, 2, 3, 4, 5))
        val info = android.content.pm.PackageInfo().apply {
            packageName = "com.test.signed"
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.test.signed" }
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                val si = android.content.pm.SigningInfo()
                org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowSigningInfo>(si).setSignatures(arrayOf(sig))
                signingInfo = si
            } else {
                @Suppress("DEPRECATION")
                signatures = arrayOf(sig)
            }
        }
        org.robolectric.Shadows.shadowOf(context.packageManager).installPackage(info)
        val expected = java.security.MessageDigest.getInstance("SHA-256").digest(byteArrayOf(1, 2, 3, 4, 5))
            .joinToString("") { "%02x".format(it) }
        assertEquals(setOf(expected), DiaryContentProvider.signerDigests(context.packageManager, "com.test.signed"))
        assertEquals(emptySet<String>(), DiaryContentProvider.signerDigests(context.packageManager, "com.test.absent"))
    }
}
