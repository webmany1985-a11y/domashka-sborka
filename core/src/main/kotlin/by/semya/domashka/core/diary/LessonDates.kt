package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.Subject
import java.time.LocalDate

/**
 * День задания без даты — по расписанию дневника (сборка 55, задача 2026-11-12-domashka-otvet-i-raspoznavanie).
 *
 * На фото доски или дневника дата часто не написана. Модель тогда ставит следующий учебный день, но задание по
 * предмету, которого завтра нет, нужно к ближайшему уроку этого предмета. Источник расписания — уроки в дневнике
 * ученика (записи с номером урока, не отменённые), выгруженные из schools.by / e-schools.
 */
object LessonDates {

    /** Сколько дней после сегодняшнего просматривается расписание. */
    const val HORIZON_DAYS = 7

    /**
     * Черновикам без указанной даты — день ближайшего урока предмета после [today] (до [HORIZON_DAYS] дней).
     * Дата указана ([DiaryDraft.dateGiven] = true) — не меняется. Поля нет (null) — дата считается не указанной,
     * если совпадает со следующим учебным днём ([SchoolDays.nextSchoolDay]): так модель ставит день без указания.
     * Урока предмета в расписании нет — черновик остаётся как есть (следующий учебный день).
     */
    fun place(drafts: List<DiaryDraft>, entries: List<DiaryEntry>, today: String): List<DiaryDraft> {
        val start = runCatching { LocalDate.parse(today) }.getOrNull() ?: return drafts
        val fallback = SchoolDays.nextSchoolDay(today)
        val lessons = entries.filter { it.lessonNumber != null && !it.cancelled }
        if (lessons.isEmpty()) return drafts
        val days = (1..HORIZON_DAYS).map { start.plusDays(it.toLong()).toString() }
        return drafts.map { d ->
            val notGiven = when (d.dateGiven) {
                true -> false
                false -> true
                null -> d.date == fallback
            }
            if (!notGiven) return@map d
            val day = days.firstOrNull { day ->
                lessons.any { it.date == day && sameSubject(it.subject, it.subjectName, d.subject, d.subjectName) }
            }
            if (day == null || day == d.date) d else d.copy(date = day)
        }
    }

    /**
     * Тот же ли предмет у урока дневника и задания с фото/голоса. Названия пишутся по-разному
     * («Беларуская літаратура (літаратурнае чытанне)» и «Літ. чытанне»): известные предметы сверяются по [Subject]
     * (у OTHER — по названию через [SubjectNames.match]), прочие — по названию или его первому слову
     * («Человек и мир» / «Человек и мир (ЧиМ)»).
     */
    fun sameSubject(aSubject: Subject, aName: String, bSubject: Subject, bName: String): Boolean {
        if (aSubject == bSubject && (aSubject != Subject.OTHER || norm(aName) == norm(bName))) return true
        val a = if (aSubject == Subject.OTHER) SubjectNames.match(aName) else aSubject
        val b = if (bSubject == Subject.OTHER) SubjectNames.match(bName) else bSubject
        if (a != Subject.OTHER || b != Subject.OTHER) return a == b
        val w = SubjectNames.firstWord(aName)
        return w != null && w == SubjectNames.firstWord(bName)
    }

    private fun norm(s: String) = s.lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }
}
