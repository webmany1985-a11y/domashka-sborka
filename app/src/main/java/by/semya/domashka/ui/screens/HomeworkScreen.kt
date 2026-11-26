package by.semya.domashka.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.book.BookFormat
import by.semya.domashka.core.book.BookInfo
import by.semya.domashka.core.homework.AnswerMode
import by.semya.domashka.core.homework.IdentifiedTask
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.core.homework.TaskFlowState
import by.semya.domashka.core.homework.TaskStep
import by.semya.domashka.storage.PhotoFiles
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.HomeworkBusy
import by.semya.domashka.ui.viewmodel.HomeworkStage
import by.semya.domashka.ui.viewmodel.HomeworkUiState
import by.semya.domashka.ui.viewmodel.HomeworkViewModel
import by.semya.domashka.ui.viewmodel.SettingsStoreSource

/** Все действия экрана «Домашнее задание» — чтобы превью и тесты подставляли пустые. */
data class HomeworkCallbacks(
    val onSubject: (Subject) -> Unit = {},
    val onTextbook: () -> Unit = {},
    val onTakePagePhoto: () -> Unit = {},
    val onPickPagePhoto: () -> Unit = {},
    val onLanguage: (Language) -> Unit = {},
    val onFindTextbook: () -> Unit = {},
    val onBook: (String) -> Unit = {},
    val onPageNumber: (String) -> Unit = {},
    val onOpenPage: () -> Unit = {},
    val onViewPage: () -> Unit = {},
    val onMic: () -> Unit = {},
    val onMicAnyway: () -> Unit = {},
    val onStopListening: () -> Unit = {},
    val onSubmitText: (String) -> Unit = {},
    val onWritten: () -> Unit = {},
    val onFixed: () -> Unit = {},
    val onTakeNotebookPhoto: () -> Unit = {},
    val onPostpone: () -> Unit = {},
    val onNextTask: () -> Unit = {},
    val onFinish: () -> Unit = {},
    val onRepeat: () -> Unit = {},
    val onStopSpeaking: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onReloadBooks: () -> Unit = {},
    val onBack: () -> Unit = {},
)

/** «Домашнее задание»: предмет → источник → страница → задание по шагам, для ребёнка 7–8 лет. */
@Composable
fun HomeworkScreen(
    onBack: () -> Unit,
    onFindTextbook: () -> Unit,
    onViewPdfPage: (bookId: String, page: Int) -> Unit,
    /** Задание начато / закончено — для отметки в записи стека, переживающей выгрузку процесса. */
    onTaskInProgress: (Boolean) -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: HomeworkViewModel = viewModel {
        HomeworkViewModel(
            savedState = createSavedStateHandle(),
            checker = container.homeworkChecker,
            speechInput = container.speechInput,
            speechOutput = container.speechOutput,
            historyStore = container.historyStore,
            settings = SettingsStoreSource(container.settingsStore),
            shelf = container.bookShelf,
            journal = container.journal,
            stash = container.pageStash,
            diaryStore = container.diaryStore,
            activeTask = container.activeTask,
            pupils = container.pupilStore,
            diaryOf = container.pupilData::diary,
            historyOf = container.pupilData::history,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val inProgress = state.taskInProgress
    LaunchedEffect(inProgress) { onTaskInProgress(inProgress) }
    val photoFiles = container.photoFiles

    val leave = { if (!vm.onBack()) onBack() }
    BackHandler(onBack = leave)

    // Адрес снимка переживает поворот: камера отвечает уже пересозданному экрану
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    // Для чего снимок — тоже переживает поворот и перезапуск: иначе тетрадь примут за страницу
    var photoForNotebook by rememberSaveable { mutableStateOf(false) }
    var showPhoto by rememberSaveable { mutableStateOf(false) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingUri
        if (ok && uri != null) {
            if (photoForNotebook) {
                // Рукопись мелкая: тетрадь уходит крупнее, чем печатная страница
                vm.onNotebookPhoto { photoFiles.readForModel(uri, PhotoFiles.NOTEBOOK_MAX_SIDE) }
            } else {
                vm.onPagePhoto { photoFiles.readForModel(uri) }
            }
        }
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.onPagePhoto { photoFiles.readForModel(uri) }
    }
    val takePhoto = { forNotebook: Boolean ->
        try {
            photoForNotebook = forNotebook
            val uri = photoFiles.newPhotoUri()
            pendingUri = uri
            takePicture.launch(uri)
        } catch (e: android.content.ActivityNotFoundException) {
            vm.onCameraUnavailable()
        }
    }
    val mic = rememberMicAction(onDenied = vm::onMicDenied, onGranted = vm::startListening)

    val callbacks = HomeworkCallbacks(
        onSubject = vm::chooseSubject,
        onTextbook = vm::chooseTextbook,
        onTakePagePhoto = { takePhoto(false) },
        onPickPagePhoto = {
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onLanguage = vm::chooseLanguage,
        onFindTextbook = onFindTextbook,
        onBook = vm::chooseBook,
        onPageNumber = vm::onPageNumber,
        onOpenPage = vm::openPage,
        onViewPage = {
            val pdfPage = state.viewPdfPage
            val bookId = state.bookId
            if (pdfPage != null && bookId != null) onViewPdfPage(bookId, pdfPage) else showPhoto = true
        },
        onMic = mic,
        onMicAnyway = vm::startListeningAnyway,
        onStopListening = vm::stopListening,
        onSubmitText = vm::submitText,
        onWritten = {
            vm.onWritten()
            takePhoto(true)
        },
        onFixed = {
            vm.onFixed()
            takePhoto(true)
        },
        onTakeNotebookPhoto = { takePhoto(true) },
        onPostpone = vm::postpone,
        onNextTask = vm::nextTask,
        onFinish = {
            vm.leave()
            onBack()
        },
        onRepeat = vm::repeat,
        onStopSpeaking = vm::stopSpeaking,
        onRetry = vm::retry,
        onReloadBooks = vm::reloadBooks,
        onBack = leave,
    )
    HomeworkContent(state, callbacks)
    if (showPhoto) {
        PagePhotoDialog(image = vm.pagePreview()?.bytes, onClose = { showPhoto = false })
    }
}

@Composable
fun HomeworkContent(state: HomeworkUiState, cb: HomeworkCallbacks) {
    ScreenFrame(title = stringResource(R.string.homework_title), onBack = cb.onBack, scrollable = false) {
        // Из дневника: что задано — перед глазами на всех шагах
        state.diaryNote?.let { DiaryNote(it) }
        when (state.stage) {
            HomeworkStage.SUBJECT -> SubjectStage(cb)
            HomeworkStage.SOURCE -> SourceStage(state, cb)
            HomeworkStage.BOOKS -> BooksStage(state, cb)
            HomeworkStage.PAGE -> PageStage(state, cb)
            HomeworkStage.TASK -> TaskStage(state, cb)
        }
    }
}

@Composable
private fun DiaryNote(text: String) {
    Card(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Text(
            stringResource(R.string.homework_diary_note, text),
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp),
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            maxLines = 4,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            modifier = Modifier.padding(12.dp),
        )
    }
}

// ---- предмет и источник -------------------------------------------------------

@Composable
private fun StageTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 12.dp),
    )
}

@Composable
private fun SubjectStage(cb: HomeworkCallbacks) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StageTitle(stringResource(R.string.homework_choose_subject))
        Subject.entries.forEach { subject ->
            BigButton(subject.title, { cb.onSubject(subject) }, outlined = subject == Subject.OTHER)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SourceStage(state: HomeworkUiState, cb: HomeworkCallbacks) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StageTitle("${state.subject?.title.orEmpty()}. ${stringResource(R.string.homework_choose_source)}")
        BigButton(stringResource(R.string.homework_source_textbook), cb.onTextbook, icon = R.drawable.ic_book)
        Text(stringResource(R.string.homework_photo_language), style = MaterialTheme.typography.titleMedium)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            Language.entries.forEachIndexed { index, language ->
                SegmentedButton(
                    selected = state.language == language,
                    onClick = { cb.onLanguage(language) },
                    shape = SegmentedButtonDefaults.itemShape(index, Language.entries.size),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(language.title, fontSize = 18.sp) }
            }
        }
        if (state.busy == HomeworkBusy.LOADING_PAGE) {
            LoadingLine(stringResource(R.string.homework_page_loading))
        } else {
            BigButton(stringResource(R.string.homework_source_photo), cb.onTakePagePhoto, icon = R.drawable.ic_camera)
            BigButton(stringResource(R.string.homework_source_pick), cb.onPickPagePhoto, icon = R.drawable.ic_image, outlined = true)
        }
        state.notice?.let { NoticeCard(it) }
        state.error?.let { ErrorCard(it, cb.onRetry) }
    }
}

@Composable
private fun BooksStage(state: HomeworkUiState, cb: HomeworkCallbacks) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StageTitle(stringResource(R.string.homework_choose_book))
        when {
            state.busy == HomeworkBusy.LOADING_BOOKS -> LoadingLine(stringResource(R.string.homework_books_loading))
            state.error != null -> ErrorCard(state.error, cb.onRetry)
            state.books.isEmpty() -> {
                Text(stringResource(R.string.homework_books_empty), style = MaterialTheme.typography.titleMedium)
                BigButton(stringResource(R.string.homework_find_textbook), cb.onFindTextbook, icon = R.drawable.ic_book)
                BigButton(stringResource(R.string.homework_source_photo), cb.onTakePagePhoto, icon = R.drawable.ic_camera, outlined = true)
            }
            else -> state.books.forEach { book ->
                BookCard(book, last = book.id == state.suggestedBookId) { cb.onBook(book.id) }
            }
        }
    }
}

@Composable
private fun BookCard(book: BookInfo, last: Boolean, onClick: () -> Unit) {
    Card(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clickable(onClick = onClick),
        colors = if (last) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
        else CardDefaults.cardColors(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(book.title, style = MaterialTheme.typography.titleLarge)
            if (last) Text(stringResource(R.string.homework_book_last), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PageStage(state: HomeworkUiState, cb: HomeworkCallbacks) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StageTitle(stringResource(R.string.homework_page_title, state.book?.title.orEmpty()))
        OutlinedTextField(
            value = state.pageNumber,
            onValueChange = cb.onPageNumber,
            modifier = Modifier.fillMaxWidth(),
            textStyle = MaterialTheme.typography.headlineMedium,
            label = { Text(stringResource(R.string.homework_page_hint)) },
            singleLine = true,
            isError = state.pageError != null,
            supportingText = state.pageError?.let { error -> { Text(error.asString()) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { cb.onOpenPage() }),
        )
        if (state.busy == HomeworkBusy.LOADING_PAGE) {
            LoadingLine(stringResource(R.string.homework_page_loading))
        } else {
            BigButton(stringResource(R.string.homework_page_next), cb.onOpenPage, enabled = state.pageNumber.isNotBlank())
        }
        state.error?.let { ErrorCard(it, cb.onRetry) }
    }
}

// ---- задание по шагам ----------------------------------------------------------

@Composable
private fun ColumnScope.TaskStage(state: HomeworkUiState, cb: HomeworkCallbacks) {
    val flow = state.flow ?: return
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TaskHeader(state, flow, cb)
        TaskBody(state, flow, cb)
    }
    TaskActions(state, flow, cb)
}

@Composable
private fun TaskHeader(state: HomeworkUiState, flow: TaskFlowState, cb: HomeworkCallbacks) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(
            buildString {
                append(flow.subject.title)
                flow.pageLabel?.let { append(" · ").append(stringResource(R.string.homework_page_line, it)) }
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        if (state.speaking) {
            IconButton(onClick = cb.onStopSpeaking, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_stop), contentDescription = stringResource(R.string.stop_speaking))
            }
        } else if (flow.step != TaskStep.ABANDONED) {
            IconButton(onClick = cb.onRepeat, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_volume), contentDescription = stringResource(R.string.homework_listen_again))
            }
        }
    }
    if (state.canViewPage) {
        SmallTextButton(stringResource(R.string.homework_view_page), cb.onViewPage)
    }
}

@Composable
private fun TaskBody(state: HomeworkUiState, flow: TaskFlowState, cb: HomeworkCallbacks) {
    flow.task?.let { TaskCard(it) }
    val busyText = when (state.busy) {
        HomeworkBusy.FINDING_TASK -> R.string.homework_finding
        HomeworkBusy.CHECKING_ANSWER -> R.string.homework_answer_checking
        HomeworkBusy.CHECKING_NOTEBOOK -> R.string.homework_notebook_checking
        HomeworkBusy.LOADING_PAGE -> R.string.homework_page_loading
        else -> null
    }
    // Что услышал микрофон — пока ребёнок не перешёл к записи
    if (state.heard.isNotBlank() && (flow.step == TaskStep.READ_TASK || flow.step == TaskStep.ORAL)) {
        Text(stringResource(R.string.homework_you_said, state.heard), style = MaterialTheme.typography.titleMedium)
    }
    if (busyText != null) {
        LoadingLine(stringResource(busyText))
    } else {
        state.reply?.takeIf { it.isNotBlank() }?.let { ReplyCard(it) }
        Text(
            stepPrompt(flow),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        if (flow.step == TaskStep.ORAL && flow.stepByStep) {
            Text(
                stringResource(R.string.homework_step_by_step),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
        if (flow.step == TaskStep.PHOTO) {
            Text(stringResource(R.string.homework_photo_hint), style = MaterialTheme.typography.bodyLarge)
        }
        if (flow.step == TaskStep.FIX && flow.lastMistakes.isNotEmpty()) MistakesCard(flow.lastMistakes)
    }
    state.voiceNotice?.let { NoticeCard(it) }
    state.notice?.let { notice ->
        NoticeCard(notice) {
            if (state.canTryAnyway) SmallTextButton(stringResource(R.string.try_anyway), cb.onMicAnyway)
        }
    }
    state.error?.let { ErrorCard(it, cb.onRetry) }
}

@Composable
private fun stepPrompt(flow: TaskFlowState): String = when (flow.step) {
    TaskStep.READ_TASK -> stringResource(if (flow.readAttempts > 0) R.string.homework_read_again else R.string.homework_read_task)
    TaskStep.ORAL -> stringResource(if (flow.hints.isNotEmpty()) R.string.homework_think_again else R.string.homework_answer_aloud)
    TaskStep.WRITE ->
        stringResource(if (flow.task?.mode == AnswerMode.WRITE_ONLY) R.string.homework_write_only else R.string.homework_write)
    TaskStep.PHOTO -> stringResource(R.string.homework_photo_notebook)
    TaskStep.FIX -> stringResource(R.string.homework_fix)
    TaskStep.DONE -> stringResource(R.string.homework_done_title)
    TaskStep.POSTPONED, TaskStep.ABANDONED -> stringResource(R.string.homework_postponed_title)
}

/** Найденное задание — крупно: ребёнок сверяет со страницей. Выделяется и копируется. */
@Composable
private fun TaskCard(task: IdentifiedTask) {
    Card(Modifier.fillMaxWidth()) {
        SelectionContainer {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    task.number?.let { stringResource(R.string.homework_task_number, it) } ?: stringResource(R.string.homework_task_found),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(task.instruction, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 24.sp, lineHeight = 34.sp))
                if (task.material.isNotBlank()) {
                    Text(task.material, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, lineHeight = 32.sp))
                }
            }
        }
    }
}

@Composable
private fun ReplyCard(text: String) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        SelectionContainer {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Composable
private fun MistakesCard(mistakes: List<String>) {
    Card(Modifier.fillMaxWidth()) {
        SelectionContainer {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.homework_mistakes_title), style = MaterialTheme.typography.titleMedium)
                mistakes.forEach { Text("• $it", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp)) }
            }
        }
    }
}

@Composable
private fun TaskActions(state: HomeworkUiState, flow: TaskFlowState, cb: HomeworkCallbacks) {
    val idle = state.busy == HomeworkBusy.NONE
    when (flow.step) {
        TaskStep.READ_TASK, TaskStep.ORAL -> VoiceActions(state, flow, cb)
        TaskStep.WRITE -> BigButton(
            stringResource(R.string.homework_written), cb.onWritten, Modifier.padding(top = 8.dp),
            icon = R.drawable.ic_camera, enabled = idle,
        )
        TaskStep.PHOTO -> if (idle) {
            BigButton(
                stringResource(R.string.homework_photo_notebook), cb.onTakeNotebookPhoto, Modifier.padding(top = 8.dp),
                icon = R.drawable.ic_camera,
            )
        }
        TaskStep.FIX -> BigButton(
            stringResource(R.string.homework_fixed), cb.onFixed, Modifier.padding(top = 8.dp),
            icon = R.drawable.ic_camera, enabled = idle,
        )
        TaskStep.DONE, TaskStep.POSTPONED, TaskStep.ABANDONED -> {
            BigButton(stringResource(R.string.homework_next_task), cb.onNextTask, Modifier.padding(top = 8.dp), enabled = idle)
            BigButton(stringResource(R.string.homework_finish), cb.onFinish, Modifier.padding(top = 8.dp), outlined = true)
        }
    }
    // Отложить: после трёх неверных — крупная кнопка, раньше — мелкая
    if (flow.canPostpone && flow.step != TaskStep.ORAL && flow.step != TaskStep.READ_TASK) {
        SmallTextButton(stringResource(R.string.homework_postpone), cb.onPostpone, enabled = idle)
    }
}

@Composable
private fun VoiceActions(state: HomeworkUiState, flow: TaskFlowState, cb: HomeworkCallbacks) {
    var typed by rememberSaveable { mutableStateOf("") }
    val idle = state.busy == HomeworkBusy.NONE
    if (state.listening) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        Text(
            state.partial.ifBlank { stringResource(R.string.reading_listening) },
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(vertical = 4.dp),
            maxLines = 2,
        )
        BigButton(stringResource(R.string.answer_done), cb.onStopListening, icon = R.drawable.ic_stop)
    } else {
        BigButton(
            stringResource(if (flow.step == TaskStep.READ_TASK) R.string.homework_read_task_button else R.string.homework_answer_button),
            cb.onMic, Modifier.padding(top = 8.dp), icon = R.drawable.ic_mic, enabled = idle,
        )
    }
    if (flow.step == TaskStep.ORAL && flow.canPostpone) {
        if (flow.stepByStep) {
            BigButton(stringResource(R.string.homework_postpone), cb.onPostpone, Modifier.padding(top = 8.dp), outlined = true, enabled = idle)
        } else {
            SmallTextButton(stringResource(R.string.homework_postpone), cb.onPostpone, enabled = idle)
        }
    }
    // Запасной путь: напечатать, если речь не распознаётся
    Row(Modifier.padding(top = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = typed,
            onValueChange = { typed = it },
            modifier = Modifier.weight(1f),
            placeholder = { Text(stringResource(R.string.homework_type_hint)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = {
                cb.onSubmitText(typed)
                typed = ""
            }),
            maxLines = 3,
        )
        IconButton(
            onClick = {
                cb.onSubmitText(typed)
                typed = ""
            },
            enabled = typed.isNotBlank() && idle,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.homework_send))
        }
    }
}

// ---- просмотр фото страницы -----------------------------------------------------

@Composable
private fun PagePhotoDialog(image: ByteArray?, onClose: () -> Unit) {
    val bitmap = remember(image) {
        image?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.asImageBitmap()
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.homework_view_page_close))
            }
        },
        text = {
            if (bitmap != null) {
                Image(
                    bitmap,
                    contentDescription = stringResource(R.string.homework_page_image_description),
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                )
            } else {
                Text(stringResource(R.string.homework_page_empty))
            }
        },
    )
}

// ---- превью ----------------------------------------------------------------------

private val SampleTask = IdentifiedTask(
    number = "Упражнение 5",
    instruction = "Спиши. Вставь пропущенные буквы.",
    material = "ш_ла, м_шина, ж_раф",
    mode = AnswerMode.ORAL_THEN_WRITE,
    readCorrectly = true,
    reply = "Верно, это упражнение 5.",
)

private fun sampleFlow(step: TaskStep, hints: List<String> = emptyList()) = TaskFlowState(
    subject = Subject.RUSSIAN,
    language = Language.RU,
    bookTitle = "Русский язык, 2 класс",
    pageLabel = "34",
    step = step,
    task = SampleTask,
    oralAnswers = hints.map { "ответ" },
    hints = hints,
)

private val SampleBooks = listOf(
    BookInfo("1", "Русский язык, 2 класс", null, BookFormat.PDF, Language.RU, 1, 1),
    BookInfo("2", "Математика, 2 класс", null, BookFormat.PDF, Language.RU, 2, 1),
)

@Preview(name = "Предмет, светлая", showBackground = true, heightDp = 800)
@Composable
private fun HomeworkSubjectLight() = DomashkaTheme(darkTheme = false) { HomeworkContent(HomeworkUiState(), HomeworkCallbacks()) }

@Preview(name = "Учебники, тёмная", showBackground = true, heightDp = 700)
@Composable
private fun HomeworkBooksDark() = DomashkaTheme(darkTheme = true) {
    HomeworkContent(
        HomeworkUiState(stage = HomeworkStage.BOOKS, subject = Subject.RUSSIAN, books = SampleBooks, suggestedBookId = "1"),
        HomeworkCallbacks(),
    )
}

@Preview(name = "Устный ответ, светлая", showBackground = true, heightDp = 800)
@Composable
private fun HomeworkOralLight() = DomashkaTheme(darkTheme = false) {
    HomeworkContent(
        HomeworkUiState(
            stage = HomeworkStage.TASK, flow = sampleFlow(TaskStep.ORAL, listOf("подсказка", "подсказка", "подсказка")),
            heard = "шала", reply = "Подумай ещё. Какая буква пишется после «ш» в слове «шила»?", canViewPage = true,
        ),
        HomeworkCallbacks(),
    )
}

@Preview(name = "Ошибки в тетради, тёмная", showBackground = true, heightDp = 800)
@Composable
private fun HomeworkFixDark() = DomashkaTheme(darkTheme = true) {
    HomeworkContent(
        HomeworkUiState(
            stage = HomeworkStage.TASK,
            flow = sampleFlow(TaskStep.FIX).copy(lastMistakes = listOf("В слове «машина» пропущена буква."), lastNotebookFailed = true),
            reply = "Почти всё верно, одно место нужно проверить.",
        ),
        HomeworkCallbacks(),
    )
}

@Preview(name = "Готово, светлая", showBackground = true, heightDp = 700)
@Composable
private fun HomeworkDoneLight() = DomashkaTheme(darkTheme = false) {
    HomeworkContent(
        HomeworkUiState(stage = HomeworkStage.TASK, flow = sampleFlow(TaskStep.DONE), reply = "Молодец! Всё записано верно."),
        HomeworkCallbacks(),
    )
}

@Preview(name = "Из дневника, светлая", showBackground = true, heightDp = 700)
@Composable
private fun HomeworkFromDiaryLight() = DomashkaTheme(darkTheme = false) {
    HomeworkContent(
        HomeworkUiState(
            stage = HomeworkStage.PAGE, subject = Subject.MATH, pageNumber = "34",
            book = SampleBooks[1], diaryNote = "с. 34, упр. 5; выучить таблицу на 3",
        ),
        HomeworkCallbacks(),
    )
}

@Preview(name = "Ошибка сети, тёмная", showBackground = true, heightDp = 700)
@Composable
private fun HomeworkErrorDark() = DomashkaTheme(darkTheme = true) {
    HomeworkContent(
        HomeworkUiState(
            stage = HomeworkStage.TASK, flow = sampleFlow(TaskStep.ORAL),
            error = by.semya.domashka.ui.viewmodel.UiError(UiText.Raw("Нет связи с интернетом. Проверьте сеть.")),
        ),
        HomeworkCallbacks(),
    )
}
