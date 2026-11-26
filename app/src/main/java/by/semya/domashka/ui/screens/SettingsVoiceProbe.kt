package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.ProbeCheck
import by.semya.domashka.core.ai.ProbeResult
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.theme.StatusColors
import by.semya.domashka.ui.viewmodel.ProbeUiState
import by.semya.domashka.ui.viewmodel.SettingsUiState
import by.semya.domashka.ui.viewmodel.SettingsViewModel
import by.semya.domashka.ui.viewmodel.VoiceChoice

// ---- голос ------------------------------------------------------------------

/** Голос: общие темп и высота, затем голоса русского и белорусского. Действует сразу, без «Сохранить». */
@Composable
fun VoiceCard(state: SettingsUiState, actions: SettingsActions) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.settings_voice), style = MaterialTheme.typography.titleLarge)
        if (!state.voicesLoaded) {
            LoadingLine(stringResource(R.string.voice_loading))
        }
        VoiceSlider(
            title = R.string.voice_rate,
            value = state.speechRate,
            hint = when {
                state.speechRate < 0.85f -> R.string.voice_rate_slow
                state.speechRate > 1.15f -> R.string.voice_rate_fast
                else -> R.string.voice_rate_normal
            },
            onChange = actions.onSpeechRate,
            onFinished = actions.onSpeechCommit,
        )
        VoiceSlider(
            title = R.string.voice_pitch,
            value = state.speechPitch,
            hint = when {
                state.speechPitch < 0.85f -> R.string.voice_pitch_low
                state.speechPitch > 1.15f -> R.string.voice_pitch_high
                else -> R.string.voice_pitch_normal
            },
            onChange = actions.onSpeechPitch,
            onFinished = actions.onSpeechCommit,
        )
        VoiceBlock(Language.RU, R.string.voice_ru_title, R.string.voice_none_ru, state.voiceRu, state, actions)
        VoiceBlock(Language.BE, R.string.voice_be_title, R.string.voice_none_be, state.voiceBe, state, actions)
        state.voiceMessage?.let { Text(it.asString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VoiceBlock(
    language: Language,
    title: Int,
    noneText: Int,
    choice: VoiceChoice,
    state: SettingsUiState,
    actions: SettingsActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = choice.selectedId == null,
                onClick = { actions.onVoice(language, null) },
                label = { Text(stringResource(R.string.voice_default), fontSize = 16.sp) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            choice.voices.forEach { voice ->
                FilterChip(
                    selected = choice.selectedId == voice.id,
                    onClick = { actions.onVoice(language, voice.id) },
                    label = { Text(voice.title, fontSize = 16.sp) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
        if (state.voicesLoaded && choice.voices.isEmpty()) {
            Text(stringResource(noneText), style = MaterialTheme.typography.bodyMedium)
        }
        choice.problem?.let {
            Text(it.asString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        val testing = state.testingVoice == language
        OutlinedButton(
            onClick = { actions.onTestVoice(language) },
            enabled = state.testingVoice == null,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Text(stringResource(if (testing) R.string.voice_testing else R.string.voice_test))
        }
    }
}

@Composable
private fun VoiceSlider(title: Int, value: Float, hint: Int, onChange: (Float) -> Unit, onFinished: () -> Unit) {
    val name = stringResource(title)
    val hintText = stringResource(hint)
    Column {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(hintText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            onValueChangeFinished = onFinished,
            // Ниже половины речь неразборчива, выше полутора — тараторит
            valueRange = SettingsViewModel.SPEECH_MIN..SettingsViewModel.SPEECH_MAX,
            steps = 9,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .semantics { contentDescription = "$name: $hintText" },
        )
    }
}

// ---- проверка модели ---------------------------------------------------------

/** Кнопка «Проверить» и итог под полем модели. */
@Composable
fun ProbeBlock(buttonDescription: Int, probe: ProbeUiState, onClick: () -> Unit) {
    val description = stringResource(buttonDescription)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = onClick,
            enabled = !probe.running,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .semantics { contentDescription = description },
        ) {
            Text(stringResource(if (probe.running) R.string.probe_running else R.string.probe_button))
        }
        probe.error?.let {
            Text(it.asString(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        probe.result?.let { ProbeSummary(it) }
    }
}

@Composable
fun ProbeSummary(result: ProbeResult) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        ProbeLine(R.string.probe_key, result.keyAccepted)
        ProbeLine(R.string.probe_model, result.modelKnown)
        ProbeLine(R.string.probe_text, result.textWorks)
        ProbeLine(R.string.probe_image, result.imageWorks)
        ProbeLine(R.string.probe_tools, result.toolsWork)
        result.latencyMs?.let {
            Text(
                stringResource(R.string.probe_latency, stringResource(R.string.seconds_value, "%.1f".format(java.util.Locale("ru"), it / 1000.0))),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(result.summary, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ProbeLine(label: Int, check: ProbeCheck) {
    val (mark, word, color) = when (check) {
        ProbeCheck.OK -> Triple("✓", R.string.probe_yes, StatusColors.ok)
        ProbeCheck.FAIL -> Triple("✗", R.string.probe_no, StatusColors.fail)
        ProbeCheck.NOT_CHECKED -> Triple("–", R.string.probe_unchecked, StatusColors.unchecked)
    }
    Text(
        "$mark " + stringResource(R.string.probe_line, stringResource(label), stringResource(word)),
        style = MaterialTheme.typography.bodyLarge,
        color = color,
        modifier = Modifier.heightIn(min = 28.dp),
    )
}
