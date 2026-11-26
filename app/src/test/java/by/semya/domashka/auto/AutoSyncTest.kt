package by.semya.domashka.auto

import by.semya.domashka.core.Language
import by.semya.domashka.core.auto.DiaryChanges
import by.semya.domashka.core.catalog.TextbookEntry
import by.semya.domashka.core.catalog.TextbookPage
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryMergeResult
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.eschools.EschoolsException
import by.semya.domashka.core.eschools.SchoolsSync
import by.semya.domashka.core.eschools.SchoolsSyncResult
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.journal.JournalEntry
import by.semya.domashka.core.journal.JournalSink
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.ui.viewmodel.FakeDiaryStore
import by.semya.domashka.ui.viewmodel.FakeDownloads
import by.semya.domashka.ui.viewmodel.FakePupilSecrets
import by.semya.domashka.ui.viewmodel.FakePupilStore
import by.semya.domashka.ui.viewmodel.FakeShelf
import by.semya.domashka.ui.viewmodel.FakeTextbookSource
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoSyncTest {
    private fun lesson(date: String, subj: String, n: Int, text: String = "", mark: String? = null) =
        DiaryEntry("$date-$n", date, Subject.OTHER, subj, text, null, null, DiarySource.SCHOOLS_BY, 1L, lessonNumber = n, mark = mark)

    @Test
    fun dnevnik_uvedomleniya_i_uchebniki() = runBlocking {
        val pupils = FakePupilStore(Pupil("1", "Иван", className = "2", schoolsLogin = ""), Pupil("2", "Анна", className = "8В", schoolsLogin = "anna"))
        val secrets = FakePupilSecrets().apply { saveSchoolsPassword("2", "p") }
        val anna = FakeDiaryStore(listOf(lesson("2026-10-20", "Химия", 2), lesson("2026-10-22", "Алгебра", 1, "№1")))
        val synced = ArrayList<String>()
        val sync = object : SchoolsSync {
            override suspend fun syncWeek(pupilId: String, anyDayIso: String): SchoolsSyncResult {
                synced += "$pupilId:$anyDayIso"
                if (anyDayIso == "2026-10-22") {
                    anna.entries[0] = lesson("2026-10-20", "Химия", 2, mark = "9")
                    anna.entries += lesson("2026-10-23", "Математика", 3, "№1.339")
                }
                return SchoolsSyncResult(0, DiaryMergeResult(0, 0))
            }
        }
        val catalog = FakeTextbookSource().apply {
            pages = { q ->
                TextbookPage(
                    listOf(
                        TextbookEntry("alg", "Алгебра. 8 класс", "А", 2022, 8, "Русский", Language.RU),
                        TextbookEntry("him", "Химия. 8 класс", "Б", 2022, 8, "Русский", Language.RU),
                        TextbookEntry("bio", "Биология. 8 класс", "В", 2022, 8, "Русский", Language.RU),
                    ),
                    q.page, 0,
                )
            }
        }
        val downloads = FakeDownloads()
        val notified = ArrayList<List<DiaryChanges.Change>>()
        val prefs = object : AutoSyncPrefs {
            val days = HashMap<String, String>()
            override fun lastDaily(pupilId: String) = days[pupilId]
            override fun setLastDaily(pupilId: String, dayIso: String) { days[pupilId] = dayIso }
        }
        val journal = ArrayList<JournalEntry>()
        val auto = AutoSync(
            pupils, secrets, { id -> if (id == "2") anna else FakeDiaryStore() }, sync, catalog, downloads, FakeShelf(),
            ChangeNotifier { _, ch -> notified += ch }, prefs, JournalSink { journal += it }, today = { LocalDate.parse("2026-10-22") },
        )
        val r = auto.run()
        // Иван без логина — пропущен; Анна — текущая и следующая неделя
        assertEquals(listOf("2:2026-10-22", "2:2026-10-29"), synced)
        assertEquals(2, notified.single().size)
        // Учебники: по предметам дневника — химия и алгебра (математика), биологии в дневнике нет
        assertEquals(setOf("alg", "him"), downloads.started.map { it.id }.toSet())
        assertEquals(1, r.pupils)
        // Второй запуск в тот же день — учебники не ищутся заново
        downloads.started.clear()
        auto.run()
        assertTrue(downloads.started.isEmpty())
    }

    @Test
    fun sboj_uchenika_v_zhurnal_ne_ostanavlivaet() = runBlocking {
        val pupils = FakePupilStore(Pupil("1", "Иван", schoolsLogin = "m"), Pupil("2", "Анна", schoolsLogin = "s"))
        val secrets = FakePupilSecrets().apply { saveSchoolsPassword("1", "p"); saveSchoolsPassword("2", "p") }
        val sync = object : SchoolsSync {
            override suspend fun syncWeek(pupilId: String, anyDayIso: String): SchoolsSyncResult {
                if (pupilId == "1") throw EschoolsException(EschoolsException.Kind.NETWORK, "нет связи")
                return SchoolsSyncResult(0, DiaryMergeResult(0, 0))
            }
        }
        val journal = ArrayList<JournalEntry>()
        val auto = AutoSync(
            pupils, secrets, { FakeDiaryStore() }, sync, FakeTextbookSource(), FakeDownloads(), FakeShelf(),
            ChangeNotifier { _, _ -> }, object : AutoSyncPrefs {
                override fun lastDaily(pupilId: String) = "2026-10-22"
                override fun setLastDaily(pupilId: String, dayIso: String) {}
            },
            JournalSink { journal += it }, today = { LocalDate.parse("2026-10-22") },
        )
        val r = auto.run()
        assertEquals(1, r.pupils)
        assertEquals(1, r.failures)
        assertTrue(journal.any { it.error == "нет связи" })
    }

    @Test
    fun obnovlenie_pri_otkrytii_ne_chashche_polchasa() = runBlocking {
        var now = 0L
        var runs = 0
        val sync = object : SchoolsSync {
            override suspend fun syncWeek(pupilId: String, anyDayIso: String): SchoolsSyncResult {
                runs++
                return SchoolsSyncResult(0, DiaryMergeResult(0, 0))
            }
        }
        val secrets = FakePupilSecrets().apply { saveSchoolsPassword("1", "p") }
        val runner = AutoSyncRunner(
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            { n ->
                AutoSync(
                    FakePupilStore(Pupil("1", "Иван", schoolsLogin = "m")), secrets, { FakeDiaryStore() }, sync, FakeTextbookSource(),
                    FakeDownloads(), FakeShelf(), n,
                    object : AutoSyncPrefs {
                        override fun lastDaily(pupilId: String) = "x"
                        override fun setLastDaily(pupilId: String, dayIso: String) {}
                    },
                    JournalSink { }, today = { LocalDate.parse("2026-10-22") },
                )
            },
            clock = { now },
        )
        runner.runIfStale()
        assertEquals(2, runs)
        assertTrue(runner.state.value.finishedAt != null)
        now = 10 * 60 * 1000L
        runner.runIfStale()
        assertEquals(2, runs) // через 10 минут — не повторяется
        now = 31 * 60 * 1000L
        runner.runIfStale()
        assertEquals(4, runs)
    }
}
