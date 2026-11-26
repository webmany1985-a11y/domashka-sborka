package by.semya.domashka.core.auto

import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.hasHomework

/** Что нового пришло из schools.by при фоновом обновлении — для уведомления родителю. */
object DiaryChanges {
    data class Change(val kind: Kind, val subject: String, val text: String, val date: String)

    enum class Kind { HOMEWORK, MARK }

    /**
     * Новые задания (на сегодня и позже, которых не было) и новые или изменённые отметки. Записи
     * сопоставляются по дню, предмету и номеру урока: id новой записи при слиянии не известен заранее.
     */
    fun between(before: List<DiaryEntry>, after: List<DiaryEntry>, todayIso: String): List<Change> {
        fun key(e: DiaryEntry) = Triple(e.date, e.subjectName.trim().lowercase(), e.lessonNumber)
        val old = before.groupBy(::key)
        val out = ArrayList<Change>()
        for (e in after) {
            val prev = old[key(e)].orEmpty()
            if (e.hasHomework && e.date >= todayIso && prev.none { it.text.trim() == e.text.trim() }) {
                out += Change(Kind.HOMEWORK, e.subjectName, e.text.trim(), e.date)
            }
            val mark = e.mark?.trim()?.takeIf { it.isNotEmpty() }
            if (mark != null && prev.none { it.mark?.trim() == mark }) out += Change(Kind.MARK, e.subjectName, mark, e.date)
        }
        return out
    }
}
