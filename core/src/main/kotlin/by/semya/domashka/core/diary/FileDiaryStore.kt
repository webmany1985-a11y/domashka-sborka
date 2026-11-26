package by.semya.domashka.core.diary

import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.io.AtomicFiles
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Содержимое файла дневника. [version] — версия формата; сейчас 1. */
@Serializable
internal data class DiaryFile(val version: Int = 1, val entries: List<DiaryEntry> = emptyList())

/**
 * Дневник в одном JSON-файле (`{"version":1,"entries":[...]}`). Без Android.
 *
 * Данные не теряются (как в FileHistoryStore):
 * - запись атомарная (AtomicFiles);
 * - повреждённый файл не затирается, а переименовывается в `diary.bad-<время>.json`,
 *   дневник начинается заново, место — [quarantinedTo];
 * - файл более новой версии формата не трогается: операции бросают [DiaryStoreException];
 * - все операции под одним Mutex.
 *
 * Допущения: для предмета OTHER «тот же предмет» значит ещё и то же [DiaryEntry.subjectName]
 * (иначе «Музыка» и «Англ. яз.» в один день вытесняли бы друг друга);
 * [setChecked] и [delete] с неизвестным id молча ничего не делают (запись могли удалить раньше).
 */
class FileDiaryStore(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) : DiaryStore {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Куда убран повреждённый файл при последнем чтении; null — всё было в порядке. */
    @Volatile
    var quarantinedTo: File? = null
        private set

    override suspend fun load(): List<DiaryEntry> = mutex.withLock {
        withContext(Dispatchers.IO) { sorted(readAll()) }
    }

    override suspend fun put(entry: DiaryEntry) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val all = readAll()
            write(all.filterNot { it.id == entry.id } + entry)
        }
    }

    override suspend fun merge(drafts: List<DiaryDraft>, source: DiarySource): DiaryMergeResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            val entries = readAll().toMutableList()
            val schools = source == DiarySource.SCHOOLS_BY
            val touched = HashSet<String>() // id записей, уже сопоставленных черновикам этого вызова
            val pending = ArrayList<DiaryDraft>()
            var skipped = 0
            // Проход 1: дубли не добавляются. Дубль — тот же день, предмет и текст; для выгрузки
            // schools.by — ещё и запись, чьи schoolsDate/schoolsText совпали (её поправили или перенесли вручную).
            // Дубль получает новые № урока, время и отметку, если они пришли (отметка ставится после урока).
            // Черновик schools.by без текста — строка урока (№, время, отметка) для сетки недели: дубль —
            // тот же день, предмет и № урока; без № урока, времени и отметки черновик пуст и пропускается.
            var updated = 0
            for (d in drafts) {
                val lessonRow = d.text.isBlank()
                if (lessonRow && !(schools && d.hasLessonInfo())) { skipped++; continue }
                val t = normText(d.text)
                val isDup = { it: DiaryEntry ->
                    lessonNumbersAgree(it.lessonNumber, d.lessonNumber) && if (lessonRow) {
                        sameKey(it.date, it.subject, it.subjectName, d)
                    } else {
                        (sameKey(it.date, it.subject, it.subjectName, d) && normText(it.text) == t) ||
                            (schools && it.schoolsText != null && it.schoolsDate != null &&
                                sameKey(it.schoolsDate, it.subject, it.subjectName, d) && normText(it.schoolsText) == t)
                    }
                }
                val fresh = entries.indexOfFirst { it.id !in touched && isDup(it) }
                if (fresh >= 0) {
                    val old = entries[fresh]
                    touched += old.id
                    val upd = old.copy(
                        lessonNumber = d.lessonNumber ?: old.lessonNumber,
                        startTime = d.startTime ?: old.startTime,
                        // Строка урока без отметки при прежней отметке её не снимает: снятие отметки учителем
                        // редкость, а пустая отметка в выгрузке чаще значит «ещё не выставлена»
                        mark = d.mark ?: old.mark,
                    ).withLessonInfo(d)
                    if (upd != old) { entries[fresh] = upd; updated++ } else skipped++
                    continue
                }
                if (entries.any(isDup)) { skipped++; continue }
                pending += d
            }
            // Проход 2: черновик schools.by с другим текстом заменяет запись SCHOOLS_BY того же дня и
            // предмета (учитель поправил задание); иначе добавляется. Правленые (MANUAL) и вписанные
            // вручную записи не заменяются и выгрузку не перекрывают: задание учителя не теряется.
            // Строка урока (без текста) ничего не заменяет — только добавляется.
            var added = 0
            val now = clock()
            val seenTexts = HashSet<String>()
            for (d in pending) {
                // одинаковые черновики внутри одного вызова — один раз (уроки с одним заданием различаются № урока)
                if (!seenTexts.add("${d.date}|${keyName(d.subject, d.subjectName)}|${normText(d.text)}|L${d.lessonNumber}")) { skipped++; continue }
                val idx = if (schools && d.text.isNotBlank()) {
                    entries.indexOfFirst {
                        it.source == DiarySource.SCHOOLS_BY && it.id !in touched && sameKey(it.date, it.subject, it.subjectName, d) &&
                            lessonNumbersAgree(it.lessonNumber, d.lessonNumber)
                    }
                } else -1
                // Фото, голос, ручной ввод (сборка 54, снимок 12.11.2026: задания с фото вставали отдельными строками
                // в конце дня): задание вписывается в урок этого дня по тому же предмету, где задания ещё нет
                val lessonIdx = if (!schools && d.text.isNotBlank() && d.lessonNumber == null) {
                    entries.indexOfFirst {
                        it.id !in touched && it.text.isBlank() && !it.cancelled && it.lessonNumber != null && sameLesson(it, d)
                    }
                } else -1
                if (lessonIdx >= 0) {
                    val old = entries[lessonIdx]
                    // Источник — фото/голос, schoolsText помнит пустой урок: повторная выгрузка schools.by вписанное
                    // не затирает (задание учителя, если появится, ляжет рядом), а № урока, время и отметку обновляет
                    entries[lessonIdx] = old.copy(
                        text = d.text, page = d.page, number = d.number, source = source,
                        checked = false, checkedAt = null, outcome = null,
                        schoolsText = old.schoolsText ?: old.text, schoolsDate = old.schoolsDate ?: old.date,
                    )
                    touched += old.id
                    updated++
                    continue
                }
                if (idx >= 0) {
                    val old = entries[idx]
                    entries[idx] = old.copy(
                        subjectName = d.subjectName, text = d.text, page = d.page, number = d.number,
                        lessonNumber = d.lessonNumber ?: old.lessonNumber, startTime = d.startTime ?: old.startTime,
                        mark = d.mark ?: old.mark,
                        checked = false, checkedAt = null, outcome = null,
                        schoolsText = d.text, schoolsDate = d.date,
                    ).withLessonInfo(d)
                    touched += old.id
                    updated++
                } else {
                    // Пустого урока нет, но урок по предмету в этот день есть — задание встаёт рядом с ним, а не в конец дня
                    val near = if (!schools && d.lessonNumber == null) {
                        entries.firstOrNull { it.lessonNumber != null && !it.cancelled && sameLesson(it, d) }
                    } else null
                    val e = DiaryEntry(
                        id = newId(), date = d.date, subject = d.subject, subjectName = d.subjectName,
                        text = d.text, page = d.page, number = d.number, source = source, createdAt = now,
                        schoolsText = d.text.takeIf { schools }, schoolsDate = d.date.takeIf { schools },
                        lessonNumber = d.lessonNumber ?: near?.lessonNumber, startTime = d.startTime ?: near?.startTime, mark = d.mark,
                    ).withLessonInfo(d)
                    entries += e
                    touched += e.id
                    added++
                }
            }
            if (added > 0 || updated > 0) write(entries)
            DiaryMergeResult(added, updated, skipped)
        }
    }

    override suspend fun update(id: String, transform: (DiaryEntry) -> DiaryEntry): DiaryEntry? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val all = readAll()
            val old = all.firstOrNull { it.id == id } ?: return@withContext null
            val new = transform(old).copy(id = id) // id не меняется: иначе запись задвоилась бы
            write(all.map { if (it.id == id) new else it })
            new
        }
    }

    override suspend fun setChecked(id: String, checked: Boolean, outcome: TaskOutcome?) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val all = readAll()
            if (all.none { it.id == id }) return@withContext
            val now = clock()
            write(all.map { if (it.id == id) it.copy(checked = checked, checkedAt = if (checked) now else null, outcome = if (checked) outcome else null) else it })
        }
    }

    override suspend fun delete(id: String) = mutex.withLock {
        withContext(Dispatchers.IO) {
            val all = readAll()
            if (all.any { it.id == id }) write(all.filterNot { it.id == id })
        }
    }

    private fun DiaryDraft.hasLessonInfo() = lessonNumber != null || startTime != null || mark != null

    /** № урока совместим, если один из них неизвестен или они равны. */
    private fun lessonNumbersAgree(a: Int?, b: Int?) = a == null || b == null || a == b

    private fun sorted(list: List<DiaryEntry>) = list.sortedWith(compareBy({ it.date }, { it.createdAt }))

    private fun keyName(subject: by.semya.domashka.core.homework.Subject, name: String) =
        if (subject == by.semya.domashka.core.homework.Subject.OTHER) "OTHER:" + normText(name) else subject.name

    private fun sameKey(date: String, subject: by.semya.domashka.core.homework.Subject, name: String, d: DiaryDraft) =
        date == d.date && keyName(subject, name) == keyName(d.subject, d.subjectName)

    /**
     * Урок [e] того же дня и предмета, что задание [d] с фото/голоса. Названия в дневнике и на фото пишутся
     * по-разному («Беларуская літаратура (літаратурнае чытанне)» и «Літ. чытанне»): известные предметы
     * сверяются по [Subject], прочие — по названию или его первому слову («Человек и мир» / «Человек и мир (ЧиМ)»).
     */
    private fun sameLesson(e: DiaryEntry, d: DiaryDraft): Boolean =
        e.date == d.date && LessonDates.sameSubject(e.subject, e.subjectName, d.subject, d.subjectName)

    /** Без регистра, пробелов и знаков препинания; ё = е. */
    private fun normText(s: String) = s.lowercase().replace('ё', 'е').filter { it.isLetterOrDigit() }

    private fun readAll(): List<DiaryEntry> {
        if (!file.exists()) return emptyList()
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (e: IOException) {
            throw DiaryStoreException("Не удалось прочитать дневник", e)
        }
        if (text.isBlank()) return emptyList()
        val parsed = try {
            json.decodeFromString(DiaryFile.serializer(), text)
        } catch (e: SerializationException) {
            quarantine()
            return emptyList()
        } catch (e: IllegalArgumentException) {
            quarantine()
            return emptyList()
        }
        if (parsed.version > FORMAT_VERSION) {
            throw DiaryStoreException("Дневник записан более новой версией приложения; обновите приложение")
        }
        return parsed.entries
    }

    private fun quarantine() {
        val bad = File(file.parentFile, "${file.nameWithoutExtension}.bad-${clock()}.json")
        val moved = runCatching { file.renameTo(bad) }.getOrDefault(false)
        if (moved) quarantinedTo = bad
        else throw DiaryStoreException("Дневник повреждён, и убрать файл не удалось")
    }

    private fun write(entries: List<DiaryEntry>) {
        try {
            AtomicFiles.writeText(file, json.encodeToString(DiaryFile.serializer(), DiaryFile(FORMAT_VERSION, entries)))
        } catch (e: IOException) {
            throw DiaryStoreException("Не удалось сохранить дневник (возможно, нет места)", e)
        }
    }

    private companion object {
        const val FORMAT_VERSION = 1
    }
}
