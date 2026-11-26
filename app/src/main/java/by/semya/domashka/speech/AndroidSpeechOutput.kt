package by.semya.domashka.speech

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.settings.Settings
import by.semya.domashka.core.speech.VoicePlan
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Синтез речи — системный TextToSpeech, язык задаётся на каждую фразу.
 *
 * Контракт на неподдерживаемом языке (нет голоса, нет движка): [speak] НЕ
 * бросает и не говорит чужим голосом — возвращается сразу, в журнал пишется
 * причина. Сообщить об этом ребёнку/родителю обязан экран: он спрашивает
 * [support] до озвучки (как сказано в SpeechInput.kt) и показывает текст без
 * звука с пояснением.
 *
 * Темп, высота и голос берутся из настроек ([settings]) перед КАЖДОЙ фразой:
 * выбор в «Настройках» действует сразу. Голос — отдельно для русского и
 * белорусского. Если выбранного голоса нет (удалён, не скачан, сетевой без
 * сети) — звучит голос по умолчанию, а причина доступна в [voiceProblem].
 * Отбор и тексты — core/speech/VoicePlan (проверены на JVM); на телефоне
 * проверяется только звук.
 */
class AndroidSpeechOutput(
    private val context: Context,
    private val settings: () -> Settings = { Settings() },
) : SpeechOutput {
    private val app = context.applicationContext

    private val initLock = Mutex()
    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var lastInitFailureAt = 0L // 0 — не падал
    @Volatile private var released = false

    /** utteranceId → продолжение (код ошибки движка, 0 — речь прошла); срабатывает ровно один раз. */
    private val waiting = ConcurrentHashMap<String, CancellableContinuation<Int>>()

    /** Голоса движка; пересчитываются при открытии списка в настройках. */
    @Volatile private var voiceCache: List<VoicePlan.EngineVoice>? = null

    /** Когда сетевой голос последний раз не сработал из-за сети; 0 — не падал. */
    @Volatile private var networkFailedAt = 0L

    /** Почему выбранный голос не применён, по языкам. */
    private val problems = ConcurrentHashMap<Language, String>()

    override suspend fun support(language: Language): LanguageSupport {
        val engine = engine() ?: return LanguageSupport.NOT_SUPPORTED
        return supportOf(engine, language)
    }

    override suspend fun speak(text: String, language: Language) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val engine = engine()
        if (engine == null) {
            Log.w(TAG, "Движок синтеза недоступен — фраза не озвучена")
            return
        }
        if (supportOf(engine, language) == LanguageSupport.NOT_SUPPORTED) {
            Log.w(TAG, "Нет голоса для ${language.tag} — фраза не озвучена")
            return
        }
        val usesNetworkVoice = applyVoiceSettings(engine, language)

        val limit = (runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(4000) - 100)
            .coerceAtLeast(500)
        var first = true
        var networkFallbackDone = false
        for (piece in split(clean, limit)) {
            while (true) {
                val result = withTimeoutOrNull(15_000L + piece.length * 150L) {
                    speakPiece(engine, piece, flush = first)
                }
                if (result == null) {
                    Log.w(TAG, "Движок не договорил в срок — прерываю")
                    runCatching { engine.stop() }
                    return
                }
                if (usesNetworkVoice && !networkFallbackDone && result in NETWORK_ERRORS) {
                    // Сетевой голос без сети: говорим локальным и запоминаем причину для настроек
                    networkFallbackDone = true
                    networkFailedAt = System.currentTimeMillis()
                    problems[language] = VoicePlan.NO_NETWORK
                    useLocalVoice(engine, language)
                    continue
                }
                if (usesNetworkVoice && !networkFallbackDone && result == 0) {
                    // Сетевой голос заговорил — сеть есть, прежняя причина снимается
                    networkFailedAt = 0L
                    if (problems[language] == VoicePlan.NO_NETWORK) problems.remove(language)
                }
                break
            }
            first = false
        }
    }

    override suspend fun voices(language: Language): List<VoiceOption> {
        val engine = engine() ?: return emptyList()
        val all = loadVoices(engine, refresh = true)
        val code = codeOf(language)
        // Проблема выбранного голоса видна в настройках сразу, до первой фразы
        val problem = (VoicePlan.resolve(selectedVoice(language), all, code) as? VoicePlan.Resolution.Default)?.problem
        if (problem != null) problems[language] = problem
        else if (problems[language] != VoicePlan.NO_NETWORK) problems.remove(language)
        return VoicePlan.choices(all, code).map { VoiceOption(it.id, it.title, it.needsNetwork) }
    }

    override fun voiceProblem(language: Language): String? = problems[language]

    override fun stop() {
        runCatching { tts?.stop() }
        resumeAll()
    }

    override fun release() {
        released = true
        voiceCache = null
        val engine = tts
        tts = null
        runCatching { engine?.stop() }
        runCatching { engine?.shutdown() }
        resumeAll()
    }

    // ---- внутреннее ----

    private fun codeOf(language: Language): String = language.tag.substringBefore('-')

    private fun selectedVoice(language: Language): String? =
        settings().let { if (language == Language.BE) it.voiceBe else it.voiceRu }

    private fun loadVoices(engine: TextToSpeech, refresh: Boolean = false): List<VoicePlan.EngineVoice> {
        if (!refresh) voiceCache?.let { return it }
        val list = runCatching {
            engine.voices.orEmpty().map { v ->
                VoicePlan.EngineVoice(
                    name = v.name,
                    language = v.locale.language,
                    networkRequired = v.isNetworkConnectionRequired,
                    features = v.features.orEmpty().toSet(),
                    quality = v.quality,
                )
            }
        }.onFailure { Log.w(TAG, "Список голосов не прочитан", it) }.getOrDefault(emptyList())
        voiceCache = list
        return list
    }

    /**
     * Язык, темп, высота и выбранный голос — движку перед фразой. setLanguage
     * сбрасывает голос на «по умолчанию», поэтому он всегда первым.
     * @return true, если применён голос, которому нужен интернет.
     */
    private fun applyVoiceSettings(engine: TextToSpeech, language: Language): Boolean {
        val s = settings()
        runCatching { engine.setLanguage(Locale.forLanguageTag(language.tag)) }
        runCatching { engine.setSpeechRate(VoicePlan.rate(s.speechRate)) }
        runCatching { engine.setPitch(VoicePlan.pitch(s.speechPitch)) }

        val all = loadVoices(engine)
        return when (val r = VoicePlan.resolve(selectedVoice(language), all, codeOf(language))) {
            is VoicePlan.Resolution.Default -> {
                val p = r.problem
                if (p != null) problems[language] = p else problems.remove(language)
                false
            }
            is VoicePlan.Resolution.Use -> {
                val wantsNetwork = all.firstOrNull { it.name == r.name }?.networkRequired == true
                if (wantsNetwork && networkFailedAt != 0L && System.currentTimeMillis() - networkFailedAt < LOCAL_AFTER_NETWORK_FAILURE_MS) {
                    // Недавно сети не было: сразу локальный голос, не ждём ошибку на каждой фразе
                    problems[language] = VoicePlan.NO_NETWORK
                    useLocalVoice(engine, language)
                    return false
                }
                val voice = runCatching { engine.voices.orEmpty().firstOrNull { it.name == r.name } }.getOrNull()
                val result = voice?.let { runCatching { engine.setVoice(it) }.getOrDefault(TextToSpeech.ERROR) }
                val actual = runCatching { engine.voice }.getOrNull()
                val problem = if (voice == null || result == null) VoicePlan.MISSING else VoicePlan.verify(
                    requested = r.name,
                    result = result,
                    actual = actual?.name,
                    actualNotInstalled = actual?.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED),
                )
                if (problem != null) {
                    Log.w(TAG, "Голос ${r.name} не применён")
                    problems[language] = problem
                    runCatching { engine.setLanguage(Locale.forLanguageTag(language.tag)) }
                    false
                } else {
                    // Прежняя причина «нет сети» снимается только удачной фразой с этим голосом
                    if (problems[language] != VoicePlan.NO_NETWORK) problems.remove(language)
                    all.firstOrNull { it.name == r.name }?.networkRequired == true
                }
            }
        }
    }

    /** Локальный (не сетевой) голос языка вместо сетевого; нет такого — голос по умолчанию для языка. */
    private fun useLocalVoice(engine: TextToSpeech, language: Language) {
        val all = loadVoices(engine)
        val local = VoicePlan.selectable(all, codeOf(language)).firstOrNull { !it.networkRequired }
        val voice = local?.let { l -> runCatching { engine.voices.orEmpty().firstOrNull { it.name == l.name } }.getOrNull() }
        if (voice != null) runCatching { engine.setVoice(voice) }
        else runCatching { engine.setLanguage(Locale.forLanguageTag(language.tag)) }
    }

    private fun supportOf(engine: TextToSpeech, language: Language): LanguageSupport {
        val result = runCatching { engine.isLanguageAvailable(Locale.forLanguageTag(language.tag)) }
            .getOrDefault(TextToSpeech.ERROR)
        return when (result) {
            TextToSpeech.LANG_AVAILABLE,
            TextToSpeech.LANG_COUNTRY_AVAILABLE,
            TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE -> LanguageSupport.SUPPORTED

            TextToSpeech.LANG_MISSING_DATA, TextToSpeech.LANG_NOT_SUPPORTED -> LanguageSupport.NOT_SUPPORTED
            else -> LanguageSupport.UNKNOWN
        }
    }

    /** Один кусок текста; возвращается по окончании, ошибке или обрыве речи. */
    private suspend fun speakPiece(engine: TextToSpeech, piece: String, flush: Boolean): Int =
        suspendCancellableCoroutine { cont ->
            val id = UUID.randomUUID().toString()
            waiting[id] = cont
            cont.invokeOnCancellation {
                waiting.remove(id)
                runCatching { engine.stop() }
            }
            val mode = if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val code = runCatching { engine.speak(piece, mode, null, id) }.getOrDefault(TextToSpeech.ERROR)
            if (code != TextToSpeech.SUCCESS) {
                waiting.remove(id)
                Log.w(TAG, "speak() отказал, код $code")
                if (cont.isActive) cont.resume(0)
            }
        }

    private fun finish(utteranceId: String?, errorCode: Int = 0) {
        val cont = waiting.remove(utteranceId ?: return) ?: return
        if (cont.isActive) cont.resume(errorCode)
    }

    private fun resumeAll() {
        waiting.keys.toList().forEach(::finish)
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) = Unit
        override fun onDone(utteranceId: String?) = finish(utteranceId)
        override fun onStop(utteranceId: String?, interrupted: Boolean) = finish(utteranceId)
        override fun onError(utteranceId: String?, errorCode: Int) {
            Log.w(TAG, "Ошибка синтеза, код $errorCode")
            finish(utteranceId, errorCode)
        }

        @Deprecated("Требуется базовым классом")
        override fun onError(utteranceId: String?) = finish(utteranceId)
    }

    /** Неудача инициализации не навсегда: следующая попытка — не раньше чем через 30 с. */
    private fun initRecentlyFailed(): Boolean =
        lastInitFailureAt != 0L && System.currentTimeMillis() - lastInitFailureAt < RETRY_INIT_AFTER_MS

    /** Движок, дождавшись готовности; null — не запустился (нет службы синтеза). */
    private suspend fun engine(): TextToSpeech? {
        tts?.let { return it }
        if (released || initRecentlyFailed()) return null
        return initLock.withLock {
            tts?.let { return@withLock it }
            if (released || initRecentlyFailed()) return@withLock null
            val ready = withTimeoutOrNull(INIT_TIMEOUT_MS) { create() }
            if (ready == null) {
                lastInitFailureAt = System.currentTimeMillis()
                Log.w(TAG, "Движок синтеза не запустился")
            }
            ready
        }
    }

    private suspend fun create(): TextToSpeech? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            var holder: TextToSpeech? = null
            holder = TextToSpeech(app) { status ->
                val engine = holder
                if (status == TextToSpeech.SUCCESS && engine != null && !released) {
                    engine.setOnUtteranceProgressListener(progress)
                    tts = engine
                    if (cont.isActive) cont.resume(engine)
                } else {
                    runCatching { engine?.shutdown() }
                    if (cont.isActive) cont.resume(null)
                }
            }
            cont.invokeOnCancellation { runCatching { holder?.shutdown() } }
        }
    }

    /** Режем длинный текст по предложениям: движок принимает ограниченную длину. */
    private fun split(text: String, limit: Int): List<String> {
        if (text.length <= limit) return listOf(text)
        val parts = ArrayList<String>()
        val current = StringBuilder()
        for (sentence in text.split(Regex("(?<=[.!?…])\\s+"))) {
            if (current.isNotEmpty() && current.length + sentence.length + 1 > limit) {
                parts.add(current.toString())
                current.clear()
            }
            if (sentence.length > limit) {
                sentence.chunked(limit).forEach { parts.add(it) }
            } else {
                if (current.isNotEmpty()) current.append(' ')
                current.append(sentence)
            }
        }
        if (current.isNotEmpty()) parts.add(current.toString())
        return parts
    }

    private companion object {
        const val TAG = "DomashkaSpeechOut"
        const val LOCAL_AFTER_NETWORK_FAILURE_MS = 60_000L
        val NETWORK_ERRORS = setOf(TextToSpeech.ERROR_NETWORK, TextToSpeech.ERROR_NETWORK_TIMEOUT)
        const val INIT_TIMEOUT_MS = 8_000L
        const val RETRY_INIT_AFTER_MS = 30_000L
    }
}
