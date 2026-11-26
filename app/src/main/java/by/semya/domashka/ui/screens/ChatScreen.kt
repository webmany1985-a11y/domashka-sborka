package by.semya.domashka.ui.screens

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.ai.ChatTurn
import by.semya.domashka.ui.LessonSession
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.ChatUiState
import by.semya.domashka.ui.viewmodel.ChatViewModel
import by.semya.domashka.ui.viewmodel.SettingsStoreSource

/** «Спросить»: лента реплик, крупная кнопка микрофона, ответ показан и озвучен. */
@Composable
fun ChatScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: ChatViewModel = viewModel {
        ChatViewModel(
            assistant = container.assistant,
            speechInput = container.speechInput,
            speechOutput = container.speechOutput,
            settings = SettingsStoreSource(container.settingsStore),
            session = LessonSession.shared,
            journal = container.journal,
            pupils = container.pupilStore,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val leave = {
        vm.stopSpeaking()
        onBack()
    }
    BackHandler(onBack = leave)
    val mic = rememberMicAction(onDenied = vm::onMicDenied, onGranted = vm::startListening)
    ChatContent(
        state = state,
        onMic = mic,
        onStopListening = vm::stopListening,
        onMicAnyway = vm::startListeningAnyway,
        onStopSpeaking = vm::stopSpeaking,
        onRetry = vm::retry,
        onAsk = vm::ask,
        onRepeat = vm::repeat,
        onBack = leave,
    )
}

@Composable
fun ChatContent(
    state: ChatUiState,
    onMic: () -> Unit,
    onStopListening: () -> Unit,
    onMicAnyway: () -> Unit,
    onStopSpeaking: () -> Unit,
    onRetry: () -> Unit,
    onAsk: (String) -> Unit,
    onRepeat: (String) -> Unit,
    onBack: () -> Unit,
) {
    var typed by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    LaunchedEffect(state.turns.size, state.thinking) {
        val count = state.turns.size + if (state.thinking) 1 else 0
        if (count > 0) listState.animateScrollToItem(count - 1)
    }
    ScreenFrame(title = stringResource(R.string.chat_title), onBack = onBack, scrollable = false) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (state.turns.isEmpty() && !state.thinking) {
                Text(
                    stringResource(R.string.chat_empty),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                )
            } else {
                LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
                    items(state.turns) { turn -> Bubble(turn, state.speaking, onRepeat, onStopSpeaking) }
                    if (state.thinking) {
                        item {
                            Text(stringResource(R.string.chat_thinking), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
            }
        }
        // Подсказки: нажать — вопрос в поле, дописать своё и отправить
        if (!state.thinking && !state.listening) {
            Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Объясни задачу ", "Проверь мой ответ: ", "Как пишется слово ", "Что значит слово ", "Расскажи интересное").forEach { c ->
                    androidx.compose.material3.AssistChip(onClick = { typed = c }, label = { Text(c.trim(), fontSize = 15.sp) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
        }
        state.voiceNotice?.let { NoticeCard(it, Modifier.padding(top = 8.dp)) }
        state.notice?.let { notice ->
            NoticeCard(notice, Modifier.padding(top = 8.dp)) {
                if (state.canTryAnyway) SmallTextButton(stringResource(R.string.try_anyway), onMicAnyway)
            }
        }
        state.error?.let { ErrorCard(it, onRetry, Modifier.padding(top = 8.dp)) }
        if (state.listening) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            Text(
                state.partial.ifBlank { stringResource(R.string.reading_listening) },
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(stringResource(R.string.chat_type_hint)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    onAsk(typed)
                    typed = ""
                }),
                maxLines = 3,
            )
            IconButton(
                onClick = {
                    onAsk(typed)
                    typed = ""
                },
                enabled = typed.isNotBlank() && !state.thinking,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.chat_send))
            }
        }
        if (state.speaking) {
            BigButton(stringResource(R.string.stop_speaking), onStopSpeaking, Modifier.padding(top = 8.dp), icon = R.drawable.ic_stop, outlined = true)
        }
        if (state.listening) {
            BigButton(stringResource(R.string.answer_done), onStopListening, Modifier.padding(top = 8.dp), icon = R.drawable.ic_stop)
        } else {
            BigButton(
                stringResource(R.string.chat_ask),
                onMic,
                Modifier.padding(top = 8.dp),
                icon = R.drawable.ic_mic,
                enabled = !state.thinking,
            )
        }
    }
}

@Composable
private fun Bubble(turn: ChatTurn, speaking: Boolean, onRepeat: (String) -> Unit, onStopSpeaking: () -> Unit) {
    val child = turn.role == ChatTurn.Role.CHILD
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (child) Arrangement.End else Arrangement.Start) {
        by.semya.domashka.ui.visual.Glass(
            Modifier.fillMaxWidth(0.88f),
            corner = 20.dp,
            glow = if (child) MaterialTheme.colorScheme.primary else null,
        ) {
            Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (child) Text(turn.text, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp), modifier = Modifier.weight(1f))
                else Steps(turn.text, Modifier.weight(1f))
                if (!child) {
                    IconButton(onClick = { onRepeat(turn.text) }, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_volume), contentDescription = stringResource(R.string.chat_repeat))
                    }
                }
            }
        }
    }
}

private val SampleTurns = listOf(
    ChatTurn(ChatTurn.Role.CHILD, "Почему курочка золотое яйцо снесла?"),
    ChatTurn(ChatTurn.Role.ASSISTANT, "Это сказка, в ней бывают чудеса. А как ты думаешь, почему дед с бабой удивились?"),
)

@Preview(name = "Беседа, светлая", showBackground = true, heightDp = 700)
@Composable
private fun ChatLight() = DomashkaTheme(darkTheme = false) {
    ChatContent(ChatUiState(turns = SampleTurns), {}, {}, {}, {}, {}, {}, {}, {})
}

@Preview(name = "Беседа, тёмная", showBackground = true, heightDp = 700)
@Composable
private fun ChatDark() = DomashkaTheme(darkTheme = true) {
    ChatContent(ChatUiState(turns = SampleTurns, listening = true, notice = UiText.Res(R.string.chat_not_supported_be)), {}, {}, {}, {}, {}, {}, {}, {})
}

/** Ответ по шагам: строки «1. …», «2) …» — кружок с номером и текст; остальное — абзацами. */
@Composable
private fun Steps(text: String, modifier: Modifier) {
    val style = MaterialTheme.typography.bodyLarge.copy(fontSize = 20.sp, lineHeight = 28.sp)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        text.lines().filter { it.isNotBlank() }.forEach { line ->
            val m = Regex("^\\s*(\\d{1,2})[.)]\\s+(.*)").find(line)
            if (m == null) Text(line.trim(), style = style)
            else Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(shape = androidx.compose.foundation.shape.CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp)) {
                    Box(contentAlignment = Alignment.Center) { Text(m.groupValues[1], color = MaterialTheme.colorScheme.onPrimary, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
                }
                Text(m.groupValues[2], style = style)
            }
        }
    }
}
