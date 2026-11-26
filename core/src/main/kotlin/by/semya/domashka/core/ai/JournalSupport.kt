package by.semya.domashka.core.ai

/**
 * Что и как попадает в журнал из обращений к модели. Чистые функции:
 * проверяются на JVM без сети. Ключ API в журнал не попадает никогда.
 */
internal object JournalSupport {
    const val PROBE_OPERATION = "Проверка модели"

    /** Предел текста запроса и ответа в одной записи: хранилище журнала ограничено по размеру. */
    const val MAX_TEXT = 12_000
    const val MAX_RAW = 1_500

    fun operationTitle(op: AiOperation): String = when (op) {
        AiOperation.RECOGNIZE_PAGE -> "Распознать страницу"
        AiOperation.FEEDBACK -> "Отзыв о чтении"
        AiOperation.QUESTIONS -> "Вопросы по тексту"
        AiOperation.CHECK_ANSWER -> "Проверка ответа"
        AiOperation.CHAT -> "Беседа"
        AiOperation.FIND_TASK -> "Найти задание"
        AiOperation.CHECK_ORAL -> "Проверка устного ответа"
        AiOperation.CHECK_NOTEBOOK -> "Проверка тетради"
        AiOperation.PARSE_DIARY -> "Разбор дневника"
        AiOperation.PARENT_ANSWER -> "Ответ для родителя"
    }

    /** Системный промпт и сообщения текстом; картинка — «[фото N КБ]», не base64. */
    fun requestText(system: String, messages: List<AiMessage>): String = buildString {
        append("[система]\n").append(system)
        messages.forEach { m ->
            append("\n\n[").append(if (m.role == AiMessage.Role.USER) "пользователь" else "модель").append("]\n")
            append(
                m.parts.joinToString("\n") { p ->
                    when (p) {
                        is AiPart.Text -> p.text
                        is AiPart.Image -> "[фото ${maxOf(1, (p.image.bytes.size + 512) / 1024)} КБ]"
                    }
                },
            )
        }
    }

    /** Предел системного промпта беседы в записи: он одинаковый в каждой записи. */
    const val CHAT_SYSTEM_MAX = 1_500

    /**
     * Беседа: реплики и так пишет экран (CHAT_TURN), поэтому в запись идёт сокращённый
     * системный промпт, последняя реплика ребёнка и пометка «[ещё N реплик истории]».
     */
    fun chatRequestText(system: String, messages: List<AiMessage>): String {
        val last = messages.lastOrNull() ?: return requestText(system, messages)
        val earlier = messages.size - 1
        return buildString {
            append(requestText(cut(system, CHAT_SYSTEM_MAX), listOf(last)))
            if (earlier > 0) append("\n\n[ещё ").append(earlier).append(" реплик истории]")
        }
    }

    fun cut(text: String, max: Int = MAX_TEXT): String =
        if (text.length <= max) text else text.take(max) + "… [обрезано, всего ${text.length} зн.]"
}

/**
 * Вырезает из текста ключ API и всё, что на него похоже: служба иногда
 * возвращает ключ в тексте ошибки («Incorrect API key provided: sk-…»).
 */
class SecretScrubber(vararg secrets: String) {
    private val secrets = secrets.map { it.trim() }.filter { it.length >= 4 }.distinct()

    fun clean(text: String): String {
        var out = text
        for (s in secrets) out = out.replace(s, MASK)
        out = BEARER.replace(out) { "Bearer $MASK" }
        out = KEY_LIKE.replace(out, MASK)
        return out
    }

    companion object {
        const val MASK = "[ключ скрыт]"
        private val BEARER = Regex("(?i)bearer\\s+[A-Za-z0-9._~+/=*\\-]{8,}")
        private val KEY_LIKE = Regex("sk-[A-Za-z0-9_*.\\-]{6,}")
    }
}
