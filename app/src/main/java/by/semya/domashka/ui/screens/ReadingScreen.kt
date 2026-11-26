package by.semya.domashka.ui.screens

import by.semya.domashka.ui.viewmodel.ClipboardTextCopier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.text.selection.SelectionContainer
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.ui.text.withStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.lesson.QuestionFlowState
import by.semya.domashka.core.lesson.QuestionOutcome
import by.semya.domashka.core.lesson.QuestionResult
import by.semya.domashka.core.lesson.QuestionSource
import by.semya.domashka.core.lesson.QuestionStep
import by.semya.domashka.core.reading.ReadingResult
import by.semya.domashka.core.reading.WordMark
import by.semya.domashka.core.reading.WordStatus
import by.semya.domashka.ui.LessonSession
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.ReadingStep
import by.semya.domashka.ui.viewmodel.ReadingUiState
import by.semya.domashka.ui.viewmodel.ReadingViewModel
import by.semya.domashka.ui.viewmodel.SettingsStoreSource
import by.semya.domashka.ui.viewmodel.UiError

/** Что экран чтения умеет просить у ViewModel. Для превью — пустые действия. */
data class ReadingCallbacks(
    val onTakePhoto: () -> Unit = {},
    val onCopyGlossary: () -> Unit = {},
    val onPickPhoto: () -> Unit = {},
    val onEnterText: () -> Unit = {},
    val onLibrary: () -> Unit = {},
    val onNextFragment: () -> Unit = {},
    val onTextChange: (String) -> Unit = {},
    val onLanguage: (Language) -> Unit = {},
    val onStartReading: () -> Unit = {},
    val onStartReadingAnyway: () -> Unit = {},
    val onAnswerAnyway: () -> Unit = {},
    val onFinishReading: () -> Unit = {},
    val onReadAgain: () -> Unit = {},
    val onNewPage: () -> Unit = {},
    val onToQuestions: () -> Unit = {},
    val onRepeatQuestion: () -> Unit = {},
    val onAnswer: () -> Unit = {},
    val onStopAnswer: () -> Unit = {},
    val onNextQuestion: () -> Unit = {},
    val onStopSpeaking: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDone: () -> Unit = {},
)

@Composable
fun ReadingScreen(onBack: () -> Unit, onLibrary: () -> Unit) {
    val container = LocalAppContainer.current
    val copier = ClipboardTextCopier(LocalContext.current)
    val copyLabel = stringResource(R.string.reading_glossary_title)
    val vm: ReadingViewModel = viewModel {
        ReadingViewModel(
            savedState = createSavedStateHandle(),
            assistant = container.assistant,
            speechInput = container.speechInput,
            speechOutput = container.speechOutput,
            historyStore = container.historyStore,
            settings = SettingsStoreSource(container.settingsStore),
            session = LessonSession.shared,
            library = container.bookShelf,
            journal = container.journal,
            copier = copier,
            pupils = container.pupilStore,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val photoFiles = container.photoFiles

    // Выход сохраняет занятие, если чтение уже было
    val leave = {
        vm.leave()
        onBack()
    }
    BackHandler(onBack = leave)

    // Адрес снимка переживает поворот: камера отвечает уже пересозданному экрану
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingUri
        if (ok && uri != null) vm.recognize { photoFiles.readForModel(uri) }
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.recognize { photoFiles.readForModel(uri) }
    }
    val readMic = rememberMicAction(onDenied = vm::onMicDenied, onGranted = vm::startReading)
    val answerMic = rememberMicAction(onDenied = vm::onMicDenied, onGranted = vm::startAnswer)

    val callbacks = ReadingCallbacks(
        onCopyGlossary = { vm.copyGlossary(copyLabel) },
        onTakePhoto = {
            try {
                val uri = photoFiles.newPhotoUri()
                pendingUri = uri
                takePicture.launch(uri)
            } catch (e: android.content.ActivityNotFoundException) {
                vm.onCameraUnavailable()
            }
        },
        onPickPhoto = {
            pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onEnterText = vm::enterTextManually,
        onLibrary = onLibrary,
        onNextFragment = vm::nextFragment,
        onTextChange = vm::onTextChange,
        onLanguage = vm::onLanguageChange,
        onStartReading = readMic,
        onStartReadingAnyway = vm::startReadingAnyway,
        onAnswerAnyway = vm::startAnswerAnyway,
        onFinishReading = vm::finishReading,
        onReadAgain = vm::readAgain,
        onNewPage = vm::newPage,
        onToQuestions = vm::goToQuestions,
        onRepeatQuestion = vm::repeatQuestion,
        onAnswer = answerMic,
        onStopAnswer = vm::stopAnswer,
        onNextQuestion = vm::nextQuestion,
        onStopSpeaking = vm::stopSpeaking,
        onRetry = vm::retry,
        onDone = leave,
    )
    ReadingContent(state, callbacks, onBack = leave)
}

@Composable
fun ReadingContent(state: ReadingUiState, callbacks: ReadingCallbacks, onBack: () -> Unit) {
    ScreenFrame(
        title = if (state.check) "Проверка чтения" else stringResource(R.string.reading_title),
        onBack = onBack,
        scrollable = state.step != ReadingStep.READING,
    ) {
        when (state.step) {
            ReadingStep.PHOTO -> PhotoStep(state, callbacks)
            ReadingStep.EDIT -> EditStep(state, callbacks)
            ReadingStep.READING -> ListeningStep(state, callbacks)
            ReadingStep.RESULT -> ResultStep(state, callbacks)
            ReadingStep.QUESTIONS -> QuestionsStep(state, callbacks)
            ReadingStep.DONE -> DoneStep(state, callbacks)
        }
    }
}

private val ReadingTextStyle: TextStyle
    @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontSize = 24.sp, lineHeight = 36.sp)

/** «Пояснения» учебника под текстом: мельче основного текста, но читаемо; ударения сохранены. */
@Composable
private fun Glossary(items: List<String>, copiedText: String?, onCopy: () -> Unit) {
    if (items.isEmpty()) return
    val copied = copiedText != null && copiedText == items.joinToString("\n")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.reading_glossary_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            val copyDescription = stringResource(R.string.copy_glossary_description)
            SmallTextButton(
                stringResource(if (copied) R.string.copied else R.string.copy_text),
                onCopy,
                Modifier.semantics { contentDescription = copyDescription },
            )
        }
        // Пояснения выделяются и копируются: долгое нажатие или кнопка «Копировать»
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items.forEach {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 26.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

// ---- шаг 1 ----------------------------------------------------------------

@Composable
private fun PhotoStep(state: ReadingUiState, cb: ReadingCallbacks) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (state.bookLoading) {
            LoadingLine(stringResource(R.string.book_loading), Modifier.padding(vertical = 48.dp))
        } else if (state.recognizing) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                CircularProgressIndicator(Modifier.size(56.dp))
                Text(stringResource(R.string.reading_recognizing), style = MaterialTheme.typography.titleLarge)
            }
        } else {
            BigButton(stringResource(R.string.reading_take_photo), cb.onTakePhoto, icon = R.drawable.ic_camera)
            BigButton(
                stringResource(R.string.reading_pick_photo),
                cb.onPickPhoto,
                icon = R.drawable.ic_image,
                outlined = true,
            )
            BigButton(
                stringResource(R.string.reading_my_books),
                cb.onLibrary,
                icon = R.drawable.ic_book,
                outlined = true,
            )
            SmallTextButton(stringResource(R.string.reading_enter_text), cb.onEnterText)
        }
        state.notice?.let { NoticeCard(it) }
        state.error?.let { ErrorCard(it, cb.onRetry) }
    }
}

// ---- шаг 2 ----------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditStep(state: ReadingUiState, cb: ReadingCallbacks) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        state.book?.let { book ->
            Text(
                if (book.pages != null) stringResource(R.string.reading_from_book_pages, book.title, book.pages)
                else stringResource(R.string.reading_from_book, book.title, book.chapter + 1, book.fragment + 1, book.fragmentCount),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(stringResource(R.string.reading_language), style = MaterialTheme.typography.titleMedium)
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
        OutlinedTextField(
            value = state.text,
            onValueChange = cb.onTextChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = 6,
            textStyle = ReadingTextStyle,
            label = { Text(stringResource(R.string.reading_text_label)) },
            supportingText = { Text(stringResource(R.string.reading_text_hint)) },
        )
        if (state.pageQuestions.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.reading_page_questions), style = MaterialTheme.typography.titleMedium)
                        state.pageQuestions.forEachIndexed { i, q ->
                            Text("${i + 1}. $q", style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
        Glossary(state.glossary, state.copiedText, cb.onCopyGlossary)
        state.notice?.let { notice ->
            NoticeCard(notice) {
                if (state.canTryAnyway) {
                    SmallTextButton(stringResource(R.string.try_anyway), cb.onStartReadingAnyway)
                }
                if (state.text.isNotBlank()) {
                    SmallTextButton(stringResource(R.string.reading_skip_to_questions), cb.onToQuestions)
                }
            }
        }
        state.error?.let { ErrorCard(it, cb.onRetry) }
        BigButton(
            stringResource(R.string.reading_start),
            cb.onStartReading,
            icon = R.drawable.ic_mic,
            enabled = state.text.isNotBlank() && !state.questionsLoading,
        )
        if (state.questionsLoading) LoadingLine(stringResource(R.string.questions_loading))
        SmallTextButton(stringResource(R.string.reading_other_photo), cb.onNewPage)
    }
}

// ---- шаг 3 ----------------------------------------------------------------

@Composable
private fun ListeningStep(state: ReadingUiState, cb: ReadingCallbacks) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
        ) {
            // Слова загораются по мере чтения
            val lit = MaterialTheme.colorScheme.primary
            val litBg = MaterialTheme.colorScheme.primaryContainer
            val end = state.liveEnd.coerceIn(0, state.text.length)
            Text(
                androidx.compose.ui.text.buildAnnotatedString {
                    withStyle(androidx.compose.ui.text.SpanStyle(color = lit, background = litBg)) { append(state.text.substring(0, end)) }
                    append(state.text.substring(end))
                },
                style = ReadingTextStyle,
            )
            Spacer(Modifier.height(16.dp))
            Glossary(state.glossary, state.copiedText, cb.onCopyGlossary)
        }
        if (state.check) {
            Text(
                if (state.liveWpm > 0) "⏱ ${state.liveWpm} ${by.semya.domashka.core.reading.ReadingNorm.wordsWord(state.liveWpm)} в минуту" else "⏱ считаю скорость…",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            state.normNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
        if (state.listening) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(stringResource(R.string.reading_listening), style = MaterialTheme.typography.titleMedium)
        } else if (state.error == null) {
            Text(stringResource(R.string.reading_mic_starting), style = MaterialTheme.typography.titleMedium)
        }
        if (state.partial.isNotBlank()) {
            Text(
                state.partial,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
            )
        }
        state.error?.let { ErrorCard(it, cb.onRetry) }
        BigButton(
            stringResource(R.string.reading_finish),
            cb.onFinishReading,
            icon = R.drawable.ic_stop,
            enabled = !state.finishing,
        )
    }
}

// ---- шаг 4 ----------------------------------------------------------------

@Composable
private fun ResultStep(state: ReadingUiState, cb: ReadingCallbacks) {
    val result = state.result ?: return
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        MarkedText(result, fontSize = 24)
        Text(stringResource(R.string.marks_legend), style = MaterialTheme.typography.bodyMedium)
        Text(readingStatsLine(result), style = MaterialTheme.typography.titleMedium)
        state.normLine?.let {
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large) {
                Text(it, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
            }
        }
        Feedback(state, cb)
        state.error?.let { ErrorCard(it, cb.onRetry) }
        BigButton(
            stringResource(R.string.reading_to_questions),
            cb.onToQuestions,
            enabled = !state.questionsLoading,
        )
        if (state.questionsLoading) LoadingLine(stringResource(R.string.questions_loading))
        BigButton(stringResource(R.string.reading_again), cb.onReadAgain, outlined = true)
    }
}

@Composable
private fun Feedback(state: ReadingUiState, cb: ReadingCallbacks) {
    when {
        state.feedbackLoading -> LoadingLine(stringResource(R.string.reading_feedback_loading))
        state.feedback != null -> SpokenCard(state.feedback, state, cb)
    }
}

/** Слова помощника: видны и озвучиваются; рядом «Тише», пока говорит. */
@Composable
private fun SpokenCard(text: String, state: ReadingUiState, cb: ReadingCallbacks) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(Modifier.weight(1f)) {
                Text(text, style = MaterialTheme.typography.titleMedium)
            }
            if (state.speaking) {
                IconButton(onClick = cb.onStopSpeaking, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(R.drawable.ic_stop), contentDescription = stringResource(R.string.stop_speaking))
                }
            }
        }
    }
    state.voiceNotice?.let { NoticeCard(it) }
}

// ---- шаг 5 ----------------------------------------------------------------

@Composable
private fun QuestionsStep(state: ReadingUiState, cb: ReadingCallbacks) {
    val flow = state.flow ?: return
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            stringResource(R.string.question_number, state.shownIndex + 1, flow.questions.size),
            style = MaterialTheme.typography.titleMedium,
        )
        Row(verticalAlignment = Alignment.Top) {
            SelectionContainer(Modifier.weight(1f)) {
                Text(state.shownQuestion.orEmpty(), style = ReadingTextStyle)
            }
            IconButton(onClick = cb.onRepeatQuestion, modifier = Modifier.size(48.dp)) {
                Icon(painterResource(R.drawable.ic_volume), contentDescription = stringResource(R.string.repeat_question))
            }
        }
        state.voiceNotice?.let { NoticeCard(it) }
        if (state.spokenAnswer.isNotBlank()) {
            Text(
                stringResource(R.string.your_answer, state.spokenAnswer),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        when {
            state.checking -> LoadingLine(stringResource(R.string.answer_checking))
            state.answerListening -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(stringResource(R.string.reading_listening), style = MaterialTheme.typography.titleMedium)
                if (state.answerPartial.isNotBlank()) {
                    Text(state.answerPartial, style = MaterialTheme.typography.bodySmall)
                }
                BigButton(stringResource(R.string.answer_done), cb.onStopAnswer, icon = R.drawable.ic_stop)
            }
        }
        state.lastStep?.let { StepCard(it, state, cb) }
        state.notice?.let { notice ->
            NoticeCard(notice) {
                if (state.canTryAnyway) SmallTextButton(stringResource(R.string.try_anyway), cb.onAnswerAnyway)
            }
        }
        state.error?.let { ErrorCard(it, cb.onRetry) }
        if (!state.checking && !state.answerListening) {
            if (state.answerSettled) {
                BigButton(
                    stringResource(if (flow.finished) R.string.finish_lesson else R.string.next_question),
                    cb.onNextQuestion,
                )
            } else {
                BigButton(
                    stringResource(if (state.lastStep is QuestionStep.Hint) R.string.answer_again else R.string.answer),
                    cb.onAnswer,
                    icon = R.drawable.ic_mic,
                )
            }
        }
    }
}

@Composable
private fun StepCard(step: QuestionStep, state: ReadingUiState, cb: ReadingCallbacks) {
    val (title, reply) = when (step) {
        is QuestionStep.Praise -> null to step.reply
        is QuestionStep.Hint ->
            stringResource(R.string.hint_number, step.number, 2) to step.reply
        is QuestionStep.MoveOn -> stringResource(R.string.move_on) to step.reply
    }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            SelectionContainer(Modifier.weight(1f)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    title?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                    Text(reply, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (state.speaking) {
                IconButton(onClick = cb.onStopSpeaking, modifier = Modifier.size(48.dp)) {
                    Icon(painterResource(R.drawable.ic_stop), contentDescription = stringResource(R.string.stop_speaking))
                }
            }
        }
    }
}

// ---- шаг 6 ----------------------------------------------------------------

@Composable
private fun DoneStep(state: ReadingUiState, cb: ReadingCallbacks) {
    val outcomes = state.flow?.outcomes.orEmpty()
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.done_title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        outcomes.forEachIndexed { i, outcome ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${i + 1}. ${outcome.question}", style = MaterialTheme.typography.titleMedium)
                    Text(outcomeText(outcome.result), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        state.error?.let { ErrorCard(it, cb.onRetry) }
        state.notice?.let { NoticeCard(it) }
        if (state.book?.hasNext == true) {
            BigButton(stringResource(R.string.reading_next_fragment), cb.onNextFragment)
            BigButton(stringResource(R.string.done_button), cb.onDone, outlined = true)
        } else {
            if (state.book != null) Text(stringResource(R.string.book_finished), style = MaterialTheme.typography.titleMedium)
            BigButton(stringResource(R.string.done_button), cb.onDone)
        }
    }
}

@Composable
fun outcomeText(result: QuestionResult): String = stringResource(
    when (result) {
        QuestionResult.CORRECT -> R.string.outcome_correct
        QuestionResult.CORRECT_AFTER_HINT -> R.string.outcome_correct_after_hint
        QuestionResult.NOT_ANSWERED -> R.string.outcome_not_answered
    },
)

@Composable
fun LoadingLine(text: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

// ---- превью ---------------------------------------------------------------

private val SampleText = "Жили-были дед да баба. Была у них курочка Ряба."

private val SampleResult = ReadingResult(
    words = listOf(
        WordMark("Жили-были", WordStatus.READ),
        WordMark("дед", WordStatus.READ),
        WordMark("да", WordStatus.SKIPPED),
        WordMark("баба", WordStatus.MISREAD, heard = "бабка"),
        WordMark("Была", WordStatus.READ),
        WordMark("у", WordStatus.READ),
        WordMark("них", WordStatus.READ),
        WordMark("курочка", WordStatus.READ),
        WordMark("Ряба", WordStatus.READ),
    ),
    durationMs = 80_000,
)

private val SampleFlow = QuestionFlowState(
    questions = listOf("Кто жил в избушке?", "Как звали курочку?", "Что снесла курочка?"),
    source = QuestionSource.GENERATED,
)

@Composable
private fun PreviewBody(state: ReadingUiState, dark: Boolean) = DomashkaTheme(darkTheme = dark) {
    ReadingContent(state, ReadingCallbacks(), onBack = {})
}

@Preview(name = "Фото, светлая", showBackground = true)
@Composable
private fun PhotoLight() = PreviewBody(ReadingUiState(), dark = false)

@Preview(name = "Фото, тёмная", showBackground = true)
@Composable
private fun PhotoDark() = PreviewBody(ReadingUiState(), dark = true)

@Preview(name = "Правка текста, светлая", showBackground = true, heightDp = 900)
@Composable
private fun EditLight() = PreviewBody(
    ReadingUiState(
        step = ReadingStep.EDIT,
        text = SampleText,
        pageQuestions = listOf("Кто жил в избушке?"),
        glossary = listOf("Вся худоба́ — все болезни."),
    ),
    dark = false,
)

@Preview(name = "Правка текста, тёмная", showBackground = true, heightDp = 900)
@Composable
private fun EditDark() = PreviewBody(
    ReadingUiState(
        step = ReadingStep.EDIT,
        text = SampleText,
        language = Language.BE,
        notice = UiText.Res(R.string.reading_not_supported_be),
    ),
    dark = true,
)

@Preview(name = "Результат, светлая", showBackground = true, heightDp = 900)
@Composable
private fun ResultLight() = PreviewBody(
    ReadingUiState(
        step = ReadingStep.RESULT,
        text = SampleText,
        result = SampleResult,
        feedback = "Ты хорошо прочитал! Одно слово прочитал иначе — попробуй ещё раз.",
    ),
    dark = false,
)

@Preview(name = "Результат, тёмная", showBackground = true, heightDp = 900)
@Composable
private fun ResultDark() = PreviewBody(
    ReadingUiState(
        step = ReadingStep.RESULT,
        text = SampleText,
        result = SampleResult,
        error = UiError(UiText.Res(R.string.error_no_key)),
    ),
    dark = true,
)

@Preview(name = "Вопрос с подсказкой, светлая", showBackground = true, heightDp = 800)
@Composable
private fun QuestionLight() = PreviewBody(
    ReadingUiState(
        step = ReadingStep.QUESTIONS,
        text = SampleText,
        flow = SampleFlow,
        lastStep = QuestionStep.Hint("Посмотри в первом предложении.", 1),
        spokenAnswer = "Дед",
    ),
    dark = false,
)

@Preview(name = "Вопрос, тёмная", showBackground = true, heightDp = 800)
@Composable
private fun QuestionDark() = PreviewBody(
    ReadingUiState(step = ReadingStep.QUESTIONS, text = SampleText, flow = SampleFlow),
    dark = true,
)

@Preview(name = "Итог, светлая", showBackground = true, heightDp = 800)
@Composable
private fun DoneLight() = PreviewBody(
    ReadingUiState(
        step = ReadingStep.DONE,
        flow = SampleFlow.copy(
            outcomes = listOf(
                QuestionOutcome("Кто жил в избушке?", listOf("дед и баба"), 0, QuestionResult.CORRECT),
                QuestionOutcome("Как звали курочку?", listOf("Маша", "Ряба"), 1, QuestionResult.CORRECT_AFTER_HINT),
            ),
        ),
    ),
    dark = false,
)
