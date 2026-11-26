package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Сборка 55: задание с фото без даты — к ближайшему уроку предмета по расписанию дневника.
 * Снимок доски `tasks/2026-11-12-domashka-otvet-i-raspoznavanie/vhodyashchie/doska-bez-daty.jpg`.
 * «Сегодня» — среда 11.11.2026; следующий учебный день — четверг 12.11.
 */
class LessonDatesTest {
    private val today = "2026-11-11"
    private val thu = "2026-11-12"
    private val fri = "2026-11-13"
    private val mon = "2026-11-16"

    private fun lesson(date: String, n: Int, subject: Subject, name: String, cancelled: Boolean = false) = DiaryEntry(
        id = "$date-$n", date = date, subject = subject, subjectName = name, text = "", source = DiarySource.SCHOOLS_BY,
        createdAt = 1L, lessonNumber = n, cancelled = cancelled,
    )

    /** Расписание: чт — математика, беларуская мова, классный час; пт — человек и мир, літаратурнае чытанне. */
    private val week = listOf(
        lesson(today, 1, Subject.OTHER, "Человек и мир"), // сегодня — не в счёт
        lesson(thu, 1, Subject.MATH, "Математика"),
        lesson(thu, 2, Subject.BELARUSIAN, "Беларуская мова"),
        lesson(thu, 4, Subject.OTHER, "Классный час"),
        lesson(fri, 1, Subject.OTHER, "Человек и мир (ЧиМ)"),
        lesson(fri, 2, Subject.READING, "Беларуская літаратура (літаратурнае чытанне)"),
        lesson(mon, 1, Subject.MATH, "Математика"),
    )

    private fun draft(subject: Subject, name: String, text: String, date: String = thu, given: Boolean? = false) =
        DiaryDraft(date, subject, name, text, dateGiven = given)

    // К1: снимок доски без даты
    @Test
    fun doska_bez_daty_po_raspisaniyu() {
        val drafts = listOf(
            draft(Subject.MATH, "Математика", "стр. 79 №1,2"),
            draft(Subject.BELARUSIAN, "Беларуская мова", "пр. 170"),
            draft(Subject.READING, "Літаратурнае чытанне", "стар. 57 на памяць"),
            draft(Subject.OTHER, "Человек и мир", "стр. 44–48 отв. на вопр."),
            draft(Subject.OTHER, "Классный час", "—"),
        )
        val out = LessonDates.place(drafts, week, today)
        assertEquals(listOf(thu, thu, fri, fri, thu), out.map { it.date })
        assertEquals(drafts.map { it.text }, out.map { it.text })
    }

    // К2: предмета нет в 7 днях — следующий учебный день
    @Test
    fun predmeta_net_v_raspisanii_ostaetsya_sleduyushchiy_den() {
        val out = LessonDates.place(listOf(draft(Subject.OTHER, "Музыка", "песня")), week, today)
        assertEquals(thu, out.single().date)
    }

    @Test
    fun raspisaniya_net_voobshche() {
        val d = listOf(draft(Subject.OTHER, "Человек и мир", "стр. 44"))
        assertEquals(d, LessonDates.place(d, emptyList(), today))
    }

    @Test
    fun dalshe_semi_dney_ne_smotrit() {
        val far = listOf(lesson("2026-11-19", 1, Subject.OTHER, "Труд")) // через 8 дней
        val out = LessonDates.place(listOf(draft(Subject.OTHER, "Труд", "поделка")), far, today)
        assertEquals(thu, out.single().date)
        val near = listOf(lesson("2026-11-18", 1, Subject.OTHER, "Труд")) // через 7 дней
        assertEquals("2026-11-18", LessonDates.place(listOf(draft(Subject.OTHER, "Труд", "поделка")), near, today).single().date)
    }

    @Test
    fun otmenennyy_urok_ne_v_schet() {
        val list = listOf(
            lesson(thu, 1, Subject.OTHER, "Человек и мир", cancelled = true),
            lesson(fri, 1, Subject.OTHER, "Человек и мир"),
        )
        assertEquals(fri, LessonDates.place(listOf(draft(Subject.OTHER, "Человек и мир", "стр. 44")), list, today).single().date)
    }

    @Test
    fun zadanie_bez_uroka_dnevnika_ne_raspisanie() {
        // запись с заданием, но без № урока (вписана вручную) — не урок расписания
        val manual = DiaryEntry("m", fri, Subject.OTHER, "Человек и мир", "стр. 1", source = DiarySource.MANUAL, createdAt = 1L)
        assertEquals(thu, LessonDates.place(listOf(draft(Subject.OTHER, "Человек и мир", "стр. 44")), listOf(manual), today).single().date)
    }

    // К3: дата указана — не трогается
    @Test
    fun data_ukazana_ne_menyaetsya() {
        val d = listOf(
            draft(Subject.OTHER, "Человек и мир", "на завтра", date = thu, given = true),
            draft(Subject.MATH, "Математика", "на понедельник", date = mon, given = true),
        )
        assertEquals(d, LessonDates.place(d, week, today))
    }

    @Test
    fun bez_priznaka_perenositsya_tolko_sleduyushchiy_den() {
        // старый ответ модели без dateGiven: следующий учебный день — «не указан», иная дата — указана
        val d = listOf(
            draft(Subject.OTHER, "Человек и мир", "стр. 44", date = thu, given = null),
            draft(Subject.OTHER, "Классный час", "сбор", date = fri, given = null),
        )
        assertEquals(listOf(fri, fri), LessonDates.place(d, week, today).map { it.date })
    }

    @Test
    fun v_pyatnicu_na_ponedelnik_i_dalee() {
        // пятница: ближайшая математика — понедельник, ЧиМ — следующая пятница
        val out = LessonDates.place(
            listOf(draft(Subject.MATH, "Математика", "№ 3", date = mon), draft(Subject.OTHER, "Человек и мир", "стр. 50", date = mon)),
            week + lesson("2026-11-20", 1, Subject.OTHER, "Человек и мир"), fri,
        )
        assertEquals(listOf(mon, "2026-11-20"), out.map { it.date })
    }

    @Test
    fun plohaya_data_segodnya_bez_izmeneniy() {
        val d = listOf(draft(Subject.MATH, "Математика", "№ 3"))
        assertEquals(d, LessonDates.place(d, week, "не дата"))
    }

    @Test
    fun sverka_predmetov() {
        assertTrue(LessonDates.sameSubject(Subject.READING, "Беларуская літаратура (літаратурнае чытанне)", Subject.OTHER, "Літ. чытанне"))
        assertTrue(LessonDates.sameSubject(Subject.OTHER, "Человек и мир (ЧиМ)", Subject.OTHER, "Человек и мир"))
        assertFalse(LessonDates.sameSubject(Subject.OTHER, "Классный час", Subject.OTHER, "Человек и мир"))
        assertFalse(LessonDates.sameSubject(Subject.MATH, "Математика", Subject.RUSSIAN, "Русский язык"))
    }

    @Test
    fun priznak_iz_otveta_modeli() {
        val t = java.time.LocalDate.parse(today)
        val r = by.semya.domashka.core.ai.DiaryPrompts.parse(
            """[{"date":"$fri","dateGiven":true,"subject":"MATH","text":"а"},
               {"date":"$thu","dateGiven":false,"subject":"MATH","text":"б"},
               {"date":"$thu","subject":"MATH","text":"в"},
               {"date":"","dateGiven":true,"subject":"MATH","text":"г"}]""",
            t,
        )
        assertEquals(listOf(true, false, null, false), r.map { it.dateGiven })
        assertNull(DiaryDraft(thu, Subject.MATH, "М", "т").dateGiven)
    }
}
