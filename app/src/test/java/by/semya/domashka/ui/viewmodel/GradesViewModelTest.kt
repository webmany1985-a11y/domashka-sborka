package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryMergeResult
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.eschools.EschoolsException
import by.semya.domashka.core.eschools.SchoolsSync
import by.semya.domashka.core.eschools.SchoolsSyncResult
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

/** Задача 2026-10-22-domashka-ocenki. «Сегодня» — 21.10.2026 (I четверть 2026/27). */
class GradesViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    private fun mark(id: String, date: String, subj: Subject, mark: String) =
        DiaryEntry(id, date, subj, subj.title, "", null, null, DiarySource.SCHOOLS_BY, 1L, lessonNumber = 1, mark = mark)

    private class FakeSync(val fail: Exception? = null) : SchoolsSync {
        val weeks = mutableListOf<String>()
        override suspend fun syncWeek(pupilId: String, anyDayIso: String): SchoolsSyncResult {
            weeks += anyDayIso
            fail?.let { throw it }
            return SchoolsSyncResult(lessons = 5, merge = DiaryMergeResult(0, 0))
        }
    }

    private val diaries = mapOf(
        "1" to FakeDiaryStore(
            listOf(
                mark("a", "2026-09-15", Subject.MATH, "9"),
                mark("b", "2026-10-15", Subject.MATH, "7"),
                mark("c", "2026-10-16", Subject.RUSSIAN, "зач"),
                mark("d", "2026-10-16", Subject.RUSSIAN, "10"),
            ),
        ),
        "2" to FakeDiaryStore(),
    )

    private fun vm(sync: SchoolsSync? = null, pupils: FakePupilStore = FakePupilStore()) =
        GradesViewModel(pupils, { diaries.getValue(it) }, sync, io = main.dispatcher, today = { LocalDate.parse("2026-10-21") })

    // 1–2: отметки по предметам, средние, нечисловые не входят
    @Test
    fun ocenki_po_predmetam_i_srednie() {
        val v = vm()
        val s = v.state.value
        assertEquals(1, s.quarter)
        assertEquals(2026, s.schoolYear)
        assertEquals(listOf("Математика", "Русский язык"), s.period.subjects.map { it.subject })
        assertEquals(8.0, s.period.subjects[0].average!!, 1e-9)
        assertEquals(10.0, s.period.subjects[1].average!!, 1e-9)
        assertEquals((9 + 7 + 10) / 3.0, s.period.average!!, 1e-9)
        v.selectQuarter(2)
        assertTrue(v.state.value.period.isEmpty)
        v.selectQuarter(null)
        assertEquals(listOf((9 + 7 + 10) / 3.0, null, null, null), v.state.value.quarterAverages)
    }

    // 1: у другого ученика свои оценки
    @Test
    fun drugoy_uchenik_svoi_ocenki() {
        val pupils = FakePupilStore()
        val v = vm(pupils = pupils)
        runBlocking { pupils.select("2") }
        assertTrue(v.state.value.period.isEmpty)
    }

    // 3: загрузка недель четверти с ходом и итогом
    @Test
    fun zagruzka_ocenok_za_chetvert() {
        val sync = FakeSync()
        val v = vm(sync)
        v.syncPeriod()
        // с понедельника 31.08 (неделя 1 сентября) по неделю 19.10
        assertEquals("2026-08-31", sync.weeks.first())
        assertEquals("2026-10-19", sync.weeks.last())
        assertEquals(8, sync.weeks.size)
        assertNull(v.state.value.progress)
        assertEquals(UiText.Res(by.semya.domashka.R.string.grades_sync_done, listOf(8, 40)), v.state.value.message)
    }

    // 3: ошибка загрузки — понятный текст, загрузка остановлена
    @Test
    fun oshibka_zagruzki_ocenok() {
        val sync = FakeSync(EschoolsException(EschoolsException.Kind.BAD_CREDENTIALS, "Неверный логин или пароль."))
        val v = vm(sync)
        v.syncPeriod()
        assertEquals(1, sync.weeks.size)
        assertEquals(UiText.Raw("Неверный логин или пароль."), v.state.value.error!!.message)
        assertNull(v.state.value.progress)
    }
}
