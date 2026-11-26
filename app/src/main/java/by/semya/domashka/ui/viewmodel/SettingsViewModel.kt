package by.semya.domashka.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import by.semya.domashka.R
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiPresets
import by.semya.domashka.core.ai.AiConfig
import by.semya.domashka.core.ai.AiTask
import by.semya.domashka.core.ai.CatalogSnapshot
import by.semya.domashka.core.ai.ModelCatalogSource
import by.semya.domashka.core.ai.ModelInfo
import by.semya.domashka.core.ai.ModelProbe
import by.semya.domashka.core.ai.ProbeResult
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.speech.SpeechOutput
import by.semya.domashka.speech.VoiceOption
import by.semya.domashka.ui.UiText
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Голоса одного языка для выбора: список телефона, выбранный и почему он не применён. */
data class VoiceChoice(
    val voices: List<VoiceOption> = emptyList(),
    /** Voice.name; null — «По умолчанию». */
    val selectedId: String? = null,
    val problem: UiText? = null,
)

/** Проверка одной модели: идёт, итог либо причина, по которой проверить не вышло. */
data class ProbeUiState(
    val running: Boolean = false,
    val result: ProbeResult? = null,
    val error: UiText? = null,
)

data class SettingsUiState(
    val loaded: Boolean = false,
    val childName: String = "",
    val homeAddress: String = "",
    /** Остановка для маршрута домой (HomeRoute.formatStop); пусто — от места ребёнка. */
    val startStop: String = "",
    val defaultLanguage: Language = Language.RU,
    val serviceTitle: String = AiPresets.DEFAULT.title,
    val visionModel: String = "",
    val chatModel: String = "",
    /** Введённый ключ; сохранённый на экран не возвращается — только факт [apiKeySaved]. */
    val apiKeyInput: String = "",
    val apiKeySaved: Boolean = false,
    val githubInput: String = "",
    val githubSaved: Boolean = false,
    val encryptionWorks: Boolean = true,
    val newPin: String = "",
    val newPinRepeat: String = "",
    val message: UiText? = null,
    val messageIsError: Boolean = false,
    // голос
    val voicesLoaded: Boolean = false,
    val voiceRu: VoiceChoice = VoiceChoice(),
    val voiceBe: VoiceChoice = VoiceChoice(),
    val speechRate: Float = 0.9f,
    val speechPitch: Float = 1.0f,
    /** Язык, на котором сейчас звучит проверочная фраза. */
    val testingVoice: Language? = null,
    val voiceMessage: UiText? = null,
    // проверка моделей
    val probeVision: ProbeUiState = ProbeUiState(),
    val probeChat: ProbeUiState = ProbeUiState(),
    // перечень всех моделей OpenRouter (кнопка «Загрузить все модели»)
    val catalogModels: List<ModelInfo> = emptyList(),
    val catalogLoadedAtMs: Long? = null,
    val catalogLoading: Boolean = false,
    val catalogError: UiText? = null,
    val pickerOpen: Boolean = false,
    val pickerQuery: String = "",
)

/** Настройки родителя (критерий 10). Правки копятся на экране и применяются кнопкой «Сохранить». */
class SettingsViewModel(
    private val settings: SettingsSource,
    private val secrets: SecretsSource,
    private val vault: PinVault,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Синтез речи: список голосов, проверка голоса. null — голосов в этой сборке нет. */
    private val speech: SpeechOutput? = null,
    /** Проверка модели; null — в этой сборке недоступна. */
    private val probe: ModelProbe? = null,
    /** Перечень моделей OpenRouter с диска и из сети; null — в этой сборке недоступен. */
    private val catalog: ModelCatalogSource? = null,
) : ViewModel() {

    private val _state = MutableStateFlow(fromSettings())
    val state: StateFlow<SettingsUiState> = _state

    init {
        // Keystore открывается долго — не на главном потоке
        viewModelScope.launch {
            val (api, github, works) = withContext(io) {
                Triple(secrets.hasApiKey(), secrets.hasGithubToken(), secrets.encryptionWorks)
            }
            _state.update { it.copy(loaded = true, apiKeySaved = api, githubSaved = github, encryptionWorks = works) }
        }
        loadVoices()
        loadCachedCatalog()
    }

    private fun fromSettings(): SettingsUiState {
        val s = settings.settings.value
        return SettingsUiState(
            childName = s.childName,
            homeAddress = s.homeAddress,
            startStop = s.startStop,
            defaultLanguage = s.defaultLanguage,
            serviceTitle = s.serviceTitle,
            visionModel = s.visionModel,
            chatModel = s.chatModel,
            speechRate = s.speechRate,
            speechPitch = s.speechPitch,
            voiceRu = VoiceChoice(selectedId = s.voiceRu),
            voiceBe = VoiceChoice(selectedId = s.voiceBe),
        )
    }

    fun onChildName(value: String) = edit { it.copy(childName = value) }
    fun onHomeAddress(value: String) = edit { it.copy(homeAddress = value) }
    fun onStartStop(value: String) = edit { it.copy(startStop = value) }
    fun onDefaultLanguage(value: Language) = edit { it.copy(defaultLanguage = value) }
    // Правка поля делает прежний итог проверки устаревшим
    fun onVisionModel(value: String) = edit { it.copy(visionModel = value, probeVision = ProbeUiState()) }
    fun onChatModel(value: String) = edit { it.copy(chatModel = value, probeChat = ProbeUiState()) }
    fun onApiKey(value: String) = edit { it.copy(apiKeyInput = value, probeVision = ProbeUiState(), probeChat = ProbeUiState()) }
    fun onGithubToken(value: String) = edit { it.copy(githubInput = value) }
    fun onNewPin(value: String) = edit { it.copy(newPin = value.filter(Char::isDigit).take(ParentPinViewModel.PIN_LENGTH)) }
    fun onNewPinRepeat(value: String) =
        edit { it.copy(newPinRepeat = value.filter(Char::isDigit).take(ParentPinViewModel.PIN_LENGTH)) }

    /** Выбор службы подставляет её модели по умолчанию. */
    fun onService(title: String) {
        val preset = AiPresets.byTitle(title)
        edit {
            it.copy(
                serviceTitle = preset.title,
                visionModel = preset.visionModel,
                chatModel = preset.chatModel,
                probeVision = ProbeUiState(),
                probeChat = ProbeUiState(),
            )
        }
    }

    private fun edit(transform: (SettingsUiState) -> SettingsUiState) {
        _state.update { transform(it).copy(message = null) }
    }

    fun save() {
        val s = _state.value
        if (s.visionModel.isBlank() || s.chatModel.isBlank()) {
            _state.update { it.copy(message = UiText.Res(R.string.settings_models_empty), messageIsError = true) }
            return
        }
        val preset = AiPresets.byTitle(s.serviceTitle)
        viewModelScope.launch {
            withContext(io) {
        settings.update { old ->
            // Адрес и протокол берутся у набора только при смене службы
            val changed = old.serviceTitle != preset.title
            old.copy(
                childName = s.childName.trim().ifBlank { old.childName },
                defaultLanguage = s.defaultLanguage,
                serviceTitle = preset.title,
                baseUrl = if (changed) preset.baseUrl else old.baseUrl,
                protocol = if (changed) preset.protocol else old.protocol,
                visionModel = s.visionModel.trim(),
                chatModel = s.chatModel.trim(),
            )
        }
            }
            val failed = withContext(io) {
                var bad = false
                if (s.apiKeyInput.isNotBlank() && !secrets.saveApiKey(s.apiKeyInput)) bad = true
                if (s.githubInput.isNotBlank() && !secrets.saveGithubToken(s.githubInput)) bad = true
                bad
            }
            val api = withContext(io) { secrets.hasApiKey() }
            val github = withContext(io) { secrets.hasGithubToken() }
            _state.update {
                it.copy(
                    apiKeySaved = api,
                    githubSaved = github,
                    apiKeyInput = if (api) "" else it.apiKeyInput,
                    githubInput = if (github) "" else it.githubInput,
                    message = UiText.Res(if (failed) R.string.settings_secret_failed else R.string.settings_saved),
                    messageIsError = failed,
                )
            }
        }
    }

    fun clearApiKey() = clearSecret { secrets.saveApiKey(null) }

    fun clearGithubToken() = clearSecret { secrets.saveGithubToken(null) }

    private fun clearSecret(action: () -> Unit) {
        viewModelScope.launch {
            val (api, github) = withContext(io) {
                action()
                secrets.hasApiKey() to secrets.hasGithubToken()
            }
            _state.update { it.copy(apiKeySaved = api, githubSaved = github, message = null) }
        }
    }

    fun changePin() {
        val s = _state.value
        val length = ParentPinViewModel.PIN_LENGTH
        when {
            s.newPin.length != length ->
                _state.update { it.copy(message = UiText.Res(R.string.pin_length), messageIsError = true) }
            s.newPin != s.newPinRepeat ->
                _state.update { it.copy(message = UiText.Res(R.string.pin_mismatch_change), messageIsError = true) }
            else -> viewModelScope.launch {
                val stored = withContext(io) { vault.create(s.newPin) }
                withContext(io) { settings.update { it.copy(pinHash = stored) } }
                _state.update {
                    it.copy(newPin = "", newPinRepeat = "", message = UiText.Res(R.string.pin_changed), messageIsError = false)
                }
            }
        }
    }

    // ---- голос (критерии 1, 2): действует сразу, без «Сохранить» ----------

    /** Голоса телефона для обоих языков; зовётся при открытии и после смены. */
    fun loadVoices() {
        val out = speech
        if (out == null) {
            _state.update { it.copy(voicesLoaded = true) }
            return
        }
        viewModelScope.launch {
            val ru = loadVoicesOf(out, Language.RU)
            val be = loadVoicesOf(out, Language.BE)
            _state.update { it.copy(voicesLoaded = true, voiceRu = ru, voiceBe = be) }
        }
    }

    private suspend fun loadVoicesOf(out: SpeechOutput, language: Language): VoiceChoice {
        val list = try {
            out.voices(language)
        } catch (e: Exception) {
            e.rethrowIfCancelled()
            emptyList()
        }
        return choice(out, language, list)
    }

    private fun choice(out: SpeechOutput?, language: Language, list: List<VoiceOption>): VoiceChoice {
        val selected = savedVoice(language)
        val reported = try {
            out?.voiceProblem(language)
        } catch (e: Exception) {
            null
        }
        val problem = when {
            reported != null -> UiText.Raw(reported)
            // Движок о проблеме не сказал, а выбранного голоса в списке нет — всё равно играет голос по умолчанию
            selected != null && list.none { it.id == selected } -> UiText.Res(R.string.voice_missing)
            else -> null
        }
        return VoiceChoice(voices = list, selectedId = selected, problem = problem)
    }

    private fun savedVoice(language: Language): String? = settings.settings.value.let {
        if (language == Language.BE) it.voiceBe else it.voiceRu
    }

    /** Выбор голоса ([id] null — «По умолчанию») сохраняется сразу. */
    fun onVoice(language: Language, id: String?) {
        settings.update { if (language == Language.BE) it.copy(voiceBe = id) else it.copy(voiceRu = id) }
        refreshProblem(language)
    }

    private fun refreshProblem(language: Language) {
        _state.update { s ->
            val old = if (language == Language.BE) s.voiceBe else s.voiceRu
            val fresh = choice(speech, language, old.voices)
            if (language == Language.BE) s.copy(voiceBe = fresh, voiceMessage = null)
            else s.copy(voiceRu = fresh, voiceMessage = null)
        }
    }

    /** Движение ползунка: только состояние экрана, без записи (запись синхронная — на каждый пиксель не годится). */
    fun onSpeechRate(value: Float) {
        _state.update { it.copy(speechRate = value.coerceIn(SPEECH_MIN, SPEECH_MAX)) }
    }

    fun onSpeechPitch(value: Float) {
        _state.update { it.copy(speechPitch = value.coerceIn(SPEECH_MIN, SPEECH_MAX)) }
    }

    /** Ползунок отпущен: темп и высота сохраняются, вне главного потока. */
    fun commitSpeech() {
        val s = _state.value
        viewModelScope.launch {
            withContext(io) { settings.update { it.copy(speechRate = s.speechRate, speechPitch = s.speechPitch) } }
        }
    }

    /** «Проверить голос»: фраза на языке голосом, выбранным сейчас. */
    fun testVoice(language: Language) {
        val out = speech ?: return
        if (_state.value.testingVoice != null) return
        viewModelScope.launch {
            val support = try {
                out.support(language)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                LanguageSupport.UNKNOWN
            }
            if (support == LanguageSupport.NOT_SUPPORTED) {
                _state.update {
                    it.copy(
                        voiceMessage = UiText.Res(
                            if (language == Language.BE) R.string.voice_not_supported_be else R.string.voice_not_supported_ru,
                        ),
                    )
                }
                return@launch
            }
            _state.update { it.copy(testingVoice = language, voiceMessage = null) }
            try {
                out.speak(samplePhrase(language, settings.settings.value.childName), language)
            } catch (e: Exception) {
                e.rethrowIfCancelled()
            } finally {
                _state.update { it.copy(testingVoice = null) }
            }
            // Если выбранный голос не взялся, движок сообщает об этом после попытки
            val fresh = choice(out, language, (if (language == Language.BE) _state.value.voiceBe else _state.value.voiceRu).voices)
            _state.update { if (language == Language.BE) it.copy(voiceBe = fresh) else it.copy(voiceRu = fresh) }
        }
    }

    // ---- проверка модели (критерий 7): по значениям полей, даже несохранённым ----

    fun checkModel(task: AiTask) {
        val s = _state.value
        val current = if (task == AiTask.VISION) s.probeVision else s.probeChat
        if (current.running) return
        val model = (if (task == AiTask.VISION) s.visionModel else s.chatModel).trim()
        if (model.isEmpty()) {
            setProbe(task, ProbeUiState(error = UiText.Res(R.string.probe_no_model)))
            return
        }
        val port = probe
        if (port == null) {
            setProbe(task, ProbeUiState(error = UiText.Res(R.string.error_unknown)))
            return
        }
        setProbe(task, ProbeUiState(running = true))
        val preset = AiPresets.byTitle(s.serviceTitle)
        viewModelScope.launch {
            val typed = s.apiKeyInput.trim()
            val key = typed.ifEmpty { withContext(io) { secrets.apiKey()?.trim().orEmpty() } }
            if (key.isEmpty()) {
                setProbe(task, ProbeUiState(error = UiText.Res(R.string.probe_no_key)))
                return@launch
            }
            val saved = settings.settings.value
            val changed = saved.serviceTitle != preset.title
            val config = AiConfig(
                protocol = if (changed) preset.protocol else saved.protocol,
                baseUrl = if (changed) preset.baseUrl else saved.baseUrl,
                apiKey = key,
                model = model,
            )
            try {
                val result = withContext(io) { port.probe(config) }
                setProbe(task, ProbeUiState(result = result))
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                setProbe(task, ProbeUiState(error = e.toUiText()))
            }
        }
    }

    private fun setProbe(task: AiTask, value: ProbeUiState) {
        _state.update { if (task == AiTask.VISION) it.copy(probeVision = value) else it.copy(probeChat = value) }
    }

    // ---- перечень всех моделей (критерий 1): копия на диске, сеть — по кнопке ----

    private fun loadCachedCatalog() {
        val source = catalog ?: return
        viewModelScope.launch {
            val cached = try {
                source.cached()
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                null
            }
            if (cached != null) _state.update { if (it.catalogModels.isEmpty()) it.withCatalog(cached) else it }
        }
    }

    private fun SettingsUiState.withCatalog(c: CatalogSnapshot) =
        copy(catalogModels = c.models, catalogLoadedAtMs = c.loadedAtMs, catalogLoading = false, catalogError = null)

    /** «Загрузить все модели»: открывает перечень; загруженный раньше берётся с диска, без сети. */
    fun openCatalog() {
        _state.update { it.copy(pickerOpen = true, pickerQuery = "") }
        if (_state.value.catalogModels.isEmpty()) loadCatalog(force = false)
    }

    fun closeCatalog() = _state.update { it.copy(pickerOpen = false) }

    fun onPickerQuery(value: String) = _state.update { it.copy(pickerQuery = value) }

    /** «Обновить перечень» — всегда из сети. */
    fun refreshCatalog() = loadCatalog(force = true)

    private fun loadCatalog(force: Boolean) {
        val source = catalog
        if (source == null) {
            _state.update { it.copy(catalogError = UiText.Res(R.string.error_unknown)) }
            return
        }
        if (_state.value.catalogLoading) return
        _state.update { it.copy(catalogLoading = true, catalogError = null) }
        viewModelScope.launch {
            try {
                val snapshot = withContext(io) { source.load(force) }
                _state.update { it.withCatalog(snapshot) }
            } catch (e: Exception) {
                e.rethrowIfCancelled()
                // Прежний перечень, если он был, остаётся на экране
                _state.update { it.copy(catalogLoading = false, catalogError = e.toUiText()) }
            }
        }
    }

    /** Выбор модели из перечня для фото страниц ([AiTask.VISION]) или беседы ([AiTask.CHAT]). Сохраняется кнопкой «Сохранить». */
    fun pickModel(task: AiTask, id: String) {
        if (task == AiTask.VISION) onVisionModel(id) else onChatModel(id)
    }

    companion object {
        const val SPEECH_MIN = 0.5f
        const val SPEECH_MAX = 1.5f

        /** Проверочная фраза — произносится голосом, поэтому не в strings.xml. */
        fun samplePhrase(language: Language, name: String): String =
            if (language == Language.BE) "Прывітанне, $name! Давай пачытаем." else "Привет, $name! Давай почитаем."
    }
}
