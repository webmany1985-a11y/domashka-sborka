package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.diary.DiaryLink
import by.semya.domashka.core.diary.DiaryRequest
import by.semya.domashka.core.homework.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Дневник: группировка по дням и выбор задания для ссылки JARVIS (критерии 1 и 6). */
class DiaryLogicTest {
    private val today = "2026-10-12" // понедельник

    @Test
    fun dni_gruppiruyutsya_segodnya_zavtra_dalshe_proshedshie_v_konce() {
        val entries = listOf(
            diaryEntry("a", "2026-10-09"),
            diaryEntry("b", "2026-10-14"),
            diaryEntry("c", "2026-10-12", Subject.RUSSIAN),
            diaryEntry("d", "2026-10-12"),
            diaryEntry("e", "2026-10-13"),
            diaryEntry("f", "2026-10-02"),
        )
        val days = DiaryDays.group(entries, today)
        assertEquals(listOf("2026-10-12", "2026-10-13", "2026-10-14", "2026-10-09", "2026-10-02"), days.map { it.date })
        assertEquals(
            listOf(DiaryBucket.TODAY, DiaryBucket.TOMORROW, DiaryBucket.LATER, DiaryBucket.PAST, DiaryBucket.PAST),
            days.map { it.bucket },
        )
        assertEquals(listOf("c", "d"), days.first().entries.map { it.id })
    }

    @Test
    fun vybor_pervoe_neproverennoe_na_blizhaishiy_den() {
        val entries = listOf(
            diaryEntry("old", "2026-10-09"),
            diaryEntry("done", "2026-10-12", checked = true),
            diaryEntry("rus", "2026-10-12", Subject.RUSSIAN, createdAt = 2),
            diaryEntry("math2", "2026-10-13", createdAt = 3),
            diaryEntry("math3", "2026-10-13", createdAt = 4),
        )
        assertEquals("rus", DiaryLaunchPlan.pick(entries, null, today)?.id)
        assertEquals("math2", DiaryLaunchPlan.pick(entries, Subject.MATH, today)?.id)
        assertNull(DiaryLaunchPlan.pick(entries, Subject.READING, today))
    }

    @Test
    fun vybor_ne_beret_proshedshie_i_proverennye() {
        val entries = listOf(diaryEntry("old", "2026-10-09"), diaryEntry("done", "2026-10-13", checked = true))
        assertNull(DiaryLaunchPlan.pick(entries, null, today))
    }

    @Test
    fun ssylka_proverka_otkryvaet_zadanie_inache_dnevnik_s_soobscheniem() {
        val entries = listOf(diaryEntry("m", "2026-10-13"))
        assertEquals(
            DiaryLaunchTarget.Check("m"),
            DiaryLaunchPlan.resolve(DiaryLink.parse("domashka://dnevnik?predmet=math&proverka=1")!!, entries, today),
        )
        assertEquals(
            DiaryLaunchTarget.NothingToCheck,
            DiaryLaunchPlan.resolve(DiaryLink.parse("domashka://dnevnik?predmet=russian&proverka=1")!!, entries, today),
        )
        assertEquals(DiaryLaunchTarget.OpenDiary, DiaryLaunchPlan.resolve(DiaryRequest(Subject.MATH, false), entries, today))
        assertEquals(DiaryLaunchTarget.OpenDiary, DiaryLaunchPlan.resolve(DiaryLink.parse("domashka://dnevnik")!!, emptyList(), today))
    }
}
