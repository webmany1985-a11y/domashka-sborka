package by.semya.domashka.storage

import by.semya.domashka.core.catalog.TextbookSourceException
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Настоящий HttpPortalTransport против локального сервера (HTTPS отключается только здесь). */
class PortalTransportTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: ServerSocket
    private val seen = ArrayList<Triple<String, String?, String>>() // метод, Cookie, тело
    private var pdf = "%PDF-1.7 ".toByteArray() + ByteArray(200_000) { (it % 251).toByte() }
    private var truncate = false

    private val baseUrl get() = "http://127.0.0.1:${server.localPort}/"

    /** Минимальный HTTP-сервер на сокете: android.jar не знает com.sun.net.httpserver. */
    @Before fun start() {
        server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (e: IOException) { return@thread }
                socket.use { handle(it) }
            }
        }
    }

    private fun handle(socket: Socket) {
        val input = socket.getInputStream().buffered()
        fun line(): String {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) sb.append(c.toChar())
            }
            return sb.toString()
        }
        val request = line()
        var cookie: String? = null
        var length = 0
        while (true) {
            val h = line()
            if (h.isEmpty()) break
            if (h.startsWith("Cookie:", ignoreCase = true)) cookie = h.substringAfter(':').trim()
            if (h.startsWith("Content-Length:", ignoreCase = true)) length = h.substringAfter(':').trim().toInt()
        }
        val body = String(input.readNBytes(length), Charsets.ISO_8859_1)
        val method = request.substringBefore(' ')
        seen += Triple(method, cookie, body)
        val out = socket.getOutputStream()
        fun reply(headers: String, bytes: ByteArray, declared: Int = bytes.size) {
            out.write(("HTTP/1.1 200 OK\r\n${headers}Content-Length: $declared\r\nConnection: close\r\n\r\n").toByteArray())
            out.write(bytes)
            out.flush()
        }
        when {
            method == "GET" -> reply("Set-Cookie: PHPSESSID=abc123; path=/\r\n", "<html></html>".toByteArray())
            body.contains("name=\"getbook\"") -> {
                val sent = if (truncate) pdf.copyOf(pdf.size / 2) else pdf
                reply("Content-Disposition: attachment; filename=lit_chtenie.pdf\r\nContent-Type: application/octet-stream\r\n", sent, declared = pdf.size)
            }
            else -> reply("", ("\uFEFF<table id=\"booklist\"></table> поле=" + body).toByteArray(Charsets.UTF_8))
        }
    }

    @After fun stop() = server.close()

    private fun transport() = HttpPortalTransport(baseUrl, requireHttps = false)

    @Test
    fun sessionCookieIsSentWithFormAndBomIsStripped() {
        val t = transport()
        t.openSession()
        val html = t.postForm(listOf("category" to "1", "query" to "чтение мира"))
        assertTrue(html, html.startsWith("<table id=\"booklist\">"))
        assertTrue(html, html.contains("category=1&query=%D1%87%D1%82%D0%B5%D0%BD%D0%B8%D0%B5+%D0%BC%D0%B8%D1%80%D0%B0"))
        assertEquals("PHPSESSID=abc123", seen.last().second)
    }

    @Test
    fun downloadStreamsToFileWithProgressAndFileName() {
        val t = transport()
        t.openSession()
        val target = File(tmp.newFolder(), "b.part")
        val steps = ArrayList<Pair<Long, Long?>>()
        val got = t.download("977", target, 1_000_000) { b, total -> steps += b to total }
        assertEquals("lit_chtenie.pdf", got.fileName)
        assertEquals(pdf.size.toLong(), got.bytes)
        assertTrue(target.readBytes().contentEquals(pdf))
        assertEquals(0L to pdf.size.toLong(), steps.first())
        assertEquals(pdf.size.toLong(), steps.last().first)
        assertTrue(steps.size > 2)
        val sent = seen.last()
        assertEquals("PHPSESSID=abc123", sent.second)
        assertTrue(sent.third.contains("name=\"id\"\r\n\r\n977\r\n"))
        assertTrue(sent.third.contains("name=\"getbook\""))
    }

    @Test
    fun cutOffAnswerIsConnectionDropNotSmallFile() {
        truncate = true
        val t = transport()
        t.openSession()
        try {
            t.download("977", File(tmp.newFolder(), "b.part"), 1_000_000) { _, _ -> }
            fail("ожидался обрыв")
        } catch (e: IOException) {
            assertTrue(e !is TextbookSourceException)
        }
    }

    @Test
    fun tooBigAnswerIsRefusedByLengthBeforeDownload() {
        val t = transport()
        t.openSession()
        val target = File(tmp.newFolder(), "b.part")
        try {
            t.download("977", target, 1_000) { _, _ -> }
            fail()
        } catch (e: TextbookSourceException) {
            assertTrue(e.message!!.contains("слишком большой"))
            // размер известен до скачивания — сказан пользователю вместе с пределом
            assertTrue(e.message, e.message!!.contains("1 МБ") && e.message!!.contains("e-padruchnik.adu.by"))
        }
        assertEquals(0L, target.length())
    }

    @Test
    fun plainHttpIsRefusedByDefault() {
        try {
            HttpPortalTransport("http://e-padruchnik.adu.by/").openSession()
            fail()
        } catch (e: TextbookSourceException) {
            assertTrue(e.message!!.contains("защищённому"))
        }
    }
}
