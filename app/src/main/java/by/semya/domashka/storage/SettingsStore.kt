package by.semya.domashka.storage

import android.content.Context
import android.content.SharedPreferences
import by.semya.domashka.core.Language
import by.semya.domashka.core.ai.AiProtocol
import by.semya.domashka.core.ai.AiConfig
import by.semya.domashka.core.ai.AiTask
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.core.speech.VoicePlan
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Настройки родителя (критерий 10). Несекретное — в обычных SharedPreferences
 * `domashka` (ключи — имена полей Settings, ФОРМАТ переживает обновления);
 * ключ службы и токен GitHub — в [secure]. Ключ службы сюда не попадает.
 *
 * ПИН: поле `pinHash` хранит строку «соль:хэш» — её пишет и проверяет UI (PinVault).
 */
class SettingsStore(context: Context, val secure: SecureStore) {
    private val app = context.applicationContext
    private val prefs: SharedPreferences = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<Settings> = _settings

    @Synchronized
    fun update(transform: (Settings) -> Settings) {
        val next = transform(_settings.value)
        // commit(), а не apply(): процесс могут убить сразу после «Сохранить»
        write(next)
        _settings.value = next
    }

    private fun read(): Settings {
        val d = Settings()
        return Settings(
            childName = prefs.getString("childName", null)?.takeIf { it.isNotBlank() } ?: d.childName,
            defaultLanguage = Language.from(prefs.getString("defaultLanguage", null) ?: d.defaultLanguage.name),
            serviceTitle = prefs.getString("serviceTitle", null) ?: d.serviceTitle,
            protocol = prefs.getString("protocol", null)
                ?.let { name -> AiProtocol.entries.firstOrNull { it.name == name } } ?: d.protocol,
            baseUrl = prefs.getString("baseUrl", null) ?: d.baseUrl,
            visionModel = prefs.getString("visionModel", null) ?: d.visionModel,
            chatModel = prefs.getString("chatModel", null) ?: d.chatModel,
            pinHash = prefs.getString("pinHash", null),
            voiceRu = prefs.getString("voiceRu", null)?.takeIf { it.isNotBlank() },
            voiceBe = prefs.getString("voiceBe", null)?.takeIf { it.isNotBlank() },
            speechRate = readFloat("speechRate", d.speechRate),
            speechPitch = readFloat("speechPitch", d.speechPitch),
            homeAddress = prefs.getString("homeAddress", null) ?: d.homeAddress,
            startStop = prefs.getString("startStop", null) ?: d.startStop,
            preferredBuses = prefs.getString("preferredBuses", null) ?: d.preferredBuses,
            readingNormH1 = prefs.getString("readingNormH1", null) ?: d.readingNormH1,
            mestoPaused = prefs.getBoolean("mestoPaused", d.mestoPaused),
            qwenModel = prefs.getString("qwenModel", null) ?: d.qwenModel,
            qwenThinking = prefs.getString("qwenThinking", null) ?: d.qwenThinking,
            qwenSearch = if (prefs.contains("qwenSearch")) prefs.getBoolean("qwenSearch", false) else null,
            chatMain = prefs.getString("chatMain", null) ?: d.chatMain,
            chatFallback = prefs.getBoolean("chatFallback", d.chatFallback),
            deepseekThink = prefs.getBoolean("deepseekThink", d.deepseekThink),
            deepseekSearch = prefs.getBoolean("deepseekSearch", d.deepseekSearch),
            lightView = if (prefs.contains("lightView")) prefs.getBoolean("lightView", false) else null,
            readingNormH2 = prefs.getString("readingNormH2", null) ?: d.readingNormH2,
            mestoRole = prefs.getString("mestoRole", null) ?: d.mestoRole,
            mestoRepo = prefs.getString("mestoRepo", null)?.takeIf { it.isNotBlank() } ?: d.mestoRepo,
            mestoChild = prefs.getString("mestoChild", null) ?: d.mestoChild,
            homePoint = prefs.getString("homePoint", null) ?: d.homePoint,
            afterLessonsMin = prefs.getInt("afterLessonsMin", d.afterLessonsMin),
        )
    }

    private fun write(s: Settings) {
        prefs.edit()
            .putString("childName", s.childName)
            .putString("defaultLanguage", s.defaultLanguage.name)
            .putString("serviceTitle", s.serviceTitle)
            .putString("protocol", s.protocol.name)
            .putString("baseUrl", s.baseUrl)
            .putString("visionModel", s.visionModel)
            .putString("chatModel", s.chatModel)
            .apply { if (s.voiceRu.isNullOrBlank()) remove("voiceRu") else putString("voiceRu", s.voiceRu) }
            .apply { if (s.voiceBe.isNullOrBlank()) remove("voiceBe") else putString("voiceBe", s.voiceBe) }
            .putFloat("speechRate", VoicePlan.rate(s.speechRate))
            .putFloat("speechPitch", VoicePlan.pitch(s.speechPitch))
            .putString("homeAddress", s.homeAddress)
            .putString("startStop", s.startStop)
            .putString("preferredBuses", s.preferredBuses)
            .putString("readingNormH1", s.readingNormH1)
            .putBoolean("mestoPaused", s.mestoPaused)
            .putString("qwenModel", s.qwenModel)
            .putString("qwenThinking", s.qwenThinking)
            .apply { val q = s.qwenSearch; if (q == null) remove("qwenSearch") else putBoolean("qwenSearch", q) }
            .putString("chatMain", s.chatMain)
            .putBoolean("chatFallback", s.chatFallback)
            .putBoolean("deepseekThink", s.deepseekThink)
            .putBoolean("deepseekSearch", s.deepseekSearch)
            .apply { val l = s.lightView; if (l == null) remove("lightView") else putBoolean("lightView", l) }
            .putString("readingNormH2", s.readingNormH2)
            .putString("mestoRole", s.mestoRole)
            .putString("mestoRepo", s.mestoRepo)
            .putString("mestoChild", s.mestoChild)
            .putString("homePoint", s.homePoint)
            .putInt("afterLessonsMin", s.afterLessonsMin)
            .apply { if (s.pinHash == null) remove("pinHash") else putString("pinHash", s.pinHash) }
            .commit()
    }

    /** Дробное значение; чужой тип или значение вне границ — по умолчанию (не падаем на повреждённом файле). */
    private fun readFloat(key: String, default: Float): Float {
        val value = try {
            prefs.getFloat(key, default)
        } catch (e: ClassCastException) {
            default
        }
        return if (value.isNaN() || value < 0.5f || value > 2.0f) default else value
    }

    /**
     * Конфигурация запроса к модели; null — ключ не задан. Разговорные операции (беседа, отзыв, вопросы,
     * проверка ответа) и распознавание фото — Qwen через сайт, без ключа (указание пользователя 29.10.2026: «всё на
     * Квин»). Служба с ключом в настройках остаётся, но не используется.
     */
    @Suppress("UNUSED_PARAMETER")
    fun aiConfig(task: AiTask): AiConfig? =
        AiConfig(by.semya.domashka.core.ai.AiProtocol.QWEN_WEB, "qwen-web://", "qwen", "qwen")

    private companion object {
        const val PREFS = "domashka"
    }
}
