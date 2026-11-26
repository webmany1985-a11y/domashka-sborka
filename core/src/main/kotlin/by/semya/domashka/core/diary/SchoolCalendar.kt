package by.semya.domashka.core.diary

import java.time.LocalDate

/** Период учебного календаря: название, первый и последний день включительно. */
data class CalendarPeriod(val name: String, val from: LocalDate, val to: LocalDate, val note: String? = null) {
    val days: Int get() = (to.toEpochDay() - from.toEpochDay() + 1).toInt()
    operator fun contains(d: LocalDate): Boolean = !d.isBefore(from) && !d.isAfter(to)
}

/** Четверти и каникулы учебного года — как в разделе «Расписание четвертей и каникул» e-schools. */
data class SchoolYearCalendar(
    val schoolYear: Int,
    val quarters: List<CalendarPeriod>,
    val holidays: List<CalendarPeriod>,
    /** Сноски под таблицами. */
    val notes: List<String>,
    /** Откуда данные. */
    val source: String,
)

/**
 * Учебный календарь (задача 2026-10-22-domashka-ocenki). 2026/27 — переписан с раздела «Расписание четвертей
 * и каникул» diary.e-schools.by (снимки экрана пользователя 22.10.2026). Другие годы — нет данных:
 * четверть тогда определяется по месяцу ([GradeBook.quarterOf]).
 */
object SchoolCalendar {
    private fun d(s: String) = LocalDate.parse(s)

    val Y2026 = SchoolYearCalendar(
        schoolYear = 2026,
        quarters = listOf(
            CalendarPeriod("1-я четверть", d("2026-09-01"), d("2026-10-31")),
            CalendarPeriod("2-я четверть", d("2026-11-09"), d("2026-12-24")),
            CalendarPeriod("3-я четверть", d("2027-01-11"), d("2027-03-20")),
            CalendarPeriod("4-я четверть", d("2027-03-29"), d("2027-05-31"), note = "для 9 (10) и 11 (12) классов — с 30.03.2027 по 25.05.2027"),
        ),
        holidays = listOf(
            CalendarPeriod("Осенние каникулы", d("2026-11-01"), d("2026-11-08")),
            CalendarPeriod("Зимние каникулы", d("2026-12-25"), d("2027-01-10")),
            CalendarPeriod("Дополнительные каникулы для 1–2 классов", d("2027-02-15"), d("2027-02-21"), note = "для учащихся 1–2 классов (3 классов — для учащихся с ОПФР с пятилетним сроком обучения на I ступени)"),
            CalendarPeriod("Весенние каникулы", d("2027-03-21"), d("2027-03-28")),
            CalendarPeriod("Летние каникулы", d("2027-06-01"), d("2027-08-31"), note = "для завершивших обучение на II ступени — с 11.06.2027 по 31.08.2027"),
        ),
        notes = listOf(
            "4-я четверть для учащихся 9 (10), 11 (12) классов — с 30.03.2027 по 25.05.2027.",
            "Дополнительные каникулы — для учащихся 1–2 классов (3 классов — для учащихся с особенностями психофизического развития с пятилетним сроком обучения на I ступени общего среднего образования).",
            "Летние каникулы для учащихся, завершивших обучение на II ступени общего среднего образования, — с 11.06.2027 по 31.08.2027.",
        ),
        source = "diary.e-schools.by, раздел «Расписание четвертей и каникул» (снимок 22.10.2026)",
    )

    fun of(schoolYear: Int): SchoolYearCalendar? = if (schoolYear == 2026) Y2026 else null

    /**
     * Четверть 1–4, в которую входит день, по календарю года; в каникулы и вне четвертей — null.
     * [grade] — класс ученика: у 9 и 11 классов 4-я четверть 30.03–25.05. Года без календаря — null
     * (тогда вызывающий определяет четверть по месяцу).
     */
    fun quarterOf(date: LocalDate, grade: Int? = null): Int? {
        val cal = of(GradeBook.schoolYearOf(date)) ?: return null
        cal.quarters.forEachIndexed { i, q ->
            var period = q
            if (i == 3 && (grade == 9 || grade == 11) && cal.schoolYear == 2026) period = q.copy(from = d("2027-03-30"), to = d("2027-05-25"))
            if (date in period) return i + 1
        }
        return null
    }

    /** Есть календарь на учебный год, в который входит день. */
    fun known(date: LocalDate): Boolean = of(GradeBook.schoolYearOf(date)) != null
}
