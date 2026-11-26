package by.semya.domashka.ui.screens

import by.semya.domashka.core.homework.AnswerMode
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.ui.viewmodel.HistoryTab
import by.semya.domashka.core.homework.TaskRecord
import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.homework.IdentifiedTask
import androidx.compose.ui.unit.sp
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.text.selection.SelectionContainer
import android.content.Context
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.lesson.LessonRecord
import by.semya.domashka.core.lesson.QuestionOutcome
import by.semya.domashka.core.lesson.QuestionResult
import by.semya.domashka.core.lesson.QuestionSource
import by.semya.domashka.core.reading.ReadingResult
import by.semya.domashka.core.reading.WordMark
import by.semya.domashka.core.reading.WordStatus
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.HistoryUiState
import by.semya.domashka.ui.viewmodel.HistoryViewModel

/** История занятий: список и подробности по нажатию. */
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: HistoryViewModel = viewModel { HistoryViewModel(container.historyStore, container.pupilStore) }
    val state by vm.state.collectAsStateWithLifecycle()
    val inDetails = state.selected != null || state.selectedTask != null
    // «Назад» из подробностей — к списку, а не с экрана
    BackHandler(enabled = inDetails, onBack = vm::close)
    HistoryContent(
        state,
        onOpen = vm::open,
        onRetry = vm::load,
        onBack = { if (inDetails) vm.close() else onBack() },
        onTab = vm::showTab,
        onOpenTask = vm::openTask,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryContent(
    state: HistoryUiState,
    onOpen: (String) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
    onTab: (HistoryTab) -> Unit = {},
    onOpenTask: (String) -> Unit = {},
) {
    ScreenFrame(title = stringResource(R.string.history_title), onBack = onBack) {
        val selected = state.selected
        val selectedTask = state.selectedTask
        val tabs = selected == null && selectedTask == null && !state.loading && state.error == null
        if (tabs) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                HistoryTab.entries.forEachIndexed { index, tab ->
                    SegmentedButton(
                        selected = state.tab == tab,
                        onClick = { onTab(tab) },
                        shape = SegmentedButtonDefaults.itemShape(index, HistoryTab.entries.size),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(
                            stringResource(if (tab == HistoryTab.LESSONS) R.string.history_tab_lessons else R.string.history_tab_tasks),
                            fontSize = 18.sp,
                        )
                    }
                }
            }
        }
        when {
            selected != null -> LessonDetails(selected)
            selectedTask != null -> TaskDetails(selectedTask)
            state.loading -> LoadingLine(stringResource(R.string.history_loading))
            state.error != null -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(state.error.asString(), style = MaterialTheme.typography.titleMedium)
                BigButton(stringResource(R.string.retry), onRetry)
            }
            state.tab == HistoryTab.TASKS -> if (state.tasks.isEmpty()) {
                Text(
                    stringResource(R.string.history_tasks_empty),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(top = 24.dp),
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    state.tasks.forEach { TaskRow(it, onClick = { onOpenTask(it.id) }) }
                }
            }
            state.lessons.isEmpty() -> Text(
                stringResource(R.string.history_empty),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(top = 24.dp),
            )
            else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.lessons.forEach { LessonRow(it, onClick = { _ -> onOpen(it.id) }) }
            }
        }
    }
}

@Composable
private fun outcomeLabel(outcome: TaskOutcome): String = stringResource(
    when (outcome) {
        TaskOutcome.DONE -> R.string.history_task_done
        TaskOutcome.DONE_WITH_MISTAKES -> R.string.history_task_with_mistakes
        TaskOutcome.POSTPONED -> R.string.history_task_postponed
        TaskOutcome.ABANDONED -> R.string.history_task_abandoned
    },
)

private fun taskTitle(task: IdentifiedTask): String =
    listOfNotNull(task.number, task.instruction.takeIf { it.isNotBlank() }).joinToString(". ")

@Composable
private fun TaskRow(record: TaskRecord, onClick: () -> Unit) {
    val context = LocalContext.current
    Card(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(dateText(context, record.at), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(
                stringResource(R.string.history_task_line, record.subject.title, outcomeLabel(record.outcome)),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(taskTitle(record.task), maxLines = 2, style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(R.string.history_task_attempts, record.oralAnswers.size),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun TaskDetails(record: TaskRecord) {
    val context = LocalContext.current
    val none = stringResource(R.string.history_task_nothing)
    // Всё выделяется и копируется: долгое нажатие на тексте
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(dateText(context, record.at), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.history_task_line, record.subject.title, outcomeLabel(record.outcome)),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(stringResource(R.string.history_language, record.language.title), style = MaterialTheme.typography.bodyMedium)
            Text(
                if (record.bookTitle != null && record.pageLabel != null) {
                    stringResource(R.string.history_task_book, record.bookTitle!!, record.pageLabel!!)
                } else stringResource(R.string.history_task_photo),
                style = MaterialTheme.typography.bodyMedium,
            )
            DetailBlock(R.string.history_task_instruction, listOf(taskTitle(record.task)))
            if (record.task.material.isNotBlank()) DetailBlock(null, listOf(record.task.material))
            Text(stringResource(R.string.history_task_attempts, record.oralAnswers.size), style = MaterialTheme.typography.titleMedium)
            DetailBlock(R.string.history_task_oral, record.oralAnswers.mapIndexed { i, a -> "${i + 1}. $a" }.ifEmpty { listOf(none) })
            DetailBlock(R.string.history_task_hints, record.hints.mapIndexed { i, a -> "${i + 1}. $a" }.ifEmpty { listOf(none) })
            DetailBlock(R.string.history_task_notebook, record.notebookResults.mapIndexed { i, a -> "${i + 1}. $a" }.ifEmpty { listOf(none) })
        }
    }
}

@Composable
private fun DetailBlock(title: Int?, lines: List<String>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (title != null) Text(stringResource(title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        lines.forEach { Text(it, style = MaterialTheme.typography.bodyLarge) }
    }
}

private fun dateText(context: Context, millis: Long): String =
    DateUtils.formatDateTime(
        context,
        millis,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR,
    )

@Composable
private fun notReachedSuffix(count: Int): String =
    if (count > 0) stringResource(R.string.history_not_reached, count) else ""

private fun answeredCount(record: LessonRecord): Int =
    record.questions.count { it.result != QuestionResult.NOT_ANSWERED }

@Composable
private fun LessonRow(record: LessonRecord, onClick: (LessonRecord) -> Unit) {
    val context = LocalContext.current
    Card(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onClick(record) },
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(dateText(context, record.startedAt), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(record.text, maxLines = 2, style = MaterialTheme.typography.bodyLarge)
            val reading = record.reading
            if (reading != null) {
                Text(
                    stringResource(
                        R.string.history_reading_line,
                        formatWordsPerMinute(context, reading.wordsPerMinute),
                        reading.skippedInsideCount,
                        reading.misreadCount,
                    ) + notReachedSuffix(reading.notReachedCount),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(stringResource(R.string.history_no_reading), style = MaterialTheme.typography.bodyMedium)
            }
            if (record.questions.isNotEmpty()) {
                Text(
                    stringResource(R.string.history_questions_line, answeredCount(record), record.questions.size),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun LessonDetails(record: LessonRecord) {
    val context = LocalContext.current
    // Выделяется и копируется (критерий 1)
    SelectionContainer {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(dateText(context, record.startedAt), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.history_language, record.language.title), style = MaterialTheme.typography.bodyMedium)
        val reading = record.reading
        if (reading != null) {
            MarkedText(reading, fontSize = 20, selectable = false)
            Text(stringResource(R.string.marks_legend), style = MaterialTheme.typography.bodyMedium)
            Text(readingStatsLine(reading), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(
                    R.string.history_counts,
                    reading.readCount,
                    reading.skippedInsideCount,
                    reading.misreadCount,
                ) + notReachedSuffix(reading.notReachedCount),
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            Text(record.text, style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.history_no_reading), style = MaterialTheme.typography.bodyMedium)
        }
        if (record.feedback.isNotBlank()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.history_feedback), style = MaterialTheme.typography.labelLarge)
                    Text(record.feedback, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        if (record.questions.isNotEmpty()) {
            Text(
                stringResource(
                    if (record.questionSource == QuestionSource.PAGE) R.string.history_questions_page
                    else R.string.history_questions_generated,
                ),
                style = MaterialTheme.typography.titleMedium,
            )
            record.questions.forEachIndexed { i, q -> OutcomeCard(i + 1, q) }
        }
    }
    }
}

@Composable
private fun OutcomeCard(number: Int, q: QuestionOutcome) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("$number. ${q.question}", style = MaterialTheme.typography.titleMedium)
            q.answers.forEach { Text(stringResource(R.string.history_answer, it), style = MaterialTheme.typography.bodyLarge) }
            Text(stringResource(R.string.history_hints, q.hintsUsed), style = MaterialTheme.typography.bodyMedium)
            Text(outcomeText(q.result), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

private val SampleRecord = LessonRecord(
    id = "1",
    startedAt = 1_760_000_000_000,
    text = "Жили-были дед да баба.",
    language = Language.RU,
    reading = ReadingResult(
        listOf(
            WordMark("Жили-были", WordStatus.READ),
            WordMark("дед", WordStatus.SKIPPED),
            WordMark("да", WordStatus.MISREAD, "и"),
            WordMark("баба", WordStatus.READ),
        ),
        durationMs = 20_000,
    ),
    feedback = "Хорошо читаешь!",
    questions = listOf(QuestionOutcome("Кто жил в избушке?", listOf("дед", "дед и баба"), 1, QuestionResult.CORRECT_AFTER_HINT)),
)

@Preview(name = "История, светлая", showBackground = true, heightDp = 600)
@Composable
private fun HistoryLight() = DomashkaTheme(darkTheme = false) {
    HistoryContent(HistoryUiState(loading = false, lessons = listOf(SampleRecord, SampleRecord.copy(id = "2", reading = null))), {}, {}, {})
}

@Preview(name = "История, пусто, тёмная", showBackground = true)
@Composable
private fun HistoryEmptyDark() = DomashkaTheme(darkTheme = true) {
    HistoryContent(HistoryUiState(loading = false), {}, {}, {})
}

private val SampleTask = TaskRecord(
    id = "t1",
    at = 1_760_000_000_000,
    subject = Subject.RUSSIAN,
    language = Language.RU,
    bookTitle = "Русский язык, 2 класс",
    pageLabel = "34",
    task = IdentifiedTask("Упражнение 5", "Спиши, вставь пропущенные буквы.", "ш_ла, м_шина", AnswerMode.WRITE_ONLY, true, "Верно."),
    oralAnswers = listOf("шила", "ши́ла"),
    hints = listOf("Подумай ещё: какое правило ты знаешь про буквы после «ж» и «ш»?"),
    notebookResults = listOf("В слове «машина» пропущена буква.", "Всё верно."),
    outcome = TaskOutcome.DONE,
)

@Preview(name = "Задания, светлая", showBackground = true, heightDp = 600)
@Composable
private fun HistoryTasksLight() = DomashkaTheme(darkTheme = false) {
    HistoryContent(
        HistoryUiState(loading = false, tab = HistoryTab.TASKS, tasks = listOf(SampleTask, SampleTask.copy(id = "t2", outcome = TaskOutcome.POSTPONED))),
        {}, {}, {},
    )
}

@Preview(name = "Задание, тёмная", showBackground = true, heightDp = 900)
@Composable
private fun HistoryTaskDetailsDark() = DomashkaTheme(darkTheme = true) {
    HistoryContent(HistoryUiState(loading = false, tasks = listOf(SampleTask), selectedTask = SampleTask), {}, {}, {})
}

@Preview(name = "Занятие, тёмная", showBackground = true, heightDp = 800)
@Composable
private fun HistoryDetailsDark() = DomashkaTheme(darkTheme = true) {
    HistoryContent(HistoryUiState(loading = false, lessons = listOf(SampleRecord), selected = SampleRecord), {}, {}, {})
}
