package by.semya.domashka.sphere

import by.semya.domashka.core.ai.ChatTurn
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Беседа с помощником — общая для сферы на главном экране и раздела «Спросить» (решение 29.10.2026: разговоры
 * со сферой видны в «Спросить»). Живёт, пока жив процесс приложения.
 */
object Conversation {
    val turns = MutableStateFlow<List<ChatTurn>>(emptyList())
    @Volatile var lastAt = 0L

    /** Реплики текущей беседы для модели: после паузы больше 5 мин — новая беседа (как у JARVIS). */
    fun forModel(now: Long): List<ChatTurn> =
        if (now - lastAt > by.semya.domashka.qwen.QwenTransport.NEW_CHAT_PAUSE_MS) emptyList() else sessionTurns
    private var sessionTurns: List<ChatTurn> = emptyList()

    /** Забыть беседу (тесты: беседа общая на процесс). */
    fun clear() { turns.value = emptyList(); sessionTurns = emptyList(); lastAt = 0L }

    fun add(turn: ChatTurn, now: Long) {
        if (now - lastAt > by.semya.domashka.qwen.QwenTransport.NEW_CHAT_PAUSE_MS) sessionTurns = emptyList()
        sessionTurns = sessionTurns + turn
        turns.value = turns.value + turn
        lastAt = now
    }
}
