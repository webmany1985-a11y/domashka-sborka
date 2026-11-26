package by.semya.domashka.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.annotation.RequiresApi
import by.semya.domashka.core.Language
import by.semya.domashka.core.LanguageSupport
import by.semya.domashka.core.reading.ListeningAction
import by.semya.domashka.core.reading.ListeningPolicy
import by.semya.domashka.core.reading.RecognizerStop
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Системный SpeechRecognizer с перезапуском после паузы (критерий 2) и
 * понятными ошибками (критерии 11, 14). Решения «перезапустить / закончить /
 * сообщить» принимает [ListeningPolicy] (чистая логика, тесты в :core); здесь —
 * только Android.
 *
 * Потоки: SpeechRecognizer создаётся, вызывается и уничтожается на главном
 * потоке (требование Android), поэтому всё, что приходит снаружи, уходит через
 * [main]. События — [events]; кто не подписан в момент события, его не увидит.
 *
 * События:
 * - Listening — один раз за start(), при первом открытии микрофона;
 * - Partial / Chunk — как в контракте SpeechInput; Chunk — на каждый сеанс с речью;
 * - обычное окончание (stop(), одиночная фраза) — Stopped;
 * - долгая тишина в чтении — Failed(сообщение), затем Stopped: накопленные
 *   Chunk при этом целы, экран решает, показать ли сообщение;
 * - любая другая причина (нет сети, нет микрофона, язык) — только Failed.
 */
class AndroidSpeechInput(private val context: Context) : SpeechInput {
    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    private val _events = MutableSharedFlow<SpeechEvent>(extraBufferCapacity = 64)
    override val events: Flow<SpeechEvent> = _events

    // ---- состояние сеанса: только с главного потока ----
    private var recognizer: SpeechRecognizer? = null
    private var session = 0 // номер start(): колбэки старого распознавателя игнорируются
    private var language = Language.RU
    private var continuous = false
    private var stoppedByUser = false
    private var silentRestarts = 0
    private var faults = 0 // сбои распознавателя подряд (BUSY/CLIENT)
    private var listeningAnnounced = false
    private var active = false

    override suspend fun support(language: Language): LanguageSupport {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return LanguageSupport.UNKNOWN
        return withTimeoutOrNull(SUPPORT_TIMEOUT_MS) { checkSupport33(language) } ?: LanguageSupport.UNKNOWN
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private suspend fun checkSupport33(language: Language): LanguageSupport =
        suspendCancellableCoroutine { cont ->
            main.post {
                if (!SpeechRecognizer.isRecognitionAvailable(app)) {
                    if (cont.isActive) cont.resume(LanguageSupport.NOT_SUPPORTED)
                    return@post
                }
                val checker = runCatching { SpeechRecognizer.createSpeechRecognizer(app) }.getOrNull()
                if (checker == null) {
                    if (cont.isActive) cont.resume(LanguageSupport.UNKNOWN)
                    return@post
                }
                fun finish(result: LanguageSupport) {
                    runCatching { checker.destroy() }
                    if (cont.isActive) cont.resume(result)
                }
                cont.invokeOnCancellation { main.post { runCatching { checker.destroy() } } }
                runCatching {
                    checker.checkRecognitionSupport(
                        recognizerIntent(language),
                        app.mainExecutor,
                        object : RecognitionSupportCallback {
                            override fun onSupportResult(recognitionSupport: RecognitionSupport) {
                                finish(supportFrom(recognitionSupport, language))
                            }

                            override fun onError(error: Int) = finish(LanguageSupport.UNKNOWN)
                        },
                    )
                }.onFailure { finish(LanguageSupport.UNKNOWN) }
            }
        }

    private val _level = kotlinx.coroutines.flow.MutableStateFlow(0f)
    override val level: kotlinx.coroutines.flow.StateFlow<Float> = _level

    override fun start(language: Language, continuous: Boolean) {
        main.post {
            main.removeCallbacks(stopTask)
            main.removeCallbacks(restartTask)
            destroyRecognizer()
            session++
            this.language = language
            this.continuous = continuous
            stoppedByUser = false
            silentRestarts = 0
            faults = 0
            listeningAnnounced = false
            active = true
            if (!SpeechRecognizer.isRecognitionAvailable(app)) {
                fail("На телефоне нет службы распознавания речи")
                return@post
            }
            val created = runCatching { SpeechRecognizer.createSpeechRecognizer(app) }.getOrNull()
            if (created == null) {
                fail("Не удалось запустить распознавание речи")
                return@post
            }
            recognizer = created
            created.setRecognitionListener(Listener(session))
            listen()
        }
    }

    override fun stop() {
        main.post {
            if (!active) {
                _events.tryEmit(SpeechEvent.Stopped)
                return@post
            }
            stoppedByUser = true
            val mySession = session
            main.removeCallbacks(stopTask)
            stopSession = mySession
            // stopListening() отдаст то, что успело распознаться, через onResults/onError.
            // Если служба промолчала — не зависаем, а заканчиваем сами.
            runCatching { recognizer?.stopListening() }
            main.postDelayed(stopTask, STOP_GRACE_MS)
        }
    }

    override fun release() {
        main.post {
            session++
            main.removeCallbacks(stopTask)
            main.removeCallbacks(restartTask)
            destroyRecognizer()
            // Слушали — скажем, что закончили; чужие отложенные действия не трогаем
            if (active) finishNormally()
        }
    }

    /** Свои отложенные действия — чтобы снимать только их. */
    private var stopSession = 0
    private val stopTask = Runnable {
        if (active && session == stopSession) {
            Log.w(TAG, "Распознаватель не ответил на stop() — закрываю сам")
            finishNormally()
        }
    }
    private var restartSession = 0
    private var restartRecreate = false
    private val restartTask = Runnable {
        if (!active || session != restartSession) return@Runnable
        // «Я дочитал» нажато в паузе между сеансами — заново не слушаем
        if (stoppedByUser) {
            finishNormally()
            return@Runnable
        }
        if (restartRecreate) {
            destroyRecognizer()
            val created = runCatching { SpeechRecognizer.createSpeechRecognizer(app) }.getOrNull()
            if (created == null) {
                fail("Не удалось запустить распознавание речи")
                return@Runnable
            }
            recognizer = created
            created.setRecognitionListener(Listener(session))
        }
        listen()
    }

    // ---- внутреннее: главный поток ----

    private fun listen() {
        val r = recognizer ?: return
        muteBeep()
        runCatching { r.startListening(recognizerIntent(language)) }
            .onFailure { unmuteBeep(); fail("Не удалось включить распознавание речи") }
    }

    /**
     * Сигнал «слушаю» распознавателя Google (сборка 39): звучит при каждом включении, а в непрерывном чтении — после
     * каждой паузы. В JARVIS его нет — там свой распознаватель (Vosk). Здесь звук глушится на мгновение включения
     * и возвращается через [BEEP_MUTE_MS]; приглушённые потоки запоминаются, чтобы вернуть ровно их.
     */
    private val audio by lazy { app.getSystemService(android.media.AudioManager::class.java) }
    private val muted = HashSet<Int>()
    private val unmuteTask = Runnable { unmuteBeep() }

    private fun muteBeep() {
        main.removeCallbacks(unmuteTask)
        val am = audio ?: return
        for (stream in BEEP_STREAMS) {
            if (stream in muted) continue
            val ok = runCatching {
                if (am.isStreamMute(stream)) false
                else { am.adjustStreamVolume(stream, android.media.AudioManager.ADJUST_MUTE, 0); true }
            }.getOrDefault(false)
            if (ok) muted += stream
        }
        main.postDelayed(unmuteTask, BEEP_MUTE_MS)
    }

    private fun unmuteBeep() {
        main.removeCallbacks(unmuteTask)
        val am = audio ?: return
        for (stream in muted) runCatching { am.adjustStreamVolume(stream, android.media.AudioManager.ADJUST_UNMUTE, 0) }
        muted.clear()
    }

    private fun recognizerIntent(language: Language): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language.tag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language.tag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
            // Ребёнок читает с паузами. Сервис вправе эти значения игнорировать
            // (документация RecognizerIntent) — тогда выручает перезапуск ниже.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 6_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 5_000L)
        }

    private inner class Listener(private val mySession: Int) : RecognitionListener {
        private fun current() = active && mySession == session

        override fun onReadyForSpeech(params: Bundle?) {
            if (!current() || listeningAnnounced) return
            listeningAnnounced = true
            _events.tryEmit(SpeechEvent.Listening)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!current()) return
            firstResult(partialResults)?.let { _events.tryEmit(SpeechEvent.Partial(it)) }
        }

        override fun onResults(results: Bundle?) {
            if (!current()) return
            val text = firstResult(results).orEmpty()
            if (text.isNotBlank()) _events.tryEmit(SpeechEvent.Chunk(text))
            handle(RecognizerStop.Results(text), speech = text.isNotBlank())
        }

        override fun onError(error: Int) {
            if (!current()) return
            handle(RecognizerStop.Error(error), speech = false)
        }

        override fun onBeginningOfSpeech() = Unit
        // rmsdB у распознавателя Google — примерно от −2 (тишина) до 10 (громко)
        override fun onRmsChanged(rmsdB: Float) { if (current()) _level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun handle(stop: RecognizerStop, speech: Boolean) {
        // Одиночная фраза: после первого сеанса дальше не слушаем
        val finishing = stoppedByUser || !continuous
        val action = ListeningPolicy.onStop(stop, finishing, silentRestarts, faults)
        if (action != ListeningAction.Recreate) faults = 0
        if (speech) silentRestarts = 0
        when (action) {
            ListeningAction.Restart -> {
                if (!speech) silentRestarts++
                scheduleRestart(recreate = false, delayMs = RESTART_DELAY_MS)
            }

            ListeningAction.Recreate -> {
                faults++
                scheduleRestart(recreate = true, delayMs = RECREATE_DELAY_MS)
            }

            is ListeningAction.Finish -> {
                action.message?.let { _events.tryEmit(SpeechEvent.Failed(it)) }
                finishNormally()
            }

            is ListeningAction.Fail -> fail(action.message)
        }
    }

    private fun scheduleRestart(recreate: Boolean, delayMs: Long) {
        main.removeCallbacks(restartTask)
        restartSession = session
        restartRecreate = recreate
        main.postDelayed(restartTask, delayMs)
    }

    private fun finishNormally() {
        active = false
        main.removeCallbacks(stopTask)
        main.removeCallbacks(restartTask)
        destroyRecognizer()
        _events.tryEmit(SpeechEvent.Stopped)
    }

    private fun fail(message: String) {
        active = false
        main.removeCallbacks(stopTask)
        main.removeCallbacks(restartTask)
        destroyRecognizer()
        _events.tryEmit(SpeechEvent.Failed(message))
    }

    private fun destroyRecognizer() {
        _level.value = 0f
        unmuteBeep()
        val r = recognizer ?: return
        recognizer = null
        runCatching { r.setRecognitionListener(null) }
        runCatching { r.cancel() }
        runCatching { r.destroy() }
    }

    private fun firstResult(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun supportFrom(support: RecognitionSupport, language: Language): LanguageSupport {
        val available = support.onlineLanguages + support.installedOnDeviceLanguages
        val known = available + support.supportedOnDeviceLanguages + support.pendingOnDeviceLanguages
        return when {
            available.any { sameLanguage(it, language) } -> LanguageSupport.SUPPORTED
            known.isEmpty() -> LanguageSupport.UNKNOWN // служба ничего не сообщила
            known.any { sameLanguage(it, language) } -> LanguageSupport.SUPPORTED // голос догрузится
            else -> LanguageSupport.NOT_SUPPORTED
        }
    }

    /** «be-BY», «be_BY» и просто «be» — один язык. */
    private fun sameLanguage(tag: String, language: Language): Boolean {
        val a = tag.replace('_', '-').lowercase()
        val b = language.tag.lowercase()
        return a == b || a.substringBefore('-') == b.substringBefore('-')
    }

    private companion object {
        const val TAG = "DomashkaSpeechIn"
        const val RESTART_DELAY_MS = 150L
        const val BEEP_MUTE_MS = 700L
        val BEEP_STREAMS = intArrayOf(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.STREAM_SYSTEM)
        const val RECREATE_DELAY_MS = 800L
        const val STOP_GRACE_MS = 3_000L
        const val SUPPORT_TIMEOUT_MS = 3_000L
    }
}
