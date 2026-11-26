package by.semya.domashka.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.createSavedStateHandle
import by.semya.domashka.R
import by.semya.domashka.core.book.PdfPageMap
import by.semya.domashka.core.book.TextbookMatch
import by.semya.domashka.core.homework.DiaryCheckMode
import by.semya.domashka.core.homework.NotebookReview
import by.semya.domashka.storage.PhotoFiles
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.viewmodel.DiaryCheckBusy
import by.semya.domashka.ui.viewmodel.DiaryCheckNav
import by.semya.domashka.ui.viewmodel.DiaryCheckViewModel
import by.semya.domashka.ui.viewmodel.FoundTaskPage
import by.semya.domashka.ui.viewmodel.ReadTarget
import by.semya.domashka.ui.viewmodel.TaskPageLocator
import by.semya.domashka.ui.viewmodel.VoicePlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * «Проверить» из дневника (сборка 74). Литература 2 класса — экран сразу уходит в «Проверку чтения»;
 * остальные предметы — «Сфотографируй тетрадь» → оценки «Правильность», «Аккуратность», «Корректность» и
 * разбор ошибок. Без выбора учебника и страницы: предмет и задание — из записи дневника.
 */
@Composable
fun DiaryCheckScreen(
    onBack: () -> Unit,
    onReading: (bookId: String, target: ReadTarget) -> Unit,
    onReadingByPhoto: () -> Unit,
    onPoem: (diaryId: String) -> Unit = {},
) {
    val container = LocalAppContainer.current
    val pupil = container.pupilStore.selected.value
    val vm: DiaryCheckViewModel = viewModel {
                val diary = container.pupilData.diary(pupil.id)
                val shelf = container.bookShelf
                val locator = TaskPageLocator(shelf, { id -> container.pupilData.history(id) })
                val voice = VoicePlayer(container.speechOutput)
                val voiceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
                DiaryCheckViewModel(
                    savedState = createSavedStateHandle(),
                    loadEntry = { id -> diary.load().firstOrNull { it.id == id } },
                    grade = TextbookMatch.pupilGrade(pupil.className),
                    findPage = { entry ->
                        locator.find(entry, pupil.id, pupil.className).page?.let { p ->
                            val text = runCatching { shelf.pageTexts(p.bookId)?.get(p.pdfPage) }.getOrNull()
                            val target = runCatching {
                                PdfPageMap(shelf.open(p.bookId).chapters).fragmentOfPage(p.pdfPage)
                            }.getOrNull()?.let { ReadTarget(it.chapter, it.fragment) }
                            FoundTaskPage(p.bookId, p.pdfPage, text, target)
                        }
                    },
                    review = { task, image -> container.notebookReviewer.review(task, image) },
                    photos = container.notebookPhotos,
                    markChecked = { id, outcome -> diary.setChecked(id, true, outcome) },
                    speak = { text, language ->
                        voiceScope.launch { runCatching { if (voice.isAvailable(language)) voice.speak(text, language) } }
                    },
                    onClose = { voice.stop(); voiceScope.cancel() },
                )
    }
    val state by vm.state.collectAsStateWithLifecycle()

    LaunchedEffect(state.nav) {
        when (val n = state.nav) {
            is DiaryCheckNav.Reading -> { vm.navHandled(); onReading(n.bookId, n.target) }
            DiaryCheckNav.ReadingByPhoto -> { vm.navHandled(); onReadingByPhoto() }
            is DiaryCheckNav.Poem -> { vm.navHandled(); onPoem(n.diaryId) }
            null -> Unit
        }
    }

    val photoFiles = container.photoFiles
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var cameraMissing by rememberSaveable { mutableStateOf(false) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingUri
        if (ok && uri != null) vm.onPhoto { photoFiles.readForModel(uri, PhotoFiles.NOTEBOOK_MAX_SIDE) }
    }
    val shoot = {
        try {
            val uri = photoFiles.newPhotoUri()
            pendingUri = uri
            takePicture.launch(uri)
        } catch (e: android.content.ActivityNotFoundException) {
            cameraMissing = true
        }
    }

    ScreenFrame(title = "Проверка задания", onBack = onBack) {
        if (state.subjectName.isNotEmpty()) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(state.subjectName, style = MaterialTheme.typography.titleLarge)
                    Text("Задано: ${state.task}", style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, lineHeight = 30.sp))
                }
            }
        }
        when {
            state.busy == DiaryCheckBusy.LOADING -> Waiting("Открываю задание…")
            state.busy == DiaryCheckBusy.OPENING_READING -> Waiting("Открываю проверку чтения…")
            state.busy == DiaryCheckBusy.CHECKING -> Waiting("Проверяю тетрадь…")
            state.mode == DiaryCheckMode.READING -> {
                // Вернулись из «Проверки чтения»
                BigButton("Проверить чтение ещё раз", vm::readingAgain, icon = R.drawable.ic_book, outlined = true)
                BigButton("Готово", onBack)
            }
            state.review != null -> ReviewBlock(state.review!!, onAgain = { vm.again(); shoot() }, onDone = onBack)
            state.mode == DiaryCheckMode.NOTEBOOK -> {
                Text(
                    "Сделай задание в тетради и сфотографируй страницу — проверю правильность, аккуратность и корректность.",
                    style = MaterialTheme.typography.titleMedium,
                )
                BigButton("Сфотографировать тетрадь", shoot, icon = R.drawable.ic_camera)
                if (state.hasPhoto) {
                    BigButton("Проверить ещё раз", vm::retry, icon = R.drawable.ic_notebook, outlined = true)
                }
            }
        }
        if (cameraMissing) ErrorText("На телефоне не нашлось камеры для снимка.")
        state.error?.let { ErrorText(it) }
    }
}

@Composable
private fun Waiting(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CircularProgressIndicator(Modifier.size(36.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun ErrorText(text: String) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

/** Оценки звёздами, итог и разбор ошибок. */
@Composable
private fun ReviewBlock(r: NotebookReview, onAgain: () -> Unit, onDone: () -> Unit) {
    if (r.legible) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ScoreRow("Правильность", r.correctness)
                ScoreRow("Аккуратность", r.neatness)
                ScoreRow("Корректность", r.literacy)
            }
        }
    }
    Text(r.reply, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 22.sp, lineHeight = 30.sp))
    if (r.mistakes.isNotEmpty()) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Что исправить:", style = MaterialTheme.typography.titleMedium)
                r.mistakes.forEachIndexed { i, m -> Text("${i + 1}. $m", style = MaterialTheme.typography.bodyLarge) }
            }
        }
    }
    when {
        !r.legible -> BigButton("Сфотографировать ещё раз", onAgain, icon = R.drawable.ic_camera)
        r.allRight -> BigButton("Готово", onDone)
        else -> {
            BigButton("Исправил — сфотографировать снова", onAgain, icon = R.drawable.ic_camera)
            BigButton("Готово", onDone, outlined = true)
        }
    }
}

@Composable
private fun ScoreRow(label: String, score: Int?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.width(150.dp))
        val stars = if (score == null) "—" else "★".repeat(score) + "☆".repeat(NotebookReview.MAX_SCORE - score)
        Text(stars, fontSize = 26.sp, color = MaterialTheme.colorScheme.primary)
        if (score != null) Text("  $score из ${NotebookReview.MAX_SCORE}", style = MaterialTheme.typography.bodyLarge)
    }
}
