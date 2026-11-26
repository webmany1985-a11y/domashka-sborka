package by.semya.domashka.core.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatSitesTest {
    @Test
    fun mainThenFallback() {
        assertEquals(listOf(ChatSites.QWEN, ChatSites.DEEPSEEK), ChatSites.order(ChatSites.QWEN, true, false))
        assertEquals(listOf(ChatSites.DEEPSEEK, ChatSites.QWEN), ChatSites.order(ChatSites.DEEPSEEK, true, false))
        assertEquals(listOf(ChatSites.DEEPSEEK), ChatSites.order(ChatSites.DEEPSEEK, false, false))
    }

    @Test
    fun photosOnlyQwen() {
        assertEquals(listOf(ChatSites.QWEN), ChatSites.order(ChatSites.DEEPSEEK, true, true))
    }

    @Test
    fun unknownMainIsQwen() {
        assertEquals(listOf(ChatSites.QWEN), ChatSites.order("что-то", false, false))
    }

    @Test
    fun defaultsKeepQwen() {
        val s = Settings()
        assertEquals(ChatSites.QWEN, s.chatMain)
        assertEquals(null, s.lightView)
    }
}
