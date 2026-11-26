package by.semya.domashka.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.text.font.FontWeight
import by.semya.domashka.ui.viewmodel.CorePinChecker
import by.semya.domashka.ui.viewmodel.PinVault
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.view.PageZoom
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.PagesUiState
import by.semya.domashka.ui.viewmodel.PagesViewModel
import by.semya.domashka.ui.viewmodel.ReadTarget
import by.semya.domashka.ui.viewmodel.UiError

/** Учебник «как на бумаге»: страницы картинками, листание, увеличение, переход по номеру, «Читать эту страницу». */
@Composable
fun PagesScreen(
    bookId: String,
    onBack: () -> Unit,
    onRead: (id: String, target: ReadTarget) -> Unit,
    /** Страница открыта из дневника: что задано. */
    taskNote: String? = null,
    /** «Проверить задание» — режим «Домашнее задание» по записи дневника; null — кнопки нет. */
    onCheckTask: (() -> Unit)? = null,
    /** «Проверка чтения» (литература, 2 класс); [onReadingCheck] получает отрывок страницы или null — тогда по фото. */
    readingCheck: Boolean = false,
    onReadingCheck: (ReadTarget?) -> Unit = {},
) {
    val container = LocalAppContainer.current
    val vm: PagesViewModel = viewModel(key = "pages-$bookId") {
        PagesViewModel(
            createSavedStateHandle(), container.bookShelf, container.pdfPagesOpener, container.journal,
            // «Ответ» — только для страницы, открытой из дневника (есть задание)
            assistant = if (onCheckTask != null || !taskNote.isNullOrBlank()) container.assistant else null,
            answerCache = container.answerCache,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    // «Ответ»: каждый раз ПИН родителя (без 10-минутного допуска — иначе ребёнок увидит ответ после родителя)
    var askPin by remember { mutableStateOf(false) }
    var noPin by remember { mutableStateOf(false) }
    if (askPin) {
        PinDialog(
            onDismiss = { askPin = false },
            check = { pin -> container.settingsStore.settings.value.pinHash?.let { PinVault(CorePinChecker).verify(pin, it) } == true },
            onOk = { askPin = false; vm.requestAnswer(taskNote.orEmpty()) },
            note = "Ответ на задание — только для родителя.",
        )
    }
    if (noPin) {
        AlertDialog(
            onDismissRequest = { noPin = false },
            title = { Text("Нужен ПИН родителя") },
            text = { Text("Ответ показывается только по ПИН. Задайте его: главный экран → «Для родителя».") },
            confirmButton = { TextButton({ noPin = false }) { Text("Понятно") } },
        )
    }
    PagesContent(
        state = state,
        render = vm::render,
        onPage = vm::onPage,
        onScrollHandled = vm::scrollHandled,
        onRetry = vm::load,
        onOpenJump = vm::openJump,
        onCloseJump = vm::closeJump,
        onJumpText = vm::onJumpText,
        onJump = vm::jump,
        onReadThis = { vm.readTarget()?.let { onRead(bookId, it) } },
        onBack = onBack,
        taskNote = taskNote,
        onCheckTask = onCheckTask,
        onReadingCheck = if (readingCheck) ({ onReadingCheck(vm.readTarget()) }) else null,
        onAnswer = if (vm.canAnswer) ({
            if (container.settingsStore.settings.value.pinHash == null) noPin = true else askPin = true
        }) else null,
        onCloseAnswer = vm::closeAnswer,
        onSolveAgain = { vm.requestAnswer(taskNote.orEmpty(), fresh = true) },
    )
    // Экран ушёл в фон — нарисованные страницы сбрасываются (файл остаётся открытым)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.trim() }
}

/** Во сколько раз страница рисуется крупнее экрана: запас для увеличения без размытия, не больше 1600 px. */
private const val RENDER_SCALE = 1.5f
private const val MAX_RENDER_WIDTH = 1600
private const val DOUBLE_TAP_MS = 300L
private val SAVED_AT = java.text.SimpleDateFormat("d.MM, HH:mm", java.util.Locale("ru"))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PagesContent(
    state: PagesUiState,
    render: suspend (page: Int, widthPx: Int) -> Bitmap?,
    onPage: (Int) -> Unit,
    onScrollHandled: () -> Unit,
    onRetry: () -> Unit,
    onOpenJump: () -> Unit,
    onCloseJump: () -> Unit,
    onJumpText: (String) -> Unit,
    onJump: () -> Unit,
    onReadThis: () -> Unit,
    onBack: () -> Unit,
    /** Готовая картинка вместо рисования — для превью. */
    previewImage: ImageBitmap? = null,
    taskNote: String? = null,
    onCheckTask: (() -> Unit)? = null,
    onReadingCheck: (() -> Unit)? = null,
    /** «Ответ» для родителя; null — кнопки нет. */
    onAnswer: (() -> Unit)? = null,
    onCloseAnswer: () -> Unit = {},
    /** «Решить заново»: новый ответ ИИ вместо сохранённого. */
    onSolveAgain: () -> Unit = {},
) {
    val ready = !state.loading && state.error == null && state.pageCount > 0
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.title.ifBlank { stringResource(R.string.book_title_fallback) }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    if (ready) {
                        TextButton(onClick = onOpenJump, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.pages_jump_button))
                        }
                    }
                },
            )
        },
        bottomBar = { if (ready) PagesBottomBar(state, onReadThis, taskNote, onCheckTask, onReadingCheck, onAnswer, onCloseAnswer, onSolveAgain) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.loading -> LoadingLine(
                    stringResource(if (state.preparing) R.string.pages_preparing else R.string.pages_loading),
                    Modifier.padding(16.dp),
                )
                state.error != null -> ErrorCard(UiError(state.error), onRetry, Modifier.padding(16.dp))
                state.pageCount > 0 -> PagerBody(state, render, onPage, onScrollHandled, previewImage)
            }
        }
    }
    if (state.jumpOpen) JumpDialog(state, onJumpText, onJump, onCloseJump)
}

@Composable
private fun PagesBottomBar(
    state: PagesUiState,
    onReadThis: () -> Unit,
    taskNote: String? = null,
    onCheckTask: (() -> Unit)? = null,
    onReadingCheck: (() -> Unit)? = null,
    onAnswer: (() -> Unit)? = null,
    onCloseAnswer: () -> Unit = {},
    onSolveAgain: () -> Unit = {},
) {
    Surface(tonalElevation = 3.dp) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!taskNote.isNullOrBlank()) {
                Text(
                    stringResource(R.string.pages_task_note, taskNote),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            // Окно ответа — в нижней панели, над кнопками: страница сжимается, но ничем не закрыта
            AnswerPanel(state, onAnswer, onCloseAnswer, onSolveAgain)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onReadingCheck != null) {
                    // Литература, 2 класс: главное — прочитать страницу вслух
                    BigButton("Проверка чтения", onReadingCheck, Modifier.weight(1f), icon = R.drawable.ic_book)
                } else if (onCheckTask != null) {
                    BigButton(stringResource(R.string.pages_check_task), onCheckTask, Modifier.weight(1f), icon = R.drawable.ic_book)
                }
                if (onAnswer != null) {
                    OutlinedButton(onAnswer, Modifier.heightIn(min = 56.dp), enabled = !state.answerBusy) {
                        Text("🔑 Ответ", fontSize = 18.sp)
                    }
                }
            }
            val caption = state.label?.let { stringResource(R.string.pages_caption_labelled, it, state.page + 1, state.pageCount) }
                ?: stringResource(R.string.pages_caption, state.page + 1, state.pageCount)
            Text(caption, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
            if (onCheckTask != null) {
                // Открыто из дневника: главное — «Проверить задание»; «Читать эту страницу» не теснит страницу
            } else if (state.canRead) {
                BigButton(stringResource(R.string.pages_read_this), onReadThis, icon = R.drawable.ic_book)
            } else {
                Text(
                    stringResource(R.string.pages_read_unknown),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Ответ ИИ для родителя: заголовок со страницей, текст с прокруткой (не выше 260 dp), «✕» — закрыть. */
@Composable
private fun AnswerPanel(state: PagesUiState, onRetry: (() -> Unit)?, onClose: () -> Unit, onSolveAgain: () -> Unit = {}) {
    if (!state.answerBusy && state.answer == null && state.answerError == null) return
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Ответ для родителя" + (state.answerFor?.let { " · с. $it" } ?: ""),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                )
                TextButton(onClose, Modifier.heightIn(min = 48.dp)) { Text("✕", fontSize = 20.sp) }
            }
            when {
                state.answerBusy -> LoadingLine("Ищу ответ на задание…", Modifier.padding(end = 8.dp))
                state.answerError != null -> Column(Modifier.padding(end = 8.dp)) {
                    Text(state.answerError.asString(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
                    if (onRetry != null) TextButton(onRetry, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
                }
                else -> Column {
                    SelectionContainer {
                        Text(
                            state.answer.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(end = 8.dp),
                        )
                    }
                    // Сохранённый ответ (сборка 66): когда получен и «Решить заново»
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val saved = state.answerSavedAt
                        Text(
                            if (saved != null) "Сохранённый ответ от " + SAVED_AT.format(java.util.Date(saved)) else "Ответ сохранён на 14 дней",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onSolveAgain, Modifier.heightIn(min = 48.dp)) { Text("Решить заново") }
                    }
                }
            }
        }
    }
}

@Composable
private fun PagerBody(
    state: PagesUiState,
    render: suspend (Int, Int) -> Bitmap?,
    onPage: (Int) -> Unit,
    onScrollHandled: () -> Unit,
    previewImage: ImageBitmap?,
) {
    val pagerState = rememberPagerState(initialPage = state.page.coerceIn(0, state.pageCount - 1)) { state.pageCount }
    // Увеличена страница — листание отключено: сдвиг двигает страницу внутри её рамки
    var zoomedPage by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(pagerState) { snapshotFlow { pagerState.settledPage }.collect(onPage) }
    LaunchedEffect(state.scrollTo) {
        state.scrollTo?.let {
            pagerState.scrollToPage(it.coerceIn(0, state.pageCount - 1))
            onScrollHandled()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val widthPx = with(LocalDensity.current) { (maxWidth.toPx() * RENDER_SCALE).toInt() }
            .coerceIn(600, MAX_RENDER_WIDTH)
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = zoomedPage == null || zoomedPage != pagerState.currentPage,
            beyondViewportPageCount = 1,
        ) { page ->
            PageView(
                page = page,
                widthPx = widthPx,
                render = render,
                previewImage = previewImage,
                current = pagerState.currentPage == page,
                onZoomed = { zoomed ->
                    zoomedPage = if (zoomed) page else if (zoomedPage == page) null else zoomedPage
                },
            )
        }
    }
}

private sealed interface PageResult {
    data object Loading : PageResult
    data object Failed : PageResult
    class Ready(val image: ImageBitmap) : PageResult
}

/** Одна страница: индикатор, пока рисуется; «Страница не открылась» и «Повторить», если не вышло. */
@Composable
private fun PageView(
    page: Int,
    widthPx: Int,
    render: suspend (Int, Int) -> Bitmap?,
    previewImage: ImageBitmap?,
    current: Boolean,
    onZoomed: (Boolean) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    val result by produceState<PageResult>(
        if (previewImage != null) PageResult.Ready(previewImage) else PageResult.Loading,
        page, widthPx, attempt,
    ) {
        if (previewImage != null) return@produceState
        value = PageResult.Loading
        value = render(page, widthPx)?.let { PageResult.Ready(it.asImageBitmap()) } ?: PageResult.Failed
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val r = result) {
            PageResult.Loading -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator()
                Text(stringResource(R.string.pages_page_loading), style = MaterialTheme.typography.bodyLarge)
            }
            PageResult.Failed -> Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.pages_page_failed), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { attempt++ }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.retry)) }
            }
            is PageResult.Ready -> ZoomablePage(r.image, stringResource(R.string.pages_page_description, page + 1), current, onZoomed)
        }
    }
}

/**
 * Страница с увеличением двумя пальцами и двойным касанием. Один палец при масштабе 1 не перехватывается —
 * им листает [HorizontalPager]; при увеличении сдвиг остаётся в пределах страницы. Лист всегда белый,
 * вокруг — фон темы.
 */
@Composable
private fun ZoomablePage(image: ImageBitmap, description: String, current: Boolean, onZoomed: (Boolean) -> Unit) {
    // Масштаб и сдвиг — чистая функция [PageZoom] с тестом в :core (сборка 66: страница исчезала при отрыве пальца)
    var zoom by remember(image) { mutableStateOf(PageZoom()) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val zoomed = zoom.zoomed
    LaunchedEffect(zoomed) { onZoomed(zoomed) }
    // Страница перестала быть текущей (переход «К странице», листание) — масштаб сбрасывается
    LaunchedEffect(current) {
        if (!current) zoom = PageZoom()
    }
    DisposableEffect(Unit) { onDispose { onZoomed(false) } }
    fun frame() = PageZoom.Frame(size.width.toFloat(), size.height.toFloat(), image.width.toFloat(), image.height.toFloat())

    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged {
                size = it
                zoom = zoom.fit(frame())
            }
            .clipToBounds()
            .semantics { contentDescription = description }
            .pointerInput(image) {
                var lastTapAt = 0L
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var multi = false
                    var moved = false
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed > 1) multi = true
                        if ((event.changes.first().position - down.position).getDistance() > touchSlop) moved = true
                        // Палец оторван последним — точки касания нет (NaN): шаг не считается
                        if ((multi || zoom.zoomed) && pressed > 0) {
                            val focus = event.calculateCentroid(useCurrent = true)
                            if (focus.isSpecified) {
                                val pan = event.calculatePan()
                                zoom = zoom.transform(frame(), focus.x, focus.y, event.calculateZoom(), pan.x, pan.y)
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (!moved && !multi) {
                        val now = down.uptimeMillis
                        if (now - lastTapAt <= DOUBLE_TAP_MS) {
                            lastTapAt = 0L
                            zoom = zoom.doubleTap(frame(), down.position.x, down.position.y)
                        } else {
                            lastTapAt = now
                        }
                    }
                }
            }
            .graphicsLayer {
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offsetX
                translationY = zoom.offsetY
            },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            bitmap = image,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun JumpDialog(state: PagesUiState, onText: (String) -> Unit, onJump: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.pages_jump_title)) },
        text = {
            OutlinedTextField(
                value = state.jumpText,
                onValueChange = onText,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text(stringResource(R.string.pages_jump_field)) },
                isError = state.jumpError != null,
                supportingText = when {
                    state.jumpError != null -> { { Text(state.jumpError.asString()) } }
                    !state.labelsKnown -> { { Text(stringResource(R.string.pages_jump_hint_file)) } }
                    else -> null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onJump() }),
            )
        },
        confirmButton = {
            TextButton(onClick = onJump, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.pages_jump_go)) }
        },
        dismissButton = {
            TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
        },
    )
}

// ---- превью ---------------------------------------------------------------

private fun samplePage(): ImageBitmap {
    val bitmap = Bitmap.createBitmap(800, 1130, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(AndroidColor.WHITE)
    val paint = Paint().apply { color = AndroidColor.DKGRAY; textSize = 40f; isAntiAlias = true }
    canvas.drawText("Школа", 60f, 120f, paint)
    paint.textSize = 28f
    for (i in 0 until 20) canvas.drawText("Жил старик со своею старухой у самого моря.", 60f, 200f + i * 40f, paint)
    return bitmap.asImageBitmap()
}

private fun sampleState(canRead: Boolean = true, jump: Boolean = false) = PagesUiState(
    loading = false, labelsKnown = true, title = "Литературное чтение. 2 класс", pageCount = 128, page = 13, label = "12",
    canRead = canRead, jumpOpen = jump, jumpText = "99",
    jumpError = if (jump) UiText.Res(R.string.book_page_missing, listOf(99)) else null,
)

@Composable
private fun PreviewPages(state: PagesUiState) = PagesContent(
    state, { _, _ -> null }, {}, {}, {}, {}, {}, {}, {}, {}, {}, previewImage = samplePage(),
)

@Preview(name = "Просмотр: светлая", showBackground = true, heightDp = 760)
@Composable
private fun PagesLight() = DomashkaTheme(darkTheme = false) { PreviewPages(sampleState()) }

@Preview(name = "Просмотр: тёмная", showBackground = true, heightDp = 760)
@Composable
private fun PagesDark() = DomashkaTheme(darkTheme = true) { PreviewPages(sampleState()) }

@Preview(name = "Просмотр: переход, тёмная", showBackground = true, heightDp = 760)
@Composable
private fun PagesJumpDark() = DomashkaTheme(darkTheme = true) { PreviewPages(sampleState(canRead = false, jump = true)) }

@Preview(name = "Просмотр: загрузка, светлая", showBackground = true, heightDp = 400)
@Composable
private fun PagesLoadingLight() = DomashkaTheme(darkTheme = false) {
    PagesContent(PagesUiState(), { _, _ -> null }, {}, {}, {}, {}, {}, {}, {}, {}, {})
}
