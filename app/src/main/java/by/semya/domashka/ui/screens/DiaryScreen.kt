package by.semya.domashka.ui.screens

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.background
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.ui.UiText
import by.semya.domashka.core.diary.DiaryDraft
import by.semya.domashka.core.diary.DiaryDay
import by.semya.domashka.core.diary.DiaryEntry
import by.semya.domashka.core.diary.DiaryWeek
import by.semya.domashka.core.diary.DiaryWeeks
import by.semya.domashka.core.diary.hasHomework
import by.semya.domashka.core.homework.TaskOutcome
import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.diary.DiarySource
import by.semya.domashka.core.homework.Subject
import by.semya.domashka.ui.viewmodel.LiteratureNames
import by.semya.domashka.storage.PhotoFiles
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.DiaryBucket
import by.semya.domashka.ui.viewmodel.DiaryBusy
import by.semya.domashka.ui.viewmodel.DiaryDays
import by.semya.domashka.ui.viewmodel.DiaryForm
import by.semya.domashka.ui.viewmodel.DiaryProposal
import by.semya.domashka.ui.viewmodel.DiaryUiState
import by.semya.domashka.ui.viewmodel.DiaryViewModel
import by.semya.domashka.ui.viewmodel.TaskPageLocator
import by.semya.domashka.ui.viewmodel.DiaryNav
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Все действия экрана «Дневник» — чтобы превью и тесты подставляли пустые. */
data class DiaryCallbacks(
    val onOpen: (String) -> Unit = {},
    val onCheck: (String) -> Unit = {},
    /** «Стихотворение наизусть» по уроку литературы (сборка 76). */
    val onPoem: (String) -> Unit = {},
    val onSchedule: () -> Unit = {},
    val onGrades: () -> Unit = {},
    val onEdit: (String) -> Unit = {},
    val onToggleChecked: (String) -> Unit = {},
    val onAskDelete: () -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    val onCancelDelete: () -> Unit = {},
    val onPrevWeek: () -> Unit = {},
    val onNextWeek: () -> Unit = {},
    val onThisWeek: () -> Unit = {},
    /** Нажатие на строку урока с заданием — сразу к проверке; долгое нажатие и «⋯» — [onOpen]. */
    val onLessonTap: (String) -> Unit = {},
    val onSelectPupil: (String) -> Unit = {},
    val onSyncSchools: () -> Unit = {},
    val onFormLesson: (String) -> Unit = {},
    val onFormTime: (String) -> Unit = {},
    val onManual: () -> Unit = {},
    val onVoice: () -> Unit = {},
    val onStopListening: () -> Unit = {},
    val onTakePhoto: () -> Unit = {},
    val onPickPhoto: () -> Unit = {},
    val onSchools: () -> Unit = {},
    val onExportSchools: () -> Unit = {},
    val onFormDate: (String) -> Unit = {},
    val onShiftDate: (Long) -> Unit = {},
    val onFormSubject: (Subject) -> Unit = {},
    val onFormSubjectName: (String) -> Unit = {},
    val onFormText: (String) -> Unit = {},
    val onFormPage: (String) -> Unit = {},
    val onFormNumber: (String) -> Unit = {},
    val onSaveForm: () -> Unit = {},
    val onRemoveDraft: (Int) -> Unit = {},
    val onEditDraft: (Int) -> Unit = {},
    val onConfirmProposal: () -> Unit = {},
    val onCancelProposal: () -> Unit = {},
    val onDismissMessage: () -> Unit = {},
    val onDismissTaskMiss: () -> Unit = {},
    /** Обновление при открытии приложения: идёт ли и что нового нашло. */
    val auto: by.semya.domashka.auto.AutoSyncState = by.semya.domashka.auto.AutoSyncState(),
    val onDismissAuto: () -> Unit = {},
    val onCheckWithoutBook: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDismissError: () -> Unit = {},
    val onBack: () -> Unit = {},
    /** Файлы урока: показать ли кнопку, загрузить перечень, открыть файл по имени. */
    val canAttachments: (DiaryEntry) -> Boolean = { false },
    val onAttachments: (String) -> Unit = {},
    val onOpenAttachment: (String, String) -> Unit = { _, _ -> },
)

/** «Дневник»: задания по дням и предметам, добавление четырьмя способами, карточка задания. */
@Composable
fun DiaryScreen(
    onBack: () -> Unit,
    onCheck: (diaryId: String) -> Unit,
    /** Страница учебника с заданием: книга, страница PDF, id записи и подпись «Задано». */
    onOpenPage: (bookId: String, pdfPage: Int, diaryId: String, note: String) -> Unit = { _, _, id, _ -> onCheck(id) },
    onSchedule: () -> Unit = {},
    onGrades: () -> Unit = {},
    onPoem: (diaryId: String) -> Unit = {},
) {
    val container = LocalAppContainer.current
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val vm: DiaryViewModel = viewModel {
        DiaryViewModel(
            savedState = createSavedStateHandle(),
            store = container.diaryStore,
            parser = container.diaryParser,
            speechInput = container.speechInput,
            pupils = container.pupilStore,
            sync = container.schoolsSync,
            opener = by.semya.domashka.storage.AndroidAttachmentOpener(appContext),
            locator = TaskPageLocator(container.bookShelf, { id -> container.pupilData.history(id) }) { text ->
                container.journal.record(
                    by.semya.domashka.core.journal.JournalEntry(
                        id = java.util.UUID.randomUUID().toString(), at = System.currentTimeMillis(),
                        kind = by.semya.domashka.core.journal.JournalKind.LESSON_EVENT,
                        operation = "Задание не нашлось в учебнике", response = text,
                    ),
                )
            },
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.nav) {
        when (val n = state.nav) {
            is DiaryNav.Page -> { vm.navHandled(); onOpenPage(n.bookId, n.pdfPage, n.diaryId, n.note) }
            is DiaryNav.Check -> { vm.navHandled(); onCheck(n.diaryId) }
            null -> Unit
        }
    }
    val photoFiles = container.photoFiles

    // Вернулись из «Проверить» — отметка «проверено» уже в файле
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.reload() }
    // Обновление при открытии приложения закончилось — дневник перечитывается
    val auto by container.autoSync.state.collectAsStateWithLifecycle()
    LaunchedEffect(auto.finishedAt) { if (auto.finishedAt != null) vm.reload() }
    BackHandler { if (!vm.onBack()) onBack() }

    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingUri
        if (ok && uri != null) vm.onPhoto { photoFiles.readForModel(uri, PhotoFiles.NOTEBOOK_MAX_SIDE) }
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.onPhoto { photoFiles.readForModel(uri, PhotoFiles.NOTEBOOK_MAX_SIDE) }
    }
    val mic = rememberMicAction(onDenied = vm::onMicDenied, onGranted = vm::startListening)
    val web = remember { SchoolsWebHolder() }

    val callbacks = DiaryCallbacks(
        auto = auto,
        onDismissAuto = container.autoSync::dismissChanges,
        onOpen = vm::openCard,
        canAttachments = vm::canOpenAttachments,
        onAttachments = vm::loadAttachments,
        onOpenAttachment = vm::openAttachment,
        onCheck = onCheck,
        onPoem = onPoem,
        onEdit = vm::startEdit,
        onToggleChecked = vm::toggleChecked,
        onAskDelete = vm::askDelete,
        onConfirmDelete = vm::confirmDelete,
        onCancelDelete = vm::cancelDelete,
        onPrevWeek = vm::previousWeek,
        onNextWeek = vm::nextWeek,
        onThisWeek = vm::thisWeek,
        onLessonTap = vm::openTask,
        onSchedule = onSchedule,
        onGrades = onGrades,
        onSelectPupil = vm::selectPupil,
        onSyncSchools = vm::refreshFromSchools,
        onFormLesson = vm::onFormLesson,
        onFormTime = vm::onFormTime,
        onManual = vm::startManual,
        onVoice = mic,
        onStopListening = vm::stopListening,
        onTakePhoto = {
            try {
                val uri = photoFiles.newPhotoUri()
                pendingUri = uri
                takePicture.launch(uri)
            } catch (e: android.content.ActivityNotFoundException) {
                vm.onCameraUnavailable()
            }
        },
        onPickPhoto = { pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        onSchools = vm::openSchools,
        onExportSchools = {
            vm.exportSchools(
                readHtml = { web.evaluate("document.documentElement.outerHTML") },
                readText = { web.evaluate("document.body ? document.body.innerText.slice(0, 20000) : ''") },
            )
        },
        onFormDate = vm::onFormDate,
        onShiftDate = vm::shiftFormDate,
        onFormSubject = vm::onFormSubject,
        onFormSubjectName = vm::onFormSubjectName,
        onFormText = vm::onFormText,
        onFormPage = vm::onFormPage,
        onFormNumber = vm::onFormNumber,
        onSaveForm = vm::saveForm,
        onRemoveDraft = vm::removeDraft,
        onEditDraft = vm::editDraft,
        onConfirmProposal = vm::confirmProposal,
        onCancelProposal = vm::cancelProposal,
        onDismissMessage = vm::dismissMessage,
        onDismissTaskMiss = vm::dismissTaskMiss,
        onCheckWithoutBook = vm::checkWithoutBook,
        onRetry = vm::retry,
        onDismissError = vm::dismissError,
        onBack = { if (!vm.onBack()) onBack() },
    )
    DiaryContent(state, callbacks, schools = { modifier -> SchoolsWebView(web, modifier) })
}

private enum class DiaryView { LISTENING, FORM, PROPOSAL, SCHOOLS, CARD, LIST }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiaryContent(
    state: DiaryUiState,
    cb: DiaryCallbacks,
    /** Окно электронного дневника (WebView); в превью — заглушка. */
    schools: @Composable (Modifier) -> Unit = {},
) {
    val view = when {
        state.listening -> DiaryView.LISTENING
        state.form != null -> DiaryView.FORM
        state.proposal != null -> DiaryView.PROPOSAL
        state.schoolsOpen -> DiaryView.SCHOOLS
        state.selected != null -> DiaryView.CARD
        else -> DiaryView.LIST
    }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    val title = when (view) {
        DiaryView.FORM -> stringResource(if (state.form?.editId != null) R.string.diary_form_title_edit else R.string.diary_form_title_new)
        DiaryView.SCHOOLS -> stringResource(R.string.diary_schools_title)
        DiaryView.LISTENING -> stringResource(R.string.diary_voice_title)
        // В списке ребёнок выбирается кнопкой в шапке (сборка 65) — имя уже на ней, в заголовке не повторяется
        DiaryView.LIST -> stringResource(R.string.diary_title)
        else -> state.pupilName?.takeIf { state.pupils.size > 1 }
            ?.let { stringResource(R.string.diary_title_pupil, it) } ?: stringResource(R.string.diary_title)
    }
    ScreenFrame(
        title = title,
        onBack = cb.onBack,
        scrollable = false,
        actions = {
            if (view == DiaryView.LIST && state.pupils.size > 1) PupilMenu(state.pupils, state.pupilId, cb.onSelectPupil)
        },
        floatingActionButton = {
            if (view == DiaryView.LIST) {
                ExtendedFloatingActionButton(
                    onClick = { showAdd = true },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text(stringResource(R.string.diary_add), fontSize = 20.sp) },
                )
            }
        },
    ) {
        when (view) {
            DiaryView.LISTENING -> ListeningView(state, cb)
            DiaryView.FORM -> FormView(state.form!!, state.busy, state.error, cb)
            DiaryView.PROPOSAL -> ProposalView(state.proposal!!, state, cb)
            DiaryView.SCHOOLS -> SchoolsView(state, cb, schools)
            DiaryView.CARD -> CardView(state.selected!!, state, cb)
            DiaryView.LIST -> ListView(state, cb)
        }
    }
    if (showAdd && view == DiaryView.LIST) {
        AddDialog(
            onDismiss = { showAdd = false },
            cb = cb.copy(
                onManual = { showAdd = false; cb.onManual() },
                onVoice = { showAdd = false; cb.onVoice() },
                onTakePhoto = { showAdd = false; cb.onTakePhoto() },
                onPickPhoto = { showAdd = false; cb.onPickPhoto() },
                onSchools = { showAdd = false; cb.onSchools() },
            ),
        )
    }
}

// ---- даты и подписи ---------------------------------------------------------------------

private val RuLocale: Locale = Locale.forLanguageTag("ru")
private val DayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", RuLocale)
private val WeekdayDayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM", RuLocale)

@Composable
private fun dayLabel(date: String, bucket: DiaryBucket): String {
    val d = DiaryDays.parse(date) ?: return date
    return when (bucket) {
        DiaryBucket.TODAY -> stringResource(R.string.diary_day_today, d.format(DayMonth))
        DiaryBucket.TOMORROW -> stringResource(R.string.diary_day_tomorrow, d.format(DayMonth))
        else -> d.format(WeekdayDayMonth).replaceFirstChar { it.titlecase(RuLocale) }
    }
}

@Composable
private fun sourceText(source: DiarySource): String = stringResource(
    when (source) {
        DiarySource.MANUAL -> R.string.diary_source_manual
        DiarySource.VOICE -> R.string.diary_source_voice
        DiarySource.PHOTO -> R.string.diary_source_photo
        DiarySource.SCHOOLS_BY -> R.string.diary_source_schools
    },
)

@Composable
private fun SourceIcon(source: DiarySource, modifier: Modifier = Modifier) {
    val description = sourceText(source)
    when (source) {
        DiarySource.MANUAL -> Icon(Icons.Filled.Edit, description, modifier)
        DiarySource.VOICE -> Icon(painterResource(R.drawable.ic_mic), description, modifier)
        DiarySource.PHOTO -> Icon(painterResource(R.drawable.ic_camera), description, modifier)
        DiarySource.SCHOOLS_BY -> Icon(painterResource(R.drawable.ic_web), description, modifier)
    }
}

@Composable
private fun refsLine(page: String?, number: String?): String? {
    val parts = listOfNotNull(
        page?.let { stringResource(R.string.diary_page_short, it) },
        number?.let { stringResource(R.string.diary_number_short, it) },
    )
    return parts.joinToString(" · ").ifEmpty { null }
}

// ---- список по дням ---------------------------------------------------------------------

@Composable
private fun Notices(state: DiaryUiState, cb: DiaryCallbacks) {
    if (cb.auto.changes.isNotEmpty()) {
        val lines = cb.auto.changes.take(8).map { c ->
            val res = if (c.change.kind == by.semya.domashka.core.auto.DiaryChanges.Kind.MARK) R.string.auto_line_mark else R.string.auto_line_homework
            stringResource(res, c.pupilName, c.change.subject, c.change.text)
        }
        NoticeCard(UiText.Raw(stringResource(R.string.auto_changes_title) + "\n" + lines.joinToString("\n")), Modifier.padding(bottom = 12.dp)) {
            SmallTextButton(stringResource(R.string.diary_close), cb.onDismissAuto)
        }
    }
    state.message?.let { message ->
        NoticeCard(message, Modifier.padding(bottom = 12.dp)) {
            SmallTextButton(stringResource(R.string.diary_close), cb.onDismissMessage)
        }
    }
    state.taskMiss?.let { miss ->
        NoticeCard(miss.text, Modifier.padding(bottom = 12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallTextButton(stringResource(R.string.diary_task_check_anyway), cb.onCheckWithoutBook)
                SmallTextButton(stringResource(R.string.diary_close), cb.onDismissTaskMiss)
            }
        }
    }
    state.error?.let { ErrorCard(it, cb.onRetry, Modifier.padding(bottom = 12.dp)) }
}

@Composable
private fun BusyLine(busy: DiaryBusy) {
    val text = when (busy) {
        DiaryBusy.NONE -> return
        DiaryBusy.LOADING -> R.string.diary_loading
        DiaryBusy.SAVING -> R.string.diary_saving
        DiaryBusy.LISTENING_RESULT -> R.string.diary_parsing_voice
        DiaryBusy.READING_PHOTO -> R.string.diary_parsing_photo
        DiaryBusy.READING_SCHOOLS -> R.string.diary_parsing_schools
        DiaryBusy.PREPARING_BOOK -> R.string.diary_preparing_book
    }
    LoadingLine(stringResource(text), Modifier.padding(vertical = 8.dp))
}

/**
 * Дневник страницами (сборка 35): сверху — переключатели, ниже — страница дня в стеклянной карточке. Палец
 * загибает страницу, как в книге: влево — следующий день, вправо — прошлый. Страница растягивается под все уроки
 * (прокручивается, если их больше, чем помещается). Свои уроки — в той же строке нумерации, что и школьные.
 */
@Composable
private fun ListView(state: DiaryUiState, cb: DiaryCallbacks) {
    val plan = rememberPlan()
    // Неделя целиком (указание пользователя 29.10.2026): листается неделя, а не день
    var monday by rememberSaveable { mutableStateOf(DiaryPaging.mondayOf(DiaryPaging.startDay(state.today))) }
    var edit by remember { mutableStateOf<LessonEdit?>(null) }
    val turn = remember { by.semya.domashka.ui.visual.PageTurnState() }
    val scope = rememberCoroutineScope()
    val prev = DiaryPaging.weekStep(monday, -1)
    val next = DiaryPaging.weekStep(monday, 1)
    val thisWeek = DiaryPaging.mondayOf(DiaryPaging.startDay(state.today))
    // Сборка 65 (пожелание 13.11.2026): верх компактнее — кнопки первым рядом и ниже ростом, ребёнок — в шапке,
    // «Обновляю…» — одной тонкой строкой; освободившееся место отдано странице недели.
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            CompactButton(stringResource(R.string.diary_tab_final), cb.onGrades, Modifier.weight(1f))
            CompactButton("Расписание", cb.onSchedule, Modifier.weight(1f))
            if (state.canSync) CompactButton("Обновить", cb.onSyncSchools, Modifier.weight(1f), enabled = state.busy == DiaryBusy.NONE)
        }
        if (cb.auto.running) ThinLoadingLine(stringResource(R.string.auto_running))
        Notices(state, cb)
        BusyLine(state.busy)
        // Шапка недели: стрелки листают тем же сгибом страницы
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ scope.launch { turn.turn(false) { monday = prev } } }, Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.diary_week_prev))
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(DiaryPaging.weekTitle(monday), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1)
                if (monday != thisWeek) SmallTextButton(stringResource(R.string.diary_week_this), { monday = thisWeek })
            }
            IconButton({ scope.launch { turn.turn(true) { monday = next } } }, Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.diary_week_next))
            }
        }
        if (state.loading) LoadingLine(stringResource(R.string.diary_loading))
        by.semya.domashka.ui.visual.PageTurn(
            current = monday, prev = prev, next = next, onTurned = { monday = it },
            modifier = Modifier.fillMaxWidth().weight(1f), state = turn,
        ) { m ->
            WeekPage(m, state, plan.plan.value ?: by.semya.domashka.core.diary.LessonPlan(), cb,
                onAdd = { d -> edit = LessonEdit.Add(d) }, onTime = { d, r -> edit = LessonEdit.Time(d, r) })
        }
    }
    OwnLessonDialogs(plan, edit) { edit = null }
}

/**
 * Страница недели: дни пн–сб (вс — если на него что-то записано), в каждом — уроки по порядку с временем начала
 * и окончания, задания, свои уроки, «＋ урок». Открывается на сегодняшнем дне.
 */
@Composable
private fun WeekPage(
    monday: String,
    state: DiaryUiState,
    plan: by.semya.domashka.core.diary.LessonPlan,
    cb: DiaryCallbacks,
    onAdd: (String) -> Unit,
    onTime: (String, by.semya.domashka.core.diary.DayLesson) -> Unit,
) {
    val days = remember(monday, state.entries) { DiaryPaging.weekDays(monday, state.entries.map { it.date }.toSet()) }
    val rowsByDay = remember(monday, state.entries, plan) { days.associateWith { by.semya.domashka.core.diary.DayLessons.build(it, state.entries, plan) } }
    val todayIndex = remember(days, rowsByDay) {
        var i = 0
        for (d in days) { if (d == state.today) return@remember i; i += 1 + (rowsByDay[d]?.sumOf { r -> maxOf(1, r.homework.size) } ?: 0).coerceAtLeast(1) + 1 }
        0
    }
    val list = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = todayIndex)
    Box(
        Modifier.fillMaxSize()
            .background(by.semya.domashka.ui.visual.Orbit.Paper, androidx.compose.foundation.shape.RoundedCornerShape(20.dp))
            .border(1.dp, by.semya.domashka.ui.visual.Orbit.GlassBorder, androidx.compose.foundation.shape.RoundedCornerShape(20.dp)),
    ) {
        androidx.compose.foundation.lazy.LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            days.forEach { d ->
                item(key = "h-$d") {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(DiaryPaging.title(d), fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        if (d == state.today) Text("сегодня", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = by.semya.domashka.ui.visual.Orbit.Night,
                            modifier = Modifier.background(MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
                val rows = rowsByDay[d].orEmpty()
                if (rows.isEmpty()) item(key = "e-$d") {
                    Text(stringResource(R.string.diary_week_empty_day), fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 8.dp))
                }
                rows.forEachIndexed { i, r ->
                    val entries = r.homework.ifEmpty { listOfNotNull(r.lesson) }
                    item(key = "r-$d-$i") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (entries.isEmpty()) ExtraRow(r) { onTime(d, r) }
                            else entries.forEach { e -> LessonRow(e, cb, r) { onTime(d, r) } }
                        }
                    }
                }
                item(key = "a-$d") {
                    TextButton({ onAdd(d) }, Modifier.heightIn(min = 44.dp)) { Text("＋ урок на этот день", fontSize = 15.sp) }
                }
            }
        }
    }
}

/** Свой урок без задания: номер, время (нажать — поправить), название и пометка «свой». */
@Composable
private fun ExtraRow(r: by.semya.domashka.core.diary.DayLesson, onTime: () -> Unit) {
    Card(Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Row(Modifier.padding(start = 6.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(60.dp).clickable(onClick = onTime).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(r.number?.toString() ?: "·", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                r.start?.let { Text(it, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                r.end?.let { Text(it, fontSize = 14.sp, color = MaterialTheme.colorScheme.primary) }
            }
            Column(Modifier.weight(1f).padding(6.dp)) {
                Text(r.subjectName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(if (r.extra?.weekday != null) "свой урок · " + by.semya.domashka.core.diary.DayLessons.every(r.extra!!.weekday!!) else "свой урок · один раз", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/**
 * Кнопка верхнего ряда (сборка 65): ниже прежней (40 dp на вид, место для нажатия Material дополняет до 48 dp),
 * отступы внутри узкие — подписи «Итоговые», «Расписание», «Обновить» входят целиком на телефоне шириной 360 dp.
 */
@Composable
private fun CompactButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    OutlinedButton(
        onClick, modifier.heightIn(min = 40.dp), enabled = enabled,
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
    ) {
        Text(label, fontSize = 15.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/** «Обновляю дневник…» одной строкой с маленьким кругом — вместо двух строк крупным шрифтом. */
@Composable
private fun ThinLoadingLine(text: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        androidx.compose.material3.CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Выбор ребёнка в шапке (сборка 65): «Иван ▾», нажатие — список детей. */
@Composable
private fun PupilMenu(pupils: List<Pupil>, selectedId: String?, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val current = pupils.firstOrNull { it.id == selectedId } ?: pupils.first()
    Box {
        TextButton({ open = true }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text(current.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Icon(androidx.compose.material.icons.Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.diary_pupil_switch))
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            pupils.forEach { p ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(p.name, fontSize = 18.sp, fontWeight = if (p.id == current.id) FontWeight.Bold else FontWeight.Normal) },
                    leadingIcon = { if (p.id == current.id) Icon(Icons.Filled.Check, contentDescription = null) },
                    onClick = { open = false; if (p.id != current.id) onSelect(p.id) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}

private val WeekDay: DateTimeFormatter = DateTimeFormatter.ofPattern("d", RuLocale)
private val WeekDayMonth: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", RuLocale)
private val WeekDayMonthYear: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", RuLocale)

/** «12–17 октября» либо «28 сент. – 3 окт.», если неделя на стыке месяцев. */
private fun weekTitle(week: DiaryWeek): String {
    val from = DiaryDays.parse(week.monday) ?: return week.monday
    val to = week.days.lastOrNull()?.let { DiaryDays.parse(it.date) } ?: from.plusDays(5)
    return if (from.month == to.month) "${from.format(WeekDay)}–${to.format(WeekDayMonthYear)}"
    else "${from.format(WeekDayMonth)} – ${to.format(WeekDayMonth)}"
}

@Composable
private fun WeekHeader(week: DiaryWeek, isCurrent: Boolean, cb: DiaryCallbacks) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(cb.onPrevWeek, Modifier.size(56.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.diary_week_prev))
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(weekTitle(week), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            if (!isCurrent) SmallTextButton(stringResource(R.string.diary_week_this), cb.onThisWeek)
        }
        IconButton(cb.onNextWeek, Modifier.size(56.dp)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.diary_week_next))
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.weekDayItems(day: DiaryDay, today: String, cb: DiaryCallbacks) {
    item(key = "day-${day.date}") {
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                dayLabel(day.date, DiaryBucket.LATER),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            if (day.date == today) {
                Text(stringResource(R.string.diary_week_today), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
        HorizontalDivider(Modifier.padding(top = 2.dp))
    }
    if (day.lessons.isEmpty()) {
        item(key = "empty-${day.date}") {
            Text(
                stringResource(R.string.diary_week_empty_day),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
            )
        }
    }
    items(day.lessons, key = { it.id }) { entry -> LessonRow(entry, cb) }
}

/**
 * Строка урока, как в дневнике schools.by: № и время слева, предмет и задание в середине, отметка
 * справа. Есть задание — нажатие ведёт к проверке; нет — строка серая и нажатию не отвечает.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LessonRow(entry: DiaryEntry, cb: DiaryCallbacks, row: by.semya.domashka.core.diary.DayLesson? = null, onTime: (() -> Unit)? = null) {
    val hasHomework = entry.hasHomework
    val colors = when {
        !hasHomework -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
        entry.checked -> CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        else -> CardDefaults.cardColors()
    }
    val dim = if (hasHomework) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
    val openCheck = stringResource(R.string.diary_lesson_open_check)
    val openCard = stringResource(R.string.diary_lesson_open_card)
    val rowModifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 56.dp)
        .let {
            if (hasHomework) it.combinedClickable(
                onClickLabel = openCheck,
                onClick = { cb.onLessonTap(entry.id) },
                onLongClickLabel = openCard,
                onLongClick = { cb.onOpen(entry.id) },
            ) else it
        }
    Card(rowModifier, colors = colors) {
        Row(Modifier.padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.width(if (row != null) 60.dp else 40.dp).let { m -> if (onTime != null && row?.start != null) m.clickable(onClick = onTime) else m }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    (row?.number ?: entry.lessonNumber)?.toString() ?: "·",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = dim,
                )
                // Начало и окончание урока — всегда (указание пользователя 29.10.2026)
                val st = row?.start ?: entry.startTime
                val en = row?.end ?: entry.endTime
                val tc = if (row?.timeFixed == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                st?.let { Text(it, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = tc) }
                en?.let { Text(it, fontSize = 14.sp, color = tc) }
            }
            Column(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    entry.subjectName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = dim,
                    textDecoration = if (row?.cancelled == true) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                )
                if (row?.cancelled == true) Text("урок отменён", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
                row?.substitution?.let { Text("замена: $it", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.tertiary) }
                if (row?.isExtra == true) Text("свой урок", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                if (hasHomework) {
                    Text(entry.text, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    refsLine(entry.page, entry.number)?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                } else {
                    Text(stringResource(R.string.diary_lesson_no_homework), style = MaterialTheme.typography.bodyMedium, color = dim)
                }
                entry.topic?.let {
                    Text(stringResource(R.string.diary_lesson_topic, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                entry.teacherMessage?.let {
                    Text(stringResource(R.string.diary_lesson_message, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                if (entry.hasAttachments) {
                    Text(stringResource(R.string.diary_lesson_has_files), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }
            Column(Modifier.widthIn(min = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                entry.mark?.let { mark ->
                    val markDesc = stringResource(R.string.diary_lesson_mark_desc, mark)
                    Text(
                        mark,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.semantics { contentDescription = markDesc },
                    )
                }
                if (entry.checked) {
                    val mistakes = entry.outcome == TaskOutcome.DONE_WITH_MISTAKES
                    Icon(
                        if (mistakes) Icons.Filled.Warning else Icons.Filled.Check,
                        contentDescription = checkedText(entry),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            IconButton({ cb.onOpen(entry.id) }, Modifier.size(48.dp)) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.diary_lesson_more))
            }
        }
    }
}

/** Файлы урока: кнопка «Файлы урока» → перечень; нажатие на файл — скачать и открыть. */
@Composable
private fun AttachmentsBlock(entry: DiaryEntry, state: DiaryUiState, cb: DiaryCallbacks) {
    val list = state.attachments
    if (state.attachmentsLoading) LoadingLine(stringResource(R.string.diary_files_loading))
    if (list == null) {
        if (!state.attachmentsLoading) {
            OutlinedButton({ cb.onAttachments(entry.id) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                Text(stringResource(R.string.diary_files), fontSize = 18.sp)
            }
        }
        return
    }
    if (list.isEmpty()) {
        Text(stringResource(R.string.diary_files_none), style = MaterialTheme.typography.bodyLarge)
        return
    }
    Text(stringResource(R.string.diary_files), style = MaterialTheme.typography.titleMedium)
    for (a in list) {
        val size = a.size?.let { if (it >= 1024 * 1024) "%.1f МБ".format(it / 1048576.0) else "${(it + 1023) / 1024} КБ" }
        OutlinedButton(
            { cb.onOpenAttachment(entry.id, a.name) },
            Modifier.fillMaxWidth().heightIn(min = 56.dp),
            enabled = !state.attachmentsLoading,
        ) {
            Text(listOfNotNull(a.name, size).joinToString(" · "), fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** «Проверено» или «Проверено, были ошибки» — по итогу проверки в режиме «Домашнее задание». */
@Composable
private fun checkedText(entry: DiaryEntry): String = stringResource(
    if (entry.outcome == by.semya.domashka.core.homework.TaskOutcome.DONE_WITH_MISTAKES) R.string.diary_checked_mistakes
    else R.string.diary_checked,
)

// ---- добавление -------------------------------------------------------------------------

@Composable
private fun AddDialog(onDismiss: () -> Unit, cb: DiaryCallbacks) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.diary_add_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(stringResource(R.string.diary_add_manual), cb.onManual, icon = null)
                BigButton(stringResource(R.string.diary_add_voice), cb.onVoice, icon = R.drawable.ic_mic)
                BigButton(stringResource(R.string.diary_add_photo), cb.onTakePhoto, icon = R.drawable.ic_camera)
                BigButton(stringResource(R.string.diary_add_pick), cb.onPickPhoto, icon = R.drawable.ic_image, outlined = true)
                BigButton(stringResource(R.string.diary_add_schools), cb.onSchools, icon = R.drawable.ic_web, outlined = true)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.diary_cancel))
            }
        },
    )
}

@Composable
private fun ListeningView(state: DiaryUiState, cb: DiaryCallbacks) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.diary_voice_hint), style = MaterialTheme.typography.titleMedium)
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
        Text(
            state.partial.ifBlank { stringResource(R.string.reading_listening) },
            style = MaterialTheme.typography.headlineSmall,
        )
        BigButton(stringResource(R.string.answer_done), cb.onStopListening, icon = R.drawable.ic_stop)
    }
}

// ---- карточка задания --------------------------------------------------------------------

@Composable
private fun CardView(entry: DiaryEntry, state: DiaryUiState, cb: DiaryCallbacks) {
    val bucket = DiaryDays.bucket(entry.date, state.today)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Notices(state, cb)
        Text(entry.subjectName, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.diary_card_day, dayLabel(entry.date, bucket)),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        val lessonInfo = listOfNotNull(
            entry.lessonNumber?.let { stringResource(R.string.diary_card_lesson, it.toString()) },
            entry.startTime?.let { stringResource(R.string.diary_card_time, it + (entry.endTime?.let { e -> "–$e" } ?: "")) },
            entry.room,
            entry.mark?.let { stringResource(R.string.diary_card_mark, it) },
        ).joinToString(" · ")
        if (lessonInfo.isNotEmpty()) Text(lessonInfo, style = MaterialTheme.typography.titleMedium)
        entry.markComment?.let { Text(stringResource(R.string.diary_card_mark_comment, it), style = MaterialTheme.typography.bodyLarge) }
        entry.teacher?.let { Text(stringResource(R.string.diary_card_teacher, it), style = MaterialTheme.typography.bodyLarge) }
        entry.topic?.let { Text(stringResource(R.string.diary_card_topic, it), style = MaterialTheme.typography.bodyLarge) }
        entry.teacherMessage?.let {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                Text(stringResource(R.string.diary_card_message, it), Modifier.padding(12.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (cb.canAttachments(entry)) AttachmentsBlock(entry, state, cb)
        if (entry.hasHomework) {
            Card(Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(entry.text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 24.sp, lineHeight = 34.sp))
                        refsLine(entry.page, entry.number)?.let {
                            Text(it, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        } else {
            Text(stringResource(R.string.diary_lesson_no_homework), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SourceIcon(entry.source, Modifier.size(24.dp))
            Text(sourceText(entry.source), style = MaterialTheme.typography.bodyLarge)
        }
        if (entry.hasHomework) {
            Text(
                if (entry.checked) checkedText(entry) else stringResource(R.string.diary_not_checked),
                style = MaterialTheme.typography.titleMedium,
                color = if (entry.checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            BigButton(stringResource(R.string.diary_check), { cb.onCheck(entry.id) }, icon = R.drawable.ic_book)
            if (by.semya.domashka.core.reading.ReadingNorm.isLiterature(entry.subjectName)) {
                // Литература: стихотворение наизусть — отдельной кнопкой, даже если в задании нет слова «наизусть»
                BigButton("Стихотворение наизусть", { cb.onPoem(entry.id) }, icon = R.drawable.ic_mic, outlined = true)
            }
            BigButton(
                stringResource(if (entry.checked) R.string.diary_unmark_checked else R.string.diary_mark_checked),
                { cb.onToggleChecked(entry.id) }, outlined = true,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton({ cb.onEdit(entry.id) }, Modifier.weight(1f).heightIn(min = 56.dp)) {
                Text(stringResource(R.string.diary_edit), fontSize = 18.sp)
            }
            OutlinedButton(cb.onAskDelete, Modifier.weight(1f).heightIn(min = 56.dp)) {
                Text(stringResource(R.string.diary_delete), fontSize = 18.sp)
            }
        }
    }
    if (state.confirmDelete) {
        AlertDialog(
            onDismissRequest = cb.onCancelDelete,
            title = { Text(stringResource(R.string.diary_delete_title)) },
            text = { Text(stringResource(R.string.diary_delete_text)) },
            confirmButton = {
                TextButton(cb.onConfirmDelete, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.diary_delete)) }
            },
            dismissButton = {
                TextButton(cb.onCancelDelete, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.diary_cancel)) }
            },
        )
    }
}

// ---- форма ------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FormView(form: DiaryForm, busy: DiaryBusy, error: by.semya.domashka.ui.viewmodel.UiError?, cb: DiaryCallbacks) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val date = DiaryDays.parse(form.date)
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        error?.let { ErrorCard(it, cb.onRetry) }
        Text(stringResource(R.string.diary_form_day), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ cb.onShiftDate(-1) }, Modifier.size(56.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(R.string.diary_form_day_prev))
            }
            TextButton(
                onClick = { showPicker = true },
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            ) {
                Text(
                    date?.format(WeekdayDayMonth)?.replaceFirstChar { it.titlecase(RuLocale) } ?: form.date,
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            IconButton({ cb.onShiftDate(1) }, Modifier.size(56.dp)) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(R.string.diary_form_day_next))
            }
        }
        Text(stringResource(R.string.diary_form_subject), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Subject.entries.forEach { subject ->
                FilterChip(
                    selected = form.subject == subject,
                    onClick = { cb.onFormSubject(subject) },
                    label = { Text(subject.title, fontSize = 18.sp) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        if (form.subject == Subject.READING) {
            // Литература бывает русской и белорусской (сборка 76): от этого зависят учебник и язык проверки
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LiteratureNames.CHOICES.forEach { name ->
                    FilterChip(
                        selected = LiteratureNames.selected(form.subjectName) == name,
                        onClick = { cb.onFormSubjectName(name) },
                        label = { Text(name, fontSize = 18.sp) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
        }
        if (form.subject == Subject.OTHER) {
            OutlinedTextField(
                value = form.subjectName,
                onValueChange = cb.onFormSubjectName,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.diary_form_subject_name)) },
                singleLine = true,
            )
        }
        OutlinedTextField(
            value = form.text,
            onValueChange = cb.onFormText,
            modifier = Modifier.fillMaxWidth(),
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp),
            label = { Text(stringResource(R.string.diary_form_text)) },
            minLines = 3,
            isError = form.error != null,
            supportingText = form.error?.let { e -> { Text(e.asString()) } },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = form.page,
                onValueChange = cb.onFormPage,
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.diary_form_page)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
            )
            OutlinedTextField(
                value = form.number,
                onValueChange = cb.onFormNumber,
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.diary_form_number)) },
                singleLine = true,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = form.lessonNumber,
                onValueChange = cb.onFormLesson,
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.diary_form_lesson)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            OutlinedTextField(
                value = form.startTime,
                onValueChange = cb.onFormTime,
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.diary_form_time)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
        BigButton(stringResource(R.string.diary_form_save), cb.onSaveForm, enabled = busy == DiaryBusy.NONE)
    }
    if (showPicker) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = (date ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let {
                            cb.onFormDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString())
                        }
                        showPicker = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.diary_form_day_ok)) }
            },
            dismissButton = {
                TextButton({ showPicker = false }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.diary_cancel)) }
            },
        ) { DatePicker(picker) }
    }
}

// ---- найденное: подтверждение -----------------------------------------------------------

@Composable
private fun ProposalView(proposal: DiaryProposal, state: DiaryUiState, cb: DiaryCallbacks) {
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Notices(state, cb)
        Text(stringResource(R.string.diary_proposal_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        proposal.heard?.let { Text(stringResource(R.string.diary_proposal_heard, it), style = MaterialTheme.typography.titleMedium) }
        proposal.drafts.forEachIndexed { index, draft -> DraftCard(draft, state.today, index, cb) }
        BusyLine(state.busy)
        BigButton(stringResource(R.string.diary_proposal_save), cb.onConfirmProposal, enabled = state.busy == DiaryBusy.NONE)
        BigButton(stringResource(R.string.diary_cancel), cb.onCancelProposal, outlined = true)
    }
}

@Composable
private fun DraftCard(draft: DiaryDraft, today: String, index: Int, cb: DiaryCallbacks) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                "${dayLabel(draft.date, DiaryDays.bucket(draft.date, today))} · ${draft.subjectName}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(draft.text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp))
            refsLine(draft.page, draft.number)?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallTextButton(stringResource(R.string.diary_proposal_edit), { cb.onEditDraft(index) })
                SmallTextButton(stringResource(R.string.diary_proposal_remove), { cb.onRemoveDraft(index) })
            }
        }
    }
}

// ---- электронный дневник ------------------------------------------------------------------

@Composable
private fun androidx.compose.foundation.layout.ColumnScope.SchoolsView(
    state: DiaryUiState,
    cb: DiaryCallbacks,
    schools: @Composable (Modifier) -> Unit,
) {
    Notices(state, cb)
    Text(stringResource(R.string.diary_schools_hint), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 8.dp))
    Box(Modifier.weight(1f).fillMaxWidth()) { schools(Modifier.fillMaxWidth()) }
    if (state.busy == DiaryBusy.READING_SCHOOLS) {
        BusyLine(state.busy)
    } else {
        BigButton(stringResource(R.string.diary_schools_export), cb.onExportSchools, Modifier.padding(top = 8.dp), icon = R.drawable.ic_web)
    }
}

// ---- превью ---------------------------------------------------------------------------------

private const val SampleToday = "2026-10-12"

private fun sampleEntry(
    id: String, date: String, subject: Subject, text: String, source: DiarySource,
    page: String? = null, number: String? = null, checked: Boolean = false,
    lesson: Int? = null, time: String? = null, mark: String? = null,
    outcome: TaskOutcome? = null,
) = DiaryEntry(
    id, date, subject, subject.title, text, page, number, source, 1L, checked, if (checked) 2L else null,
    outcome = outcome, lessonNumber = lesson, startTime = time, mark = mark,
)

private val SampleEntries = listOf(
    sampleEntry("1", "2026-10-12", Subject.MATH, "Выучить таблицу умножения на 3, решить задачи", DiarySource.SCHOOLS_BY, "34", "5, 6", checked = true, lesson = 2, time = "09:25", mark = "9"),
    sampleEntry("2", "2026-10-12", Subject.RUSSIAN, "Правило на странице 57, упражнение 3", DiarySource.SCHOOLS_BY, "57", "3", lesson = 1, time = "08:30", outcome = null),
    sampleEntry("5", "2026-10-12", Subject.OTHER, "", DiarySource.SCHOOLS_BY, lesson = 3, time = "10:20", mark = "зач"),
    sampleEntry("6", "2026-10-12", Subject.READING, "Прочитать рассказ, ответить на вопросы", DiarySource.SCHOOLS_BY, checked = true, outcome = TaskOutcome.DONE_WITH_MISTAKES, lesson = 4, time = "11:15", mark = "7/8"),
    sampleEntry("3", "2026-10-13", Subject.READING, "Читать рассказ до конца, ответить на вопросы", DiarySource.VOICE),
    sampleEntry("4", "2026-10-15", Subject.OTHER, "Принести краски", DiarySource.PHOTO),
)

private val SamplePupils = listOf(Pupil("1", "Иван", "3 «Б»"), Pupil("2", "Анна", "6 «А»"))

private fun sampleState(
    selected: String? = null,
    form: DiaryForm? = null,
    proposal: DiaryProposal? = null,
    entries: List<DiaryEntry> = SampleEntries,
    pupils: List<Pupil> = SamplePupils,
) = DiaryUiState(
    loading = false, today = SampleToday, entries = entries,
    days = DiaryDays.group(entries, SampleToday),
    week = DiaryWeeks.build(entries, SampleToday),
    pupils = pupils, pupilId = pupils.firstOrNull()?.id, canSync = true,
    selectedId = selected, form = form, proposal = proposal,
)

@Preview(name = "Неделя, светлая, 360 dp", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun DiaryListLight() = DomashkaTheme(darkTheme = false) { DiaryContent(sampleState(), DiaryCallbacks()) }

@Preview(name = "Неделя, тёмная, 360 dp", showBackground = true, widthDp = 360, heightDp = 900)
@Composable
private fun DiaryListDark() = DomashkaTheme(darkTheme = true) { DiaryContent(sampleState(), DiaryCallbacks()) }

@Preview(name = "Неделя, крупный шрифт", showBackground = true, widthDp = 360, heightDp = 900, fontScale = 1.4f)
@Composable
private fun DiaryListBigFont() = DomashkaTheme(darkTheme = false) { DiaryContent(sampleState(), DiaryCallbacks()) }

@Preview(name = "Дневник пуст, тёмная", showBackground = true, heightDp = 700)
@Composable
private fun DiaryEmptyDark() = DomashkaTheme(darkTheme = true) { DiaryContent(sampleState(entries = emptyList(), pupils = emptyList()), DiaryCallbacks()) }

@Preview(name = "Карточка задания, светлая", showBackground = true, heightDp = 900)
@Composable
private fun DiaryCardLight() = DomashkaTheme(darkTheme = false) { DiaryContent(sampleState(selected = "2"), DiaryCallbacks()) }

@Preview(name = "Форма, тёмная", showBackground = true, heightDp = 1000)
@Composable
private fun DiaryFormDark() = DomashkaTheme(darkTheme = true) {
    DiaryContent(
        sampleState(form = DiaryForm(date = "2026-10-13", subject = Subject.MATH, text = "с. 34 упр. 5", page = "34", number = "5", lessonNumber = "2", startTime = "9:25")),
        DiaryCallbacks(),
    )
}

@Preview(name = "Найденное, светлая", showBackground = true, heightDp = 900)
@Composable
private fun DiaryProposalLight() = DomashkaTheme(darkTheme = false) {
    DiaryContent(
        sampleState(
            proposal = DiaryProposal(
                DiarySource.VOICE,
                listOf(DiaryDraft("2026-10-13", Subject.MATH, "Математика", "страница 34, номер 5", "34", "5")),
                heard = "по математике страница тридцать четыре номер пять",
            ),
        ),
        DiaryCallbacks(),
    )
}

/** Листание дневника по дням: воскресенье пропускается, если на него ничего не записано. */
internal object DiaryPaging {
    private val Title: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.forLanguageTag("ru"))

    fun isSunday(date: String): Boolean = runCatching { LocalDate.parse(date).dayOfWeek == java.time.DayOfWeek.SUNDAY }.getOrDefault(false)

    /** С какого дня открыть: сегодня; в воскресенье — понедельник. */
    fun startDay(today: String): String = runCatching {
        val d = LocalDate.parse(today)
        (if (d.dayOfWeek == java.time.DayOfWeek.SUNDAY) d.plusDays(1) else d).toString()
    }.getOrDefault(today)

    fun step(day: String, dir: Int, sundays: Set<String>): String? = runCatching {
        var d = LocalDate.parse(day).plusDays(dir.toLong())
        if (d.dayOfWeek == java.time.DayOfWeek.SUNDAY && d.toString() !in sundays) d = d.plusDays(dir.toLong())
        d.toString()
    }.getOrNull()

    fun mondayOf(day: String): String = runCatching { LocalDate.parse(day).with(java.time.DayOfWeek.MONDAY).toString() }.getOrDefault(day)

    fun weekStep(monday: String, dir: Int): String = runCatching { LocalDate.parse(monday).plusWeeks(dir.toLong()).toString() }.getOrDefault(monday)

    /** Пн–сб недели; воскресенье — если на него есть записи. */
    fun weekDays(monday: String, dates: Set<String>): List<String> = runCatching {
        val m = LocalDate.parse(monday)
        (0..6).map { m.plusDays(it.toLong()).toString() }.filterIndexed { i, d -> i < 6 || d in dates }
    }.getOrDefault(emptyList())

    private val Short: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru"))
    fun weekTitle(monday: String): String = runCatching {
        val m = LocalDate.parse(monday); "${m.format(Short)} – ${m.plusDays(5).format(Short)}"
    }.getOrDefault(monday)

    fun title(day: String): String = runCatching { LocalDate.parse(day).format(Title).replaceFirstChar { it.uppercase() } }.getOrDefault(day)
}
