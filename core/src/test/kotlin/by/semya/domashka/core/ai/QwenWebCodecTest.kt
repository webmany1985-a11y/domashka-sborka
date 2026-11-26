package by.semya.domashka.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class QwenWebCodecTest {
    private val cfg = AiConfig(AiProtocol.QWEN_WEB, "qwen-web://", "семья", "qwen")

    @Test fun requestRoundTripAndContinuation() {
        val body = QwenWebCodec.buildRequest(cfg, "Ты помощник школьника.", listOf(AiMessage.user("Сколько 7×8?"))).toString()
        val req = QwenPrompt.parse(body)
        val first = QwenPrompt.send(req, null)
        assertTrue(first.newChat)
        assertTrue(first.text.startsWith("Правила для тебя"))
        assertTrue(first.text.endsWith("Сколько 7×8?"))
        // Следующий вопрос той же беседы — только он сам
        val sentWithReply = req.turns + QwenPrompt.Turn(false, "56")
        val next = QwenPrompt.parse(QwenWebCodec.buildRequest(cfg, "Ты помощник школьника.",
            listOf(AiMessage.user("Сколько 7×8?"), AiMessage.assistant("56"), AiMessage.user("А 7×9?"))).toString())
        assertEquals(QwenPrompt.Send("А 7×9?", false), QwenPrompt.send(next, sentWithReply))
        // Другая беседа (или прошлая устарела) — новый чат с историей
        val other = QwenPrompt.send(next, null)
        assertTrue(other.newChat)
        assertTrue(other.text.contains("Ученик: Сколько 7×8?") && other.text.contains("Ты: 56"))
    }

    @Test fun replyAndErrors() {
        assertEquals("56", QwenWebCodec.parseReply("""{"text":" 56 "}"""))
        try { QwenWebCodec.parseReply("""{"text":""}"""); fail() } catch (e: AiException) { assertEquals(AiException.Kind.FORMAT, e.kind) }
        assertEquals(AiException.Kind.AUTH, QwenWebCodec.parseError(401, "").kind)
        assertEquals(AiException.Kind.SERVER, QwenWebCodec.parseError(503, "страница не загрузилась").kind)
        assertEquals(QwenWebCodec, AiProtocolCodec.forProtocol(AiProtocol.QWEN_WEB))
    }

    @Test fun photoGoesAsImageInNewChat() {
        val body = QwenWebCodec.buildRequest(cfg, "Распознай страницу.",
            listOf(AiMessage(AiMessage.Role.USER, listOf(AiPart.Text("Что на фото?"), AiPart.Image(PageImage(byteArrayOf(1, 2, 3), "image/jpeg")))))).toString()
        val send = QwenPrompt.send(QwenPrompt.parse(body), listOf(QwenPrompt.Turn(true, "x")))
        assertTrue(send.newChat)
        assertEquals(listOf(QwenPrompt.Image("image/jpeg", "AQID")), send.images)
        assertTrue(send.text.endsWith("Что на фото?"))
        assertFalse(send.text.contains("AQID"))
    }

    @Test fun chatGoesWithoutRules() {
        val sys = Prompts.chatSystem(TaskContext(), "Иван", by.semya.domashka.core.Language.RU)
        val body = QwenWebCodec.buildRequest(cfg, sys, listOf(AiMessage.user("Почему небо синее?"))).toString()
        assertEquals(QwenPrompt.Send("Почему небо синее?", true), QwenPrompt.send(QwenPrompt.parse(body), null))
    }
}
