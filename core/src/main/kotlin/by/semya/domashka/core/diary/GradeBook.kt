package by.semya.domashka.core.diary

import java.time.LocalDate
import java.time.Month

/**
 * Оценки ученика по предметам и средние за четверть и год — из отметок уроков, загруженных с
 * schools.by в дневник (задача 2026-10-22-domashka-ocenki). Чистая логика, без Android.
 *
 * Четверть — по учебному календарю ([SchoolCalendar], 2026/27 — с e-schools); для лет без календаря —
 * по месяцу: I — сентябрь–октябрь, II — ноябрь–декабрь, III — январь–март, IV — апрель–май.
 */
data class GradeMark(val date: String, val mark: String) {
    /** Числовая отметка 1–10; «зач», «н» и прочее — null (в среднюю не входит). */
    val value: Int? get() = mark.trim().toIntOrNull()?.takeIf { it in 1..10 }
}

data class SubjectGrades(
    val subject: String,
    /** Отметки по дате. */
    val marks: List<GradeMark>,
) {
    /** Средняя по числовым отметкам; null — числовых нет. */
    val average: Double? get() = GradeBook.average(marks)
}

/** Оценки за период (четверть или год): предметы по алфавиту и средняя по всем числовым отметкам. */
data class GradePeriod(val subjects: List<SubjectGrades>) {
    val average: Double? get() = GradeBook.average(subjects.flatMap { it.marks })
    val isEmpty: Boolean get() = subjects.isEmpty()
}

object GradeBook {
    /** Учебный год, в который входит [date]: год его 1 сентября. */
    fun schoolYearOf(date: LocalDate): Int = if (date.monthValue >= Month.SEPTEMBER.value) date.year else date.year - 1

    /** 1 сентября учебного года. */
    fun yearStart(schoolYear: Int): LocalDate = LocalDate.of(schoolYear, Month.SEPTEMBER, 1)

    /**
     * Четверть 1–4. Есть учебный календарь года ([SchoolCalendar]) — по его датам (каникулы — null);
     * нет — по месяцу. Лето (июнь–август) — null.
     */
    fun quarterOf(date: LocalDate, grade: Int? = null): Int? =
        if (SchoolCalendar.known(date)) SchoolCalendar.quarterOf(date, grade) else quarterByMonth(date)

    /** Четверть по месяцу — для лет без календаря. */
    fun quarterByMonth(date: LocalDate): Int? = when (date.month) {
        Month.SEPTEMBER, Month.OCTOBER -> 1
        Month.NOVEMBER, Month.DECEMBER -> 2
        Month.JANUARY, Month.FEBRUARY, Month.MARCH -> 3
        Month.APRIL, Month.MAY -> 4
        else -> null
    }

    /** Первый день четверти [quarter] учебного года [schoolYear]: по календарю, иначе по месяцам. */
    fun quarterStart(schoolYear: Int, quarter: Int): LocalDate =
        SchoolCalendar.of(schoolYear)?.quarters?.getOrNull(quarter - 1)?.from ?: quarterStartByMonth(schoolYear, quarter)

    /** Последний день четверти по календарю; null — календаря нет. */
    fun quarterEnd(schoolYear: Int, quarter: Int): LocalDate? = SchoolCalendar.of(schoolYear)?.quarters?.getOrNull(quarter - 1)?.to

    private fun quarterStartByMonth(schoolYear: Int, quarter: Int): LocalDate = when (quarter) {
        1 -> LocalDate.of(schoolYear, Month.SEPTEMBER, 1)
        2 -> LocalDate.of(schoolYear, Month.NOVEMBER, 1)
        3 -> LocalDate.of(schoolYear + 1, Month.JANUARY, 1)
        4 -> LocalDate.of(schoolYear + 1, Month.APRIL, 1)
        else -> throw IllegalArgumentException("Четверть $quarter")
    }

    /** Отметки учебного года [schoolYear] из записей дневника: только с отметкой и датой ISO. */
    private fun marksOfYear(entries: List<DiaryEntry>, schoolYear: Int, grade: Int?): List<Pair<LocalDate, DiaryEntry>> =
        entries.mapNotNull { e ->
            if (e.mark.isNullOrBlank()) return@mapNotNull null
            val d = runCatching { LocalDate.parse(e.date) }.getOrNull() ?: return@mapNotNull null
            // отметка вне четвертей (поставлена в каникулы) входит в год, но не в четверть
            if (schoolYearOf(d) != schoolYear || quarterByMonth(d) == null) null else d to e
        }

    /**
     * Оценки за четверть [quarter] (1–4) или за год ([quarter] = null) учебного года [schoolYear].
     * Одна отметка урока может лежать в двух записях (строка урока и вписанное задание) — дубль по дню,
     * номеру урока, предмету и отметке убирается.
     */
    fun period(entries: List<DiaryEntry>, schoolYear: Int, quarter: Int?, grade: Int? = null): GradePeriod {
        val chosen = marksOfYear(entries, schoolYear, grade).filter { (d, _) -> quarter == null || quarterOf(d, grade) == quarter }
        val bySubject = chosen
            .distinctBy { (_, e) -> listOf(e.date, e.lessonNumber?.toString() ?: e.id, e.subjectName.lowercase(), e.mark!!.trim()) }
            .groupBy { (_, e) -> e.subjectName.trim() }
        val subjects = bySubject.map { (name, list) ->
            SubjectGrades(name, list.sortedBy { it.first }.map { (_, e) -> GradeMark(e.date, e.mark!!.trim()) })
        }.sortedBy { it.subject.lowercase() }
        return GradePeriod(subjects)
    }

    /** Средние по четвертям 1–4 по всем предметам (null — отметок нет) — для «Года». */
    fun quarterAverages(entries: List<DiaryEntry>, schoolYear: Int, grade: Int? = null): List<Double?> =
        (1..4).map { period(entries, schoolYear, it, grade).average }

    /** Среднее четвертных средних (по четвертям, где отметки есть); null — ни одной. */
    fun averageOfQuarters(entries: List<DiaryEntry>, schoolYear: Int, grade: Int? = null): Double? =
        quarterAverages(entries, schoolYear, grade).filterNotNull().takeIf { it.isNotEmpty() }?.average()

    fun average(marks: List<GradeMark>): Double? = marks.mapNotNull { it.value }.takeIf { it.isNotEmpty() }?.average()

    /** «8,57» — два знака, запятая. */
    fun format(avg: Double): String = String.format(java.util.Locale.forLanguageTag("ru"), "%.2f", avg)

    /** Понедельники недель с [from] по [to] включительно — для загрузки оценок за период. */
    fun mondays(from: LocalDate, to: LocalDate): List<LocalDate> {
        var m = from.with(java.time.DayOfWeek.MONDAY)
        val out = ArrayList<LocalDate>()
        while (!m.isAfter(to)) {
            out += m
            m = m.plusWeeks(1)
        }
        return out
    }
}
