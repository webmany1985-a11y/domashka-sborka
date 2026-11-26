package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.ai.PageImage
import by.semya.domashka.core.homework.AnswerMode
import by.semya.domashka.core.homework.HomeworkChecker
import by.semya.domashka.core.homework.IdentifiedTask
import by.semya.domashka.core.homework.NotebookCheck
import by.semya.domashka.core.homework.OralCheck
import by.semya.domashka.core.homework.TaskSource

class OralCall(val answer: String, val attempt: Int, val previous: List<String>, val source: TaskSource)

class NotebookCall(val image: PageImage, val acceptedOral: String?)

/** Подделка модели: ответы по очереди, сбой одним броском. */
class FakeChecker : HomeworkChecker {
    val identified = ArrayDeque<IdentifiedTask>()
    val orals = ArrayDeque<OralCheck>()
    val notebooks = ArrayDeque<NotebookCheck>()
    var failNext: Exception? = null

    /** Если задан — проверка устного ответа ждёт его (имитация долгого ответа модели). */
    var oralGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    val identifyCalls = mutableListOf<Pair<TaskSource, String>>()
    val oralCalls = mutableListOf<OralCall>()
    val notebookCalls = mutableListOf<NotebookCall>()

    private fun maybeFail() {
        failNext?.let {
            failNext = null
            throw it
        }
    }

    override suspend fun identifyTask(source: TaskSource, childReading: String): IdentifiedTask {
        identifyCalls += source to childReading
        maybeFail()
        return identified.removeFirstOrNull() ?: task()
    }

    override suspend fun checkOral(
        source: TaskSource,
        task: IdentifiedTask,
        answer: String,
        attempt: Int,
        previousAnswers: List<String>,
    ): OralCheck {
        oralCalls += OralCall(answer, attempt, previousAnswers, source)
        oralGate?.await()
        maybeFail()
        return orals.removeFirstOrNull() ?: OralCheck(true, "Молодец, запиши это в тетрадь.")
    }

    override suspend fun checkNotebook(
        source: TaskSource,
        task: IdentifiedTask,
        notebook: PageImage,
        acceptedOral: String?,
    ): NotebookCheck {
        notebookCalls += NotebookCall(notebook, acceptedOral)
        maybeFail()
        return notebooks.removeFirstOrNull() ?: NotebookCheck(true, "Всё верно!", emptyList())
    }
}

fun task(mode: AnswerMode = AnswerMode.ORAL_THEN_WRITE, correct: Boolean = true, reply: String = "Верно, это упражнение 5.") =
    IdentifiedTask("Упражнение 5", "Реши пример.", "2+3", mode, correct, reply)

/** Фото страницы «на диске» в памяти; [loadGate] имитирует медленное чтение. */
class FakeStash : PageStash {
    val files = mutableMapOf<String, PageImage>()
    var loadGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun save(image: PageImage): String {
        val path = "файл-${files.size}"
        files[path] = image
        return path
    }

    override suspend fun load(path: String): PageImage? {
        loadGate?.await()
        return files[path]
    }
}
