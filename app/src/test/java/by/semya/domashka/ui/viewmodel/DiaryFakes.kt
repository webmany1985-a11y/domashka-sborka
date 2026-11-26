package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryMergeResult
import by.semya.domashka.core.diary.DiaryParser
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.diary.DiaryStoreException
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskOutcome

/** Дневник в памяти: слияние упрощено (дубль — тот же день, предмет и текст). */
class FakeDiaryStore(initial: List<DiaryEntry> = emptyList()) : DiaryStore {
    val entries = initial.toMutableList()
    var failNext: DiaryStoreException? = null
    val merges = mutableListOf<Pair<List<DiaryDraft>, DiarySource>>()
    val checkedCalls = mutableListOf<Pair<String, Boolean>>()
    val outcomes = mutableListOf<TaskOutcome?>()
    private var counter = 0

    private fun maybeFail() {
        failNext?.let {
            failNext = null
            throw it
        }
    }

    override suspend fun load(): List<DiaryEntry> = entries.sortedWith(compareBy({ it.date }, { it.createdAt }))

    override suspend fun put(entry: DiaryEntry) {
        maybeFail()
        entries.removeAll { it.id == entry.id }
        entries += entry
    }

    override suspend fun merge(drafts: List<DiaryDraft>, source: DiarySource): DiaryMergeResult {
        maybeFail()
        merges += drafts to source
        var added = 0
        for (d in drafts) {
            if (entries.any { it.date == d.date && it.subject == d.subject && it.text == d.text }) continue
            entries += DiaryEntry(
                "e${++counter}", d.date, d.subject, d.subjectName, d.text, d.page, d.number, source, createdAt = counter.toLong(),
            )
            added++
        }
        return DiaryMergeResult(added, 0, drafts.size - added)
    }

    val updates = mutableListOf<String>()

    override suspend fun update(id: String, transform: (DiaryEntry) -> DiaryEntry): DiaryEntry? {
        maybeFail()
        updates += id
        val i = entries.indexOfFirst { it.id == id }
        if (i < 0) return null
        return transform(entries[i]).copy(id = id).also { entries[i] = it }
    }

    override suspend fun setChecked(id: String, checked: Boolean, outcome: TaskOutcome?) {
        maybeFail()
        checkedCalls += id to checked
        outcomes += outcome
        val i = entries.indexOfFirst { it.id == id }
        if (i >= 0) entries[i] = entries[i].copy(checked = checked, checkedAt = if (checked) 1L else null, outcome = if (checked) outcome else null)
    }

    override suspend fun delete(id: String) {
        maybeFail()
        entries.removeAll { it.id == id }
    }
}

class FakeDiaryParser : DiaryParser {
    var result: List<DiaryDraft> = emptyList()
    var failNext: Exception? = null
    val speech = mutableListOf<Pair<String, String>>()
    val photos = mutableListOf<Pair<PageImage, String>>()
    val pageTexts = mutableListOf<Pair<String, String>>()

    private fun maybeFail() {
        failNext?.let {
            failNext = null
            throw it
        }
    }

    override suspend fun fromPhoto(image: PageImage, today: String): List<DiaryDraft> {
        photos += image to today
        maybeFail()
        return result
    }

    override suspend fun fromSpeech(spoken: String, today: String): List<DiaryDraft> {
        speech += spoken to today
        maybeFail()
        return result
    }

    override suspend fun fromDiaryPageText(pageText: String, today: String): List<DiaryDraft> {
        pageTexts += pageText to today
        maybeFail()
        return result
    }
}

fun diaryEntry(
    id: String,
    date: String,
    subject: Subject = Subject.MATH,
    text: String = "с. 34 упр. 5",
    page: String? = "34",
    number: String? = "5",
    checked: Boolean = false,
    createdAt: Long = 1L,
    source: DiarySource = DiarySource.MANUAL,
) = DiaryEntry(id, date, subject, subject.title, text, page, number, source, createdAt, checked)
