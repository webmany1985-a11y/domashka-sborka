package by.semya.domashka.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.book.PdfPageMap
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.viewmodel.FoundTaskPage
import by.semya.domashka.ui.viewmodel.PoemStage
import by.semya.domashka.ui.viewmodel.PoemUiState
import by.semya.domashka.ui.viewmodel.PoemViewModel
import by.semya.domashka.ui.viewmodel.ReadTarget
import by.semya.domashka.ui.viewmodel.TaskPageLocator
import by.semya.domashka.ui.viewmodel.VoicePlayer

/**
 * «Стихотворение наизусть» (сборка 75): ребёнок рассказывает, телефон слушает непрерывно. Рассказанные слова
 * появляются на экране, остальные скрыты («Подглядеть» — весь текст); ошибка и подсказка — крупно и голосом.
 */
@Composable
fun PoemScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val pupil = container.pupilStore.selected.value
    val vm: PoemViewModel = viewModel {
        val diary = container.pupilData.diary(pupil.id)
        val shelf = container.bookShelf
        val locator = TaskPageLocator(shelf, { id -> container.pupilData.history(id) })
        val voice = VoicePlayer(container.speechOutput)
        PoemViewModel(
            savedState = createSavedStateHandle(),
            loadEntry = { id -> diary.load().firstOrNull { it.id == id } },
            findPage = { entry ->
                locator.find(entry, pupil.id, pupil.className).page?.let { p ->
                    val text = runCatching { shelf.pageTexts(p.bookId)?.get(p.pdfPage) }.getOrNull()
                    val target = runCatching { PdfPageMap(shelf.open(p.bookId).chapters).fragmentOfPage(p.pdfPage) }
                        .getOrNull()?.let { ReadTarget(it.chapter, it.fragment) }
                    FoundTaskPage(p.bookId, p.pdfPage, text, target)
                }
            },
            pageImage = { id, page -> shelf.pdfPageImage(id, page) },
            findPoem = { task, language, text, image -> container.poemTextFinder.find(task, language, text, image) },
            speechInput = container.speechInput,
            speak = { text, language -> if (voice.isAvailable(language)) voice.speak(text, language) },
            stopVoice = { voice.stop() },
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val mic = rememberMicAction(onDenied = vm::onMicDenied, onGranted = vm::start)

    val photoFiles = container.photoFiles
    var pendingUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val takePicture = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = pendingUri
        if (ok && uri != null) vm.onPagePhoto { photoFiles.readForModel(uri) }
    }
    val shoot = {
        runCatching {
            val uri = photoFiles.newPhotoUri()
            pendingUri = uri
            takePicture.launch(uri)
        }
        Unit
    }
    val leave = { vm.stop(); onBack() }

    ScreenFrame(title = "Стихотворение наизусть", onBack = leave) {
        if (state.subjectName.isNotEmpty()) {
            Text("${state.subjectName}: ${state.task}", style = MaterialTheme.typography.titleMedium)
        }
        when (state.stage) {
            PoemStage.LOADING -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(Modifier.size(36.dp))
                Text("Ищу стихотворение в учебнике…", style = MaterialTheme.typography.titleMedium)
            }
            PoemStage.NEED_PHOTO -> {
                Text("Сфотографируй страницу учебника, где напечатано стихотворение.", style = MaterialTheme.typography.titleMedium)
                BigButton("Сфотографировать страницу", shoot, icon = R.drawable.ic_camera)
            }
            else -> {
                if (state.title.isNotBlank()) Text(state.title, style = MaterialTheme.typography.titleLarge)
                PoemText(state)
                state.prompt?.let {
                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                        Text(it, Modifier.padding(16.dp), fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                when (state.stage) {
                    PoemStage.READY -> {
                        Text(
                            if (state.position == 0) "Нажми «Рассказывать» и рассказывай стихотворение. Не торопись — я подожду. Забудешь слово — подскажу."
                            else "Остановлено на ${state.position}-м слове. Нажми «Рассказывать» — начнём сначала.",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        BigButton("Рассказывать", mic, icon = R.drawable.ic_mic)
                    }
                    PoemStage.LISTENING -> {
                        Text(
                            if (state.speaking) "🔊 Слушай…" else "🎤 Слушаю… ${state.heard}".trimEnd(),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        BigButton("Стоп", vm::stop, icon = R.drawable.ic_stop, outlined = true)
                    }
                    PoemStage.DONE -> {
                        state.result?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
                        BigButton("Ещё раз", mic, icon = R.drawable.ic_mic)
                        BigButton("Готово", leave, outlined = true)
                    }
                    else -> Unit
                }
                SmallTextButton(if (state.showText) "Скрыть текст" else "Подглядеть текст", vm::toggleText)
            }
        }
        state.error?.let {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

/** Текст: рассказанное — видно (ошибки и подсказки — цветом), остальное — точками, пока не «Подглядеть». */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PoemText(state: PoemUiState) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            state.lines.forEach { line ->
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    line.words.forEach { (i, w) ->
                        val told = i < state.position
                        val color = when {
                            i in state.flagged && told -> MaterialTheme.colorScheme.error
                            told -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val text = if (told || state.showText) w.shown else "•".repeat(w.shown.length.coerceIn(2, 6))
                        Text(text, fontSize = 22.sp, color = color, fontWeight = if (i == state.position) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}
