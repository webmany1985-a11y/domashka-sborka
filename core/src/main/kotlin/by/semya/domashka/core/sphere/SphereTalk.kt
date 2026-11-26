package by.semya.domashka.core.sphere

/**
 * Разговор со сферой (задача 2026-10-29-domashka-novyj-vid, «Говорящая сфера»; образец — JARVIS для Android Auto:
 * конец фразы по тишине, после ответа слушать дальше, тишина — одна молчаливая повторная попытка).
 * Пауза конца фразы — [END_SILENCE_MS] = 4 с: Иван говорит медленно (указание пользователя 29.10.2026).
 * Сверки голоса нет — слушается любой.
 */
object SphereTalk {
    const val END_SILENCE_MS = 4_000L
    /** Сколько ждать начала речи в окне слушания. */
    const val NO_SPEECH_MS = 8_000L
    /** Сколько молчаливых повторов окна после ответа. */
    const val FOLLOW_UP_RETRIES = 1
    /** Самая длинная фраза: дальше отправляется, что успели сказать. */
    const val MAX_PHRASE_MS = 40_000L

    enum class Phase { IDLE, LISTEN, THINK, SPEAK }

    sealed interface Decision {
        data object Wait : Decision
        /** Фраза закончена — отправить [text]. */
        data class Send(val text: String) : Decision
        /** Тишина — ещё одно окно слушания, молча. */
        data object Retry : Decision
        /** Тишина и повторов не осталось — уснуть. */
        data object Sleep : Decision
    }

    /**
     * Решение по таймеру в окне слушания. [heardAt] — когда последний раз пришёл распознанный текст (null — ещё
     * ничего), [text] — всё услышанное в этом окне.
     */
    fun tick(now: Long, windowStartedAt: Long, heardAt: Long?, text: String, retriesLeft: Int): Decision {
        val said = text.trim()
        if (heardAt != null && said.isNotEmpty()) {
            if (now - heardAt >= END_SILENCE_MS || now - windowStartedAt >= MAX_PHRASE_MS) return Decision.Send(said)
            return Decision.Wait
        }
        if (now - windowStartedAt < NO_SPEECH_MS) return Decision.Wait
        return if (retriesLeft > 0) Decision.Retry else Decision.Sleep
    }

    /** Нажатие на сферу: из сна — слушать; во время ответа — замолчать; во время слушания — отправить сказанное. */
    enum class TapAction { START, STOP_SPEAKING, SEND_NOW, CANCEL, IGNORE }

    fun tap(phase: Phase, said: String): TapAction = when (phase) {
        Phase.IDLE -> TapAction.START
        Phase.SPEAK -> TapAction.STOP_SPEAKING
        Phase.LISTEN -> if (said.isNotBlank()) TapAction.SEND_NOW else TapAction.CANCEL
        Phase.THINK -> TapAction.IGNORE
    }

    /**
     * Правила для Qwen в начале беседы — ребёнку (решение 29.10.2026): коротко, просто, на языке вопроса,
     * по домашнему заданию наводить, а не решать; ответ будет озвучен — без списков и разметки.
     */
    fun rules(childName: String, grade: Int?): String =
        "Ты — добрый помощник школьника по имени $childName" + (grade?.let { ", он учится в $it классе" } ?: "") +
            ". Отвечай коротко (2–4 предложения), просто и понятно ребёнку, на том языке, на котором спросили " +
            "(русский или белорусский). Если просят решить домашнее задание — не давай готовый ответ, а наводящим " +
            "вопросом помоги дойти самому. Ответ будет прочитан вслух: без списков, таблиц, смайликов и разметки."
}
