package by.semya.domashka.core.pupil

import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryMergeResult
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.diary.DiaryStore
import by.semya.domashka.core.diary.FileDiaryStore
import by.semya.domashka.core.history.FileHistoryStore
import by.semya.domashka.core.history.HistoryStore
import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.homework.TaskRecord
import by.semya.domashka.core.lesson.LessonRecord
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Дневник и история — отдельным файлом на ученика (решение каркаса 2026-10-21):
 * - ученик [Pupil.FIRST_ID] — прежние `diary.json` и `history.json` (перенос без переписывания файлов);
 * - прочие — `diary-<id>.json` и `history-<id>.json` в том же каталоге.
 *
 * Хранилище на файл создаётся ОДИН раз за процесс и кэшируется: у каждого свой Mutex, и два
 * экземпляра на одном файле затёрли бы записи друг друга. Поэтому создавать FileDiaryStore /
 * FileHistoryStore в обход этого класса нельзя.
 */
class PupilDataStores(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val diaries = ConcurrentHashMap<String, FileDiaryStore>()
    private val histories = ConcurrentHashMap<String, FileHistoryStore>()

    /** Дневник ученика [pupilId]. Синхронизация со schools.by пишет ТОЛЬКО сюда, с явным id. */
    fun diary(pupilId: String): FileDiaryStore =
        diaries.computeIfAbsent(checked(pupilId)) { FileDiaryStore(diaryFile(dir, it), clock) }

    private val plans = ConcurrentHashMap<String, by.semya.domashka.core.diary.FileLessonPlanStore>()

    /** Свои уроки и правки времени ученика [pupilId] — общие для дневника и расписания. */
    fun plan(pupilId: String): by.semya.domashka.core.diary.FileLessonPlanStore =
        plans.computeIfAbsent(checked(pupilId)) { by.semya.domashka.core.diary.FileLessonPlanStore(File(dir, "lessons-$it.json")) }

    /** Разделы e-schools ученика (итоговые, предметы, доп. образование, питание, задолженность) — как пришли. */
    fun sectionsFile(pupilId: String): File = File(dir, "eschools-sections-${checked(pupilId)}.json")

    /** История заданий и чтения ученика [pupilId]. */
    fun history(pupilId: String): FileHistoryStore =
        histories.computeIfAbsent(checked(pupilId)) { FileHistoryStore(historyFile(dir, it), clock) }

    private fun checked(id: String): String {
        require(Pupil.isValidId(id)) { "Недопустимый id ученика" }
        return id
    }

    companion object {
        const val LEGACY_DIARY = "diary.json"
        const val LEGACY_HISTORY = "history.json"

        fun diaryFile(dir: File, pupilId: String): File =
            File(dir, if (pupilId == Pupil.FIRST_ID) LEGACY_DIARY else "diary-$pupilId.json")

        fun historyFile(dir: File, pupilId: String): File =
            File(dir, if (pupilId == Pupil.FIRST_ID) LEGACY_HISTORY else "history-$pupilId.json")
    }
}

/**
 * Дневник выбранного ученика — для экранов, которым раньше давали один дневник: каждый вызов идёт
 * в дневник ученика, выбранного на момент вызова. Экран, показывающий записи, перечитывает их при
 * смене [PupilStore.selected].
 *
 * Не для фоновых операций, которые могут пережить переключение (загрузка из schools.by): им —
 * [PupilDataStores.diary] с явным id, иначе уроки Ивана лягут в дневник Анны.
 */
class SelectedPupilDiaryStore(
    private val selectedId: () -> String,
    private val stores: PupilDataStores,
) : DiaryStore {
    private fun current(): DiaryStore = stores.diary(selectedId())

    override suspend fun load(): List<DiaryEntry> = current().load()
    override suspend fun put(entry: DiaryEntry) = current().put(entry)
    override suspend fun merge(drafts: List<DiaryDraft>, source: DiarySource): DiaryMergeResult = current().merge(drafts, source)
    override suspend fun update(id: String, transform: (DiaryEntry) -> DiaryEntry): DiaryEntry? = current().update(id, transform)
    override suspend fun setChecked(id: String, checked: Boolean, outcome: TaskOutcome?) = current().setChecked(id, checked, outcome)
    override suspend fun delete(id: String) = current().delete(id)
}

/** История выбранного ученика — как [SelectedPupilDiaryStore]. */
class SelectedPupilHistoryStore(
    private val selectedId: () -> String,
    private val stores: PupilDataStores,
) : HistoryStore {
    private fun current(): HistoryStore = stores.history(selectedId())

    override suspend fun load(): List<LessonRecord> = current().load()
    override suspend fun add(record: LessonRecord) = current().add(record)
    override suspend fun loadTasks(): List<TaskRecord> = current().loadTasks()
    override suspend fun addTask(record: TaskRecord) = current().addTask(record)
}
