package by.semya.domashka.cloud

import by.semya.domashka.core.eschools.EschoolsException
import by.semya.domashka.core.eschools.EschoolsRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test

/** Живой обмен из облака невозможен; здесь — только правила, не требующие сети. */
class EschoolsHttpTransportTest {
    @Test fun plainHttpIsRefusedBeforeAnyConnection() {
        try {
            runBlocking { EschoolsHttpTransport().send(EschoolsRequest("POST", "http://schools.by/login", body = "password=секрет")) }
            fail()
        } catch (e: EschoolsException) {
            assertEquals(EschoolsException.Kind.SERVER, e.kind)
            assertFalse(e.message!!.contains("секрет"))
        }
    }

    @Test fun garbageUrlIsRefused() {
        try {
            runBlocking { EschoolsHttpTransport().send(EschoolsRequest("GET", "не адрес")) }
            fail()
        } catch (e: EschoolsException) {
            assertEquals(EschoolsException.Kind.SERVER, e.kind)
        }
    }

    @Test fun tlsFailureHasItsOwnMessage() {
        // «Сервер», отвечающий не по TLS: рукопожатие падает SSLException, а не «нет интернета»
        val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())
        val t = Thread {
            runCatching {
                server.accept().use { s ->
                    s.getInputStream().read(ByteArray(16))
                    s.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\nnot tls".toByteArray())
                }
            }
        }.apply { isDaemon = true; start() }
        try {
            runBlocking { EschoolsHttpTransport().send(EschoolsRequest("GET", "https://localhost:${server.localPort}/")) }
            fail()
        } catch (e: EschoolsException) {
            assertEquals(EschoolsException.Kind.NETWORK, e.kind)
            assertEquals(EschoolsHttpTransport.TLS_FAILED, e.message)
        } finally {
            server.close()
            t.join(2000)
        }
    }

    @Test fun networkFailureUnderVpnSaysSo() {
        // Порт закрыт — соединение отклонено (IOException); с VPN текст про VPN, без него — прежний
        val port = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { it.localPort }
        for ((vpn, expected) in listOf(true to EschoolsHttpTransport.VPN_BLOCKS, false to EschoolsHttpTransport.NO_NETWORK)) {
            try {
                runBlocking { EschoolsHttpTransport { vpn }.send(EschoolsRequest("GET", "https://localhost:$port/")) }
                fail()
            } catch (e: EschoolsException) {
                assertEquals(EschoolsException.Kind.NETWORK, e.kind)
                assertEquals(expected, e.message)
            }
        }
    }
}
