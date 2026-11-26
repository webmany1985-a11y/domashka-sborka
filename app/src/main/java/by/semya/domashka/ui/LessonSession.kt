package by.semya.domashka.ui

import by.semya.domashka.core.ai.TaskContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Текущее (или последнее) занятие этой сессии приложения. Чтение пишет сюда
 * текст и вопросы, беседа «Спросить» берёт отсюда TaskContext, чтобы помощник
 * узнавал просьбу «реши за меня» (критерий 8). Пусто, пока занятия не было.
 */
class LessonSession {
    private val _task = MutableStateFlow(TaskContext())
    val task: StateFlow<TaskContext> = _task

    fun set(task: TaskContext) {
        _task.value = task
    }

    companion object {
        /** Один на процесс: ViewModel чтения и беседы живут на разных экранах. */
        val shared = LessonSession()
    }
}
