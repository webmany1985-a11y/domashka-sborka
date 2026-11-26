package by.semya.domashka.core.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Образцы — настоящие ответы getbookurl.php (07.10.2026): resources/portal/getbookurl-*.txt. */
class DirectLinkTest {
    private fun resource(name: String): String =
        DirectLinkTest::class.java.getResourceAsStream("/portal/$name")!!.use { String(it.readBytes(), Charsets.UTF_8) }

    private fun refused(text: String) {
        try {
            DirectLink.parse(text)
            fail("ссылка принята: $text")
        } catch (e: NoDirectLinkException) {
            assertTrue(e.message!!.isNotBlank())
        }
    }

    @Test
    fun readsDirectUrlFromEverySample() {
        assertEquals(
            "https://e-padruchnik.adu.by/books/biologija/Biologiya_7kl_Lisov_rus_2022.pdf",
            DirectLink.parse(resource("getbookurl-970.txt")),
        )
        assertEquals(
            "https://e-padruchnik.adu.by/books/literaturnoe-chtenie/lit_chtenie_2k_ch1_Voropaeva_rus_2022.pdf",
            DirectLink.parse(resource("getbookurl-977.txt")),
        )
    }

    @Test
    fun toleratesWhitespaceAndSpacesInName() {
        assertEquals(
            "https://e-padruchnik.adu.by/books/a/b%20c.pdf",
            DirectLink.parse("  viewer.html?file=https://e-padruchnik.adu.by/books/a/b c.pdf \r\n"),
        )
    }

    @Test
    fun acceptsDefaultHttpsPort() {
        assertEquals("https://e-padruchnik.adu.by:443/a.pdf", DirectLink.parse("v?file=https://e-padruchnik.adu.by:443/a.pdf"))
    }

    @Test
    fun refusesForeignHostHttpAndGarbage() {
        refused("viewer.html?file=https://evil.example/books/a.pdf")
        refused("viewer.html?file=https://e-padruchnik.adu.by.evil.example/a.pdf")
        refused("viewer.html?file=https://e-padruchnik.adu.by@evil.example/a.pdf")
        refused("viewer.html?file=http://e-padruchnik.adu.by/books/a.pdf")
        refused("viewer.html?file=https://e-padruchnik.adu.by:8443/books/a.pdf")
        refused("viewer.html?file=")
        refused("")
        refused("<html>Not found</html>")
    }
}
