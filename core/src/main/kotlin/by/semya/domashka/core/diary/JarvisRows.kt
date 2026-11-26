package by.semya.domashka.core.diary

import by.semya.domashka.core.eschools.EschoolsSections
import by.semya.domashka.core.eschools.JsonRows
import by.semya.domashka.core.mesto.Geo
import by.semya.domashka.core.mesto.Mesto
import by.semya.domashka.core.mesto.Point
import by.semya.domashka.core.pupil.Pupil
import java.time.LocalDate

/**
 * Что ещё JARVIS читает из «Домашки» (пожелание пользователя 30.10.2026: «да делай все пункты»): расписание
 * с отметками, итоговые отметки, где дети, разделы e-schools. Чистые функции — строки поставщика
 * (`DiaryContentProvider`); столбцы — [JarvisContract]. JARVIS только читает.
 */
object JarvisContract {
    /** Уроки дня с заменами, отменами, своими уроками и отметками: от [LessonRows.BACK_DAYS] назад до [LessonRows.AHEAD_DAYS] вперёд. */
    const val PATH_LESSONS = "uroki"
    /** Итоговые отметки: четвертные и годовые. */
    const val PATH_FINALS = "itogovye"
    /** Где дети — по отслеживанию «Где дети». */
    const val PATH_PLACES = "mesto"
    /** Питание, задолженность, доп. образование — строками «название: значение». */
    const val PATH_SECTIONS = "razdely"

    val LESSON_COLUMNS = arrayOf(
        "data", "uchenik_id", "uchenik", "urok", "predmet", "nachalo", "konec",
        "otmenen", "zamena", "svoj", "otmetka", "kabinet", "zadanie",
    )
    val FINAL_COLUMNS = arrayOf("uchenik_id", "uchenik", "predmet", "period", "otmetka")
    val PLACE_COLUMNS = arrayOf("imya", "opredeleno", "na_svyazi", "tochnost", "ot_doma", "doma", "u_shkoly", "pauza", "zaryad", "zaryadka")
    val SECTION_COLUMNS = arrayOf("uchenik_id", "uchenik", "razdel", "stroka")
}

object LessonRows {
    const val BACK_DAYS = 14L
    const val AHEAD_DAYS = 14L

    /**
     * Уроки ученика по дням: как на экране «Расписание» ([DayLessons.build] поверх [DayLessons.withTemplate]):
     * правки времени, свои уроки, отмены и замены. Неделя не выгружена — уроки того же дня недели из расписания
     * класса, но только на сегодня и вперёд (прошлое по шаблону не выдумывается).
     */
    fun rows(pupil: Pupil, entries: List<DiaryEntry>, plan: LessonPlan, today: LocalDate): List<Array<Any?>> {
        val classWeek = Timetable.classWeek(entries, today.toString())?.second.orEmpty()
        val out = ArrayList<Array<Any?>>()
        var d = today.minusDays(BACK_DAYS)
        val last = today.plusDays(AHEAD_DAYS)
        while (!d.isAfter(last)) {
            val iso = d.toString()
            val source = if (d.isBefore(today)) entries else DayLessons.withTemplate(iso, entries, classWeek)
            for (l in DayLessons.build(iso, source, plan)) {
                if (l.number == null && l.start == null && !l.isExtra) continue // задание без урока — не урок
                out += arrayOf(
                    iso, pupil.id, pupil.name, l.number, l.subjectName, l.start, l.end,
                    if (l.cancelled) 1 else 0, l.substitution, if (l.isExtra) 1 else 0, l.mark, l.room,
                    l.homework.joinToString("; ") { it.text }.ifBlank { null },
                )
            }
            d = d.plusDays(1)
        }
        return out
    }
}

object FinalRows {
    /** Итоговые ученика из сохранённых разделов e-schools: по одной строке на предмет и период с отметкой. */
    fun rows(pupil: Pupil, saved: EschoolsSections.Saved?): List<Array<Any?>> {
        saved ?: return emptyList()
        val final = saved.parts.firstOrNull { it.kind == EschoolsSections.Kind.FINAL && EschoolsSections.meaningful(it.body) }?.body
        val subjects = saved.parts.firstOrNull { it.kind == EschoolsSections.Kind.SUBJECTS }?.body
        return EschoolsSections.finalRows(final, subjects).flatMap { r ->
            EschoolsSections.PERIODS.mapNotNull { p -> r.marks[p]?.let { arrayOf<Any?>(pupil.id, pupil.name, r.subject, p, it) } }
        }
    }
}

object SectionRows {
    /** Разделы, которые читаются строками: питание, задолженность, доп. образование. */
    val KINDS = listOf(EschoolsSections.Kind.MEALS, EschoolsSections.Kind.PAYMENTS, EschoolsSections.Kind.SUPPLEMENTARY)

    /** Строки раздела «Отметка: 9», «Сумма: 12,50»; заголовки без значения — как есть. Пустые ответы не отдаются. */
    fun rows(pupil: Pupil, saved: EschoolsSections.Saved?): List<Array<Any?>> {
        saved ?: return emptyList()
        return saved.parts.filter { it.kind in KINDS && EschoolsSections.meaningful(it.body) }.flatMap { part ->
            JsonRows.rows(part.body).mapNotNull { r ->
                val text = listOf(r.label, r.value.orEmpty()).filter { it.isNotBlank() }.joinToString(": ")
                text.takeIf { it.isNotBlank() }?.let { arrayOf<Any?>(pupil.id, pupil.name, part.kind.name, it) }
            }
        }
    }
}

object PlaceRows {
    /** Ближе этого к дому или школе — «дома» / «у школы», м (как вход в зону у [by.semya.domashka.core.mesto.WatchRules]). */
    const val NEAR_M = 150.0

    fun rows(kids: List<Mesto>, home: Point?, school: Point?): List<Array<Any?>> = kids.map { m ->
        val here = Point(m.lat, m.lon)
        val fromHome = home?.let { Geo.distanceM(it, here) }
        val fromSchool = school?.let { Geo.distanceM(it, here) }
        arrayOf(
            m.name, m.at, m.sentAt, m.acc.toDouble(), fromHome?.toLong(),
            fromHome?.let { if (it <= NEAR_M) 1 else 0 }, fromSchool?.let { if (it <= NEAR_M) 1 else 0 },
            m.paused, m.battery, if (m.charging) 1 else 0,
        )
    }
}
