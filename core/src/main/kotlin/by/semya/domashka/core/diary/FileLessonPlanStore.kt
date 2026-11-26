package by.semya.domashka.core.diary

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Свои уроки ученика файлом `lessons-<id>.json` ([LessonPlan]). Один экземпляр на файл (выдаёт
 * [by.semya.domashka.core.pupil.PupilDataStores]); [plan] — текущее, чтобы дневник и расписание видели правку
 * друг друга сразу. Запись — во временный файл и переименование: обрыв не портит прежний файл.
 */
class FileLessonPlanStore(private val file: File) {
    private val mutex = Mutex()
    private val state = MutableStateFlow<LessonPlan?>(null)
    val plan: StateFlow<LessonPlan?> = state

    suspend fun load(): LessonPlan = mutex.withLock { current() }

    suspend fun update(transform: (LessonPlan) -> LessonPlan): LessonPlan = mutex.withLock {
        val next = transform(current())
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(LessonPlan.encode(next))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
        state.value = next
        next
    }

    private suspend fun current(): LessonPlan = state.value ?: withContext(Dispatchers.IO) {
        LessonPlan.decode(if (file.exists()) file.readText() else null)
    }.also { state.value = it }
}
