package by.semya.domashka.core.reading

/**
 * Решение, что делать, когда системный распознаватель остановился
 * (критерий 2: длинное чтение с паузами не обрывается на первой паузе).
 *
 * SpeechRecognizer сам завершает сеанс после паузы в речи; обёртка в
 * :app (speech) спрашивает здесь, перезапустить ли его. Чистая логика —
 * проверяется на JVM.
 */
sealed interface RecognizerStop {
    /** Сеанс закончился итоговым текстом (onResults). */
    data class Results(val text: String) : RecognizerStop

    /** onError с кодом SpeechRecognizer.ERROR_*. */
    data class Error(val code: Int) : RecognizerStop
}

sealed interface ListeningAction {
    data object Restart : ListeningAction

    /**
     * Закончить слушание. [message] — если закончили не по просьбе ребёнка
     * (долгая тишина), его надо показать; null — обычное завершение.
     */
    data class Finish(val message: String? = null) : ListeningAction

    /**
     * Распознаватель сбоит сам (занят, клиентская ошибка): пересоздать его
     * после паузы. Не пауза в речи — в счётчик тишины не идёт.
     */
    data object Recreate : ListeningAction

    /** Остановиться и показать [message] (нет разрешения, нет службы и т. п.). */
    data class Fail(val message: String) : ListeningAction
}

object ListeningPolicy {
    /** Столько пустых сеансов подряд — и ребёнок, видимо, ушёл. */
    const val MAX_SILENT_RESTARTS = 4

    // Значения SpeechRecognizer.ERROR_* (android.jar, API 35). Продублированы,
    // потому что :core не знает Android; значения не меняются между версиями.
    const val ERROR_NETWORK_TIMEOUT = 1
    const val ERROR_NETWORK = 2
    const val ERROR_AUDIO = 3
    const val ERROR_SERVER = 4
    const val ERROR_CLIENT = 5
    const val ERROR_SPEECH_TIMEOUT = 6
    const val ERROR_NO_MATCH = 7
    const val ERROR_RECOGNIZER_BUSY = 8
    const val ERROR_INSUFFICIENT_PERMISSIONS = 9
    const val ERROR_TOO_MANY_REQUESTS = 10 // API 31
    const val ERROR_SERVER_DISCONNECTED = 11 // API 31
    const val ERROR_LANGUAGE_NOT_SUPPORTED = 12 // API 31
    const val ERROR_LANGUAGE_UNAVAILABLE = 13 // API 31

    const val MSG_NO_NETWORK = "Нет интернета для распознавания речи"
    const val MSG_NO_MIC_ACCESS = "Нет доступа к микрофону"
    const val MSG_LANGUAGE = "Распознавание на этом языке не поддерживается телефоном"
    const val MSG_AUDIO = "Микрофон не работает или занят другим приложением"
    const val MSG_BUSY = "Служба распознавания речи перегружена, попробуйте чуть позже"
    /** Столько сбоев распознавателя подряд — и пересоздавать бесполезно. */
    const val MAX_RECOGNIZER_FAULTS = 5
    const val MSG_RECOGNIZER_FAULT = "Служба распознавания речи не отвечает — попробуйте ещё раз"
    const val MSG_GAVE_UP = "Долго ничего не слышно — слушание остановлено"

    /**
     * @param stoppedByUser ребёнок нажал «Готово» (для одиночной фразы — всегда true).
     * @param silentRestarts сколько перезапусков подряд ДО этой остановки прошло без речи.
     * @param recognizerFaults сколько сбоев распознавателя (BUSY/CLIENT) подряд было ДО этой остановки.
     */
    fun onStop(
        stop: RecognizerStop,
        stoppedByUser: Boolean,
        silentRestarts: Int,
        recognizerFaults: Int = 0,
    ): ListeningAction =
        when (stop) {
            is RecognizerStop.Results ->
                if (stop.text.isNotBlank()) {
                    if (stoppedByUser) ListeningAction.Finish() else ListeningAction.Restart
                } else {
                    quiet(stoppedByUser, silentRestarts)
                }

            is RecognizerStop.Error -> when (stop.code) {
                // Пауза в речи — не ошибка чтения
                ERROR_SPEECH_TIMEOUT, ERROR_NO_MATCH -> quiet(stoppedByUser, silentRestarts)

                ERROR_RECOGNIZER_BUSY, ERROR_CLIENT -> when {
                    stoppedByUser -> ListeningAction.Finish()
                    recognizerFaults + 1 >= MAX_RECOGNIZER_FAULTS -> ListeningAction.Fail(MSG_RECOGNIZER_FAULT)
                    else -> ListeningAction.Recreate
                }

                ERROR_NETWORK_TIMEOUT, ERROR_NETWORK, ERROR_SERVER, ERROR_SERVER_DISCONNECTED ->
                    ListeningAction.Fail(MSG_NO_NETWORK)

                ERROR_TOO_MANY_REQUESTS -> ListeningAction.Fail(MSG_BUSY)
                ERROR_INSUFFICIENT_PERMISSIONS -> ListeningAction.Fail(MSG_NO_MIC_ACCESS)
                ERROR_LANGUAGE_NOT_SUPPORTED, ERROR_LANGUAGE_UNAVAILABLE -> ListeningAction.Fail(MSG_LANGUAGE)
                ERROR_AUDIO -> ListeningAction.Fail(MSG_AUDIO)
                else -> ListeningAction.Fail("Распознавание речи остановилось с ошибкой (код ${stop.code})")
            }
        }

    /** Сеанс прошёл без речи: перезапускаем, пока не набралось слишком много подряд. */
    private fun quiet(stoppedByUser: Boolean, silentRestarts: Int): ListeningAction = when {
        stoppedByUser -> ListeningAction.Finish()
        silentRestarts + 1 >= MAX_SILENT_RESTARTS -> ListeningAction.Finish(MSG_GAVE_UP)
        else -> ListeningAction.Restart
    }
}
