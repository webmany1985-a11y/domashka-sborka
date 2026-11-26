package by.semya.domashka.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import by.semya.domashka.core.ai.ModelCatalog
import by.semya.domashka.core.ai.ModelInfo
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiPresets
import by.semya.domashka.core.ai.AiTask
import by.semya.domashka.core.ai.ProbeCheck
import by.semya.domashka.core.ai.ProbeResult
import by.semya.domashka.speech.VoiceOption
import by.semya.domashka.ui.UiText
import by.semya.domashka.ui.viewmodel.ProbeUiState
import by.semya.domashka.ui.viewmodel.VoiceChoice
import by.semya.domashka.ui.asString
import by.semya.domashka.ui.navigation.LocalAppContainer
import by.semya.domashka.ui.theme.DomashkaTheme
import by.semya.domashka.ui.viewmodel.CorePinChecker
import by.semya.domashka.ui.viewmodel.PinVault
import by.semya.domashka.ui.viewmodel.SecureStoreSecrets
import by.semya.domashka.ui.viewmodel.SettingsStoreSource
import by.semya.domashka.ui.viewmodel.SettingsUiState
import by.semya.domashka.ui.viewmodel.SettingsViewModel

private const val KEYS_URL = "https://openrouter.ai/settings/keys"

/** Настройки для родителя: имя, служба и модели, ключ, токен обновлений, ПИН. */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val vm: SettingsViewModel = viewModel {
        SettingsViewModel(
            settings = SettingsStoreSource(container.settingsStore),
            secrets = SecureStoreSecrets(container.secureStore),
            vault = PinVault(CorePinChecker),
            speech = container.speechOutput,
            probe = container.modelProbe,
            catalog = container.modelCatalog,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    SettingsContent(
        state = state,
        actions = SettingsActions(
            onChildName = vm::onChildName,
            onHomeAddress = vm::onHomeAddress,
            onStartStop = vm::onStartStop,
            onDefaultLanguage = vm::onDefaultLanguage,
            onService = vm::onService,
            onVisionModel = vm::onVisionModel,
            onChatModel = vm::onChatModel,
            onApiKey = vm::onApiKey,
            onClearApiKey = vm::clearApiKey,
            onOpenKeys = { runCatching { uri.openUri(KEYS_URL) } },
            onGithubToken = vm::onGithubToken,
            onClearGithub = vm::clearGithubToken,
            onNewPin = vm::onNewPin,
            onNewPinRepeat = vm::onNewPinRepeat,
            onChangePin = vm::changePin,
            onSave = vm::save,
            onVoice = vm::onVoice,
            onSpeechRate = vm::onSpeechRate,
            onSpeechPitch = vm::onSpeechPitch,
            onSpeechCommit = vm::commitSpeech,
            onTestVoice = vm::testVoice,
            onProbe = vm::checkModel,
            onOpenCatalog = vm::openCatalog,
            onCloseCatalog = vm::closeCatalog,
            onRefreshCatalog = vm::refreshCatalog,
            onCatalogQuery = vm::onPickerQuery,
            onPickModel = vm::pickModel,
        ),
        onBack = onBack,
    )
}

data class SettingsActions(
    val onChildName: (String) -> Unit = {},
    val onHomeAddress: (String) -> Unit = {},
    val onStartStop: (String) -> Unit = {},
    val onDefaultLanguage: (Language) -> Unit = {},
    val onService: (String) -> Unit = {},
    val onVisionModel: (String) -> Unit = {},
    val onChatModel: (String) -> Unit = {},
    val onApiKey: (String) -> Unit = {},
    val onClearApiKey: () -> Unit = {},
    val onOpenKeys: () -> Unit = {},
    val onGithubToken: (String) -> Unit = {},
    val onClearGithub: () -> Unit = {},
    val onNewPin: (String) -> Unit = {},
    val onNewPinRepeat: (String) -> Unit = {},
    val onChangePin: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onVoice: (Language, String?) -> Unit = { _, _ -> },
    val onSpeechRate: (Float) -> Unit = {},
    val onSpeechPitch: (Float) -> Unit = {},
    val onSpeechCommit: () -> Unit = {},
    val onTestVoice: (Language) -> Unit = {},
    val onProbe: (AiTask) -> Unit = {},
    val onOpenCatalog: () -> Unit = {},
    val onCloseCatalog: () -> Unit = {},
    val onRefreshCatalog: () -> Unit = {},
    val onCatalogQuery: (String) -> Unit = {},
    val onPickModel: (AiTask, String) -> Unit = { _, _ -> },
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsContent(state: SettingsUiState, actions: SettingsActions, onBack: () -> Unit) {
    val preset = AiPresets.byTitle(state.serviceTitle)
    val models = AiPresets.visibleModels(preset.baseUrl, preset.models)
    ScreenFrame(title = stringResource(R.string.settings_title), onBack = onBack) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Section(R.string.settings_child)
            Text(stringResource(R.string.settings_default_language), style = MaterialTheme.typography.bodyLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Language.entries.forEachIndexed { index, language ->
                    SegmentedButton(
                        selected = state.defaultLanguage == language,
                        onClick = { actions.onDefaultLanguage(language) },
                        shape = SegmentedButtonDefaults.itemShape(index, Language.entries.size),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(language.title) }
                }
            }

            HorizontalDivider()
            VoiceCard(state, actions)

            HorizontalDivider()
            LightViewCard()


            HorizontalDivider()
            Section(R.string.settings_service)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiPresets.ALL.forEach { p ->
                    FilterChip(
                        selected = state.serviceTitle == p.title,
                        onClick = { actions.onService(p.title) },
                        label = { Text(p.title, fontSize = 16.sp) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            ModelField(R.string.settings_vision_model, state.visionModel, models, actions.onVisionModel)
            ProbeBlock(R.string.probe_button_vision, state.probeVision) { actions.onProbe(AiTask.VISION) }
            ModelField(R.string.settings_chat_model, state.chatModel, models, actions.onChatModel)
            ProbeBlock(R.string.probe_button_chat, state.probeChat) { actions.onProbe(AiTask.CHAT) }
            if (preset.title == AiPresets.OPENROUTER.title) {
                Text(stringResource(R.string.settings_all_models_hint), style = MaterialTheme.typography.bodyMedium)
                BigButton(stringResource(R.string.catalog_load_all), actions.onOpenCatalog, outlined = true)
                if (state.pickerOpen) ModelPickerDialog(state, actions)
            }

            SecretField(
                label = R.string.settings_api_key,
                saved = state.apiKeySaved,
                input = state.apiKeyInput,
                onInput = actions.onApiKey,
                onClear = actions.onClearApiKey,
            )
            SmallTextButton(stringResource(R.string.settings_get_key), actions.onOpenKeys)
            if (!state.encryptionWorks) {
                Text(
                    stringResource(R.string.settings_no_encryption),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            HorizontalDivider()
            Section(R.string.settings_updates)
            Text(stringResource(R.string.settings_github_hint), style = MaterialTheme.typography.bodyMedium)
            SecretField(
                label = R.string.settings_github_token,
                saved = state.githubSaved,
                input = state.githubInput,
                onInput = actions.onGithubToken,
                onClear = actions.onClearGithub,
            )

            state.message?.let {
                Text(
                    it.asString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (state.messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
            BigButton(stringResource(R.string.settings_save), actions.onSave)

            HorizontalDivider()
            Section(R.string.settings_pin)
            PinField(R.string.settings_new_pin, state.newPin, actions.onNewPin)
            PinField(R.string.settings_new_pin_repeat, state.newPinRepeat, actions.onNewPinRepeat)
            BigButton(stringResource(R.string.settings_change_pin), actions.onChangePin, outlined = true)
        }
    }
}

/** Вид приложения (сборка 50): лёгкий — без 3D, для слабого телефона; «Сам» — по памяти телефона. */
@Composable
private fun LightViewCard() {
    val container = LocalAppContainer.current
    val settings by container.settingsStore.settings.collectAsStateWithLifecycle()
    val auto = by.semya.domashka.ui.visual.isLowEnd(androidx.compose.ui.platform.LocalContext.current)
    Text("Вид", style = MaterialTheme.typography.titleLarge)
    Text(
        "Лёгкий — без 3D: небо без звёзд, плоский шар, значки не вращаются, страницы листаются сдвигом. Меньше памяти " +
            "и батареи. «Сам» — лёгкий на слабом телефоне (на этом: ${if (auto) "лёгкий" else "полный"}).",
        style = MaterialTheme.typography.bodyMedium,
    )
    val options = listOf<Pair<Boolean?, String>>(null to "Сам", true to "Лёгкий", false to "Полный")
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = settings.lightView == value,
                onClick = { container.settingsStore.update { it.copy(lightView = value) } },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(label) }
        }
    }
}

@Composable
private fun Section(title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleLarge)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelField(label: Int, value: String, models: List<String>, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(label)) },
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            models.forEach { m ->
                androidx.compose.material3.AssistChip(
                    onClick = { onChange(m) },
                    label = { Text(m, fontSize = 13.sp) },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
}

/** Перечень всех моделей OpenRouter: поиск, цена, пометка «не видит картинки», выбор для фото и для беседы. */
@Composable
private fun ModelPickerDialog(state: SettingsUiState, actions: SettingsActions) {
    val found = ModelCatalog.search(state.catalogModels, state.pickerQuery)
    AlertDialog(
        onDismissRequest = actions.onCloseCatalog,
        title = { Text(stringResource(R.string.catalog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.pickerQuery,
                    onValueChange = actions.onCatalogQuery,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.catalog_search)) },
                )
                if (state.catalogLoading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.catalog_loading))
                    }
                }
                state.catalogError?.let {
                    Text(it.asString(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                if (state.catalogModels.isNotEmpty()) {
                    val (all, free) = ModelCatalog.counts(state.catalogModels)
                    Text(stringResource(R.string.catalog_counts, all, free), style = MaterialTheme.typography.bodyMedium)
                    if (found.size == ModelCatalog.SEARCH_LIMIT) {
                        Text(stringResource(R.string.catalog_refine, ModelCatalog.SEARCH_LIMIT), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(found, key = { it.id }) { model -> ModelRow(model, state, actions) }
                }
            }
        },
        confirmButton = { SmallTextButton(stringResource(R.string.catalog_close), actions.onCloseCatalog) },
        dismissButton = {
            SmallTextButton(stringResource(R.string.catalog_refresh), actions.onRefreshCatalog, enabled = !state.catalogLoading)
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelRow(model: ModelInfo, state: SettingsUiState, actions: SettingsActions) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(model.name, style = MaterialTheme.typography.titleSmall)
        Text(model.id, style = MaterialTheme.typography.bodySmall)
        Text(ModelCatalog.priceLabel(model), style = MaterialTheme.typography.bodyMedium)
        if (ModelCatalog.noImages(model)) {
            Text(
                ModelCatalog.NO_IMAGES_LABEL,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.visionModel == model.id,
                onClick = { actions.onPickModel(AiTask.VISION, model.id) },
                label = { Text(stringResource(R.string.catalog_for_photo), fontSize = 14.sp) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
            FilterChip(
                selected = state.chatModel == model.id,
                onClick = { actions.onPickModel(AiTask.CHAT, model.id) },
                label = { Text(stringResource(R.string.catalog_for_chat), fontSize = 14.sp) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
        HorizontalDivider()
    }
}

/** Секрет: сохранённое значение не показывается — только «ключ сохранён» и ввод нового. */
@Composable
private fun SecretField(label: Int, saved: Boolean, input: String, onInput: (String) -> Unit, onClear: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val eye4 = rememberSecret()
        OutlinedTextField(
            value = input,
            onValueChange = onInput,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = eye4.transformation, trailingIcon = eye4.icon,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            label = { Text(stringResource(label)) },
            supportingText = {
                Text(stringResource(if (saved) R.string.secret_saved else R.string.secret_not_set))
            },
        )
        if (saved) SmallTextButton(stringResource(R.string.secret_clear), onClear)
    }
}

@Composable
private fun PinField(label: Int, value: String, onChange: (String) -> Unit) {
    val eye5 = rememberSecret()
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        visualTransformation = eye5.transformation, trailingIcon = eye5.icon,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        label = { Text(stringResource(label)) },
    )
}

private val SampleState = SettingsUiState(
    loaded = true,
    childName = "Иван",
    serviceTitle = AiPresets.OPENROUTER.title,
    visionModel = AiPresets.OPENROUTER.visionModel,
    chatModel = AiPresets.OPENROUTER.chatModel,
    apiKeySaved = true,
)

@Preview(name = "Настройки, светлая", showBackground = true, heightDp = 1800)
@Composable
private fun SettingsLight() = DomashkaTheme(darkTheme = false) { SettingsContent(SampleState, SettingsActions(), {}) }

@Preview(name = "Настройки, тёмная", showBackground = true, heightDp = 1800)
@Composable
private fun SettingsDark() = DomashkaTheme(darkTheme = true) {
    SettingsContent(SampleState.copy(apiKeySaved = false, encryptionWorks = false), SettingsActions(), {})
}

private val VoiceSampleState = SampleState.copy(
    voicesLoaded = true,
    voiceRu = VoiceChoice(
        voices = listOf(
            VoiceOption("ru1", "Голос 1 (женский)", false),
            VoiceOption("ru2", "Голос 2, нужен интернет", true),
        ),
        selectedId = "ru3",
        problem = UiText.Res(R.string.voice_missing),
    ),
    voiceBe = VoiceChoice(),
    probeVision = ProbeUiState(
        result = ProbeResult(
            keyAccepted = ProbeCheck.OK,
            modelKnown = ProbeCheck.OK,
            textWorks = ProbeCheck.OK,
            imageWorks = ProbeCheck.FAIL,
            toolsWork = ProbeCheck.NOT_CHECKED,
            latencyMs = 1800,
            summary = "Ключ работает, но эта модель не принимает картинки: выберите другую для фото.",
        ),
    ),
    probeChat = ProbeUiState(running = true),
)

@Preview(name = "Настройки: голос и проверка, светлая", showBackground = true, heightDp = 2400)
@Composable
private fun SettingsVoiceLight() = DomashkaTheme(darkTheme = false) { SettingsContent(VoiceSampleState, SettingsActions(), {}) }

@Preview(name = "Настройки: голос и проверка, тёмная", showBackground = true, heightDp = 2400)
@Composable
private fun SettingsVoiceDark() = DomashkaTheme(darkTheme = true) { SettingsContent(VoiceSampleState, SettingsActions(), {}) }
