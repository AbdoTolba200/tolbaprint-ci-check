package com.mtolba.printerhubpro.faults.web

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Runs the provider against real pages saved from the vendor sites (src/test/resources/faults/web). No network: the
 * pages are the fixtures, so a vendor markup change shows up as a failing test rather than as a wrong fix in the app.
 */
class VendorDocProviderTest {

    private val dir = "src/test/resources/faults/web"

    private class FixtureFetcher(private val pages: Map<String, String>, private val dir: String) : DocFetcher {
        val asked = ArrayList<String>()
        override suspend fun fetch(url: String): String? {
            asked += url
            val file = pages.entries.firstOrNull { (u, _) -> u.replace(" ", "%20") == url.replace(" ", "%20") }?.value ?: return null
            return File("$dir/$file").readText()
        }
    }

    private val pages = mapOf(
        BROTHER_MFC to "brother1.html",
        BROTHER_HL to "brother2.html",
        ZEBRA_ZD to "zebra.html",
        CANON_TABLE to "canon.html",
        CANON_CODE_1300 to "canon_1300.html",
        CANON_CODE_1000 to "canon_1000.html"
    )

    private fun provider(fetcher: DocFetcher = FixtureFetcher(pages, dir)) = VendorDocProvider(fetcher) { 1_700_000_000_000L }

    // --- Brother -------------------------------------------------------------------------------------------

    @Test
    fun `brother No Paper gives the page's steps once, even though the page prints the row twice`() = runBlocking {
        val r = provider().find(FaultQuery("brother", "brother-mfc-l2710dw", MatchKind.DISPLAY_MESSAGE, "No Paper"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertEquals(3, r.steps.size)
        assertTrue(r.steps.first().text.startsWith("Refill paper in the paper tray"))
        assertTrue(r.steps.all { it.sourceUrl == BROTHER_MFC })
        assertTrue(r.steps.all { it.fetchedAtMs == 1_700_000_000_000L })
        assertEquals("The machine is out of paper, or paper is not loaded correctly in the paper tray.", r.steps.first().cause)
    }

    @Test
    fun `brother message the page does not list is a no fix found, never a nearby entry`() = runBlocking {
        val r = provider().find(FaultQuery("brother", "brother-mfc-l2710dw", MatchKind.DISPLAY_MESSAGE, "Toner Cartridge Missing"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, r.status)
        assertTrue(r.steps.isEmpty())
        assertNotNull(r.handoff.supportUrl)
    }

    @Test
    fun `brother second page answers its own model`() = runBlocking {
        val r = provider().find(FaultQuery("brother", "brother-hl-l2350dw", MatchKind.DISPLAY_MESSAGE, "Media Mismatch"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertTrue(r.steps.first().sourceUrl == BROTHER_HL)
    }

    // --- Zebra ---------------------------------------------------------------------------------------------

    @Test
    fun `zebra media out carries the cause line with the steps`() = runBlocking {
        val r = provider().find(FaultQuery("zebra", "zebra-zd420", MatchKind.DISPLAY_MESSAGE, "Media Out"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertTrue(r.steps.isNotEmpty())
        assertTrue(r.steps.first().cause!!.startsWith("There is no media (roll) in the printer"))
    }

    @Test
    fun `zebra temperature alerts match by description and keep their separate causes`() = runBlocking {
        val over = provider().find(FaultQuery("zebra", "zebra-zd420", MatchKind.DISPLAY_MESSAGE, "Printhead Over Temperature"))
        assertEquals(WebFixStatus.FOUND, over.status)
        assertTrue(over.steps.any { it.text.contains("cooled", true) })

        val under = provider().find(FaultQuery("zebra", "zebra-zd420", MatchKind.DISPLAY_MESSAGE, "Printhead Under Temperature"))
        assertEquals(WebFixStatus.FOUND, under.status)
        // The page lists this alert twice with different remedies; both come back, each labelled with its cause.
        val causes = under.steps.mapNotNull { it.cause }.distinct()
        assertTrue(causes.any { it.contains("critical temperature") })
        assertTrue(causes.any { it.contains("ambient temperature") })
        assertTrue(causes.any { it.contains("thermistor") })
        assertTrue(causes.size >= 2)
    }

    // --- Canon ---------------------------------------------------------------------------------------------

    @Test
    fun `canon code whose table only links to the support code follows the link and keeps that page as the source`() = runBlocking {
        val r = provider().find(FaultQuery("canon", "canon-pixma-g3410", MatchKind.PRINTED_ERROR_CODE, "E03"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertTrue(r.steps.any { it.text.startsWith("Slowly pull out paper") })
        assertTrue(r.steps.all { it.sourceUrl == CANON_CODE_1300 })
        assertFalse(r.steps.any { it.text.startsWith("Watch the movie", true) })
        assertFalse(r.steps.any { it.text.equals("Note", true) || it.text.equals("Important", true) })
    }

    @Test
    fun `canon E02 keeps its own step and adds the out of paper steps from the linked page`() = runBlocking {
        val r = provider().find(FaultQuery("canon", "canon-pixma-g3410", MatchKind.PRINTED_ERROR_CODE, "E02"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertTrue(r.steps.any { it.text.contains("manual duplex printing") && it.sourceUrl == CANON_TABLE })
        assertTrue(r.steps.any { it.text.startsWith("Load paper in the rear tray") && it.sourceUrl == CANON_CODE_1000 })
    }

    @Test
    fun `canon code not in the table is a no fix found`() = runBlocking {
        val r = provider().find(FaultQuery("canon", "canon-pixma-g3410", MatchKind.PRINTED_ERROR_CODE, "E99"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, r.status)
    }

    // --- Statuses and guarantees ---------------------------------------------------------------------------

    @Test
    fun `vendor with no parser is unsupported and points at the vendor`() = runBlocking {
        val r = provider().find(FaultQuery("hp", "hp-officejet-9010", MatchKind.DISPLAY_MESSAGE, "Paper Jam"))
        assertEquals(WebFixStatus.VENDOR_UNSUPPORTED, r.status)
        assertNull(r.handoff.supportUrl)
    }

    @Test
    fun `unknown model family is unsupported rather than sent to another model's page`() = runBlocking {
        val r = provider().find(FaultQuery("brother", "brother-hl-l5100dn", MatchKind.DISPLAY_MESSAGE, "No Paper"))
        assertEquals(WebFixStatus.VENDOR_UNSUPPORTED, r.status)
        assertNotNull(r.handoff.supportUrl)
    }

    @Test
    fun `page that cannot be fetched is unreachable`() = runBlocking {
        val r = provider(object : DocFetcher {
            override suspend fun fetch(url: String): String? = null
        }).find(FaultQuery("brother", "brother-mfc-l2710dw", MatchKind.DISPLAY_MESSAGE, "No Paper"))
        assertEquals(WebFixStatus.DOC_UNREACHABLE, r.status)
        assertTrue(r.steps.isEmpty())
    }

    @Test
    fun `page whose markup is not the expected table is unreachable, not empty`() = runBlocking {
        val r = provider(object : DocFetcher {
            override suspend fun fetch(url: String): String? = "<html><body>Site maintenance</body></html>"
        }).find(FaultQuery("zebra", "zebra-zd420", MatchKind.DISPLAY_MESSAGE, "Media Out"))
        assertEquals(WebFixStatus.DOC_UNREACHABLE, r.status)
    }

    @Test
    fun `every result is marked unconfirmed from the web and no result can claim the vendor database`() = runBlocking {
        val results = listOf(
            provider().find(FaultQuery("brother", "brother-mfc-l2710dw", MatchKind.DISPLAY_MESSAGE, "No Paper")),
            provider().find(FaultQuery("brother", "brother-mfc-l2710dw", MatchKind.DISPLAY_MESSAGE, "No Such Message")),
            provider().find(FaultQuery("hp", "hp-officejet-9010", MatchKind.DISPLAY_MESSAGE, "Paper Jam"))
        )
        assertTrue(results.all { it.confidence == "web_unconfirmed" })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a found result without steps cannot be built`() {
        WebFixResult(WebFixStatus.FOUND, emptyList(), SupportHandoff("brother", null))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a not found result cannot carry steps`() {
        WebFixResult(
            WebFixStatus.DOC_UNREACHABLE,
            listOf(WebFixStep("Do something", null, BROTHER_MFC, null, 0L)),
            SupportHandoff("brother", null)
        )
    }


    @Test
    fun `a qualifier in the database's name picks the part the page names in its cause`() = runBlocking {
        // The HL-L2350DW page has two "Cover is Open" rows, front cover and fuser cover, and the database tells them
        // apart with a parenthetical. The parenthetical must choose between them, not return both.
        val front = provider().find(FaultQuery("brother", "brother-hl-l2350dw", MatchKind.DISPLAY_MESSAGE, "Cover is Open (front cover)"))
        assertEquals(WebFixStatus.FOUND, front.status)
        assertEquals(1, front.steps.size)
        assertTrue(front.steps.first().text.contains("front cover"))

        val fuser = provider().find(FaultQuery("brother", "brother-hl-l2350dw", MatchKind.DISPLAY_MESSAGE, "Cover is Open (fuser cover)"))
        assertEquals(1, fuser.steps.size)
        assertTrue(fuser.steps.first().text.contains("fuser cover"))

        val both = provider().find(FaultQuery("brother", "brother-hl-l2350dw", MatchKind.DISPLAY_MESSAGE, "Cover is Open"))
        assertEquals(2, both.steps.size)
    }

    @Test
    fun `a zebra alert the page does not carry stays a no fix found`() = runBlocking {
        // Records 143 and 144 in the vendor database name alerts the ZD420 page does not list. The honest answer is
        // that the page does not cover them, not the nearest alert on the page.
        for (key in listOf("Printhead Shutdown", "Out of Memory")) {
            val r = provider().find(FaultQuery("zebra", "zebra-zd420", MatchKind.DISPLAY_MESSAGE, key))
            assertEquals(key, WebFixStatus.DOC_FOUND_CODE_ABSENT, r.status)
            assertTrue(r.steps.isEmpty())
        }
    }

    // --- Building blocks -----------------------------------------------------------------------------------

    @Test
    fun `relative vendor links resolve against the page that holds them`() {
        assertEquals(
            "https://ij.manual.canon/ij/webmanual/ErrorCode/G3010 series/EN/ERR/1000.html",
            Urls.resolve(CANON_TABLE, "../../../../../ErrorCode/G3010 series/EN/ERR/1000.html")
        )
        assertEquals("https://a.example/x/y.html", Urls.resolve("https://a.example/b/c.html", "/x/y.html"))
        assertEquals("https://a.example/b/d.html", Urls.resolve("https://a.example/b/c.html", "d.html"))
        assertNull(Urls.resolve("https://a.example/b/c.html", "../../../../x.html"))
        assertNull(Urls.resolve("https://a.example/b/c.html", "javascript:void(0)"))
        assertEquals("https://other.example/p.html", Urls.resolve("https://a.example/b/c.html", "https://other.example/p.html"))
    }

    @Test
    fun `matcher does not fall back to a nearby label`() {
        val entries = listOf(DocEntry("No Paper", "", listOf(DocCause(null, listOf("Load paper")))))
        assertTrue(DocMatcher.match(entries, "No Paper T1").isEmpty())
        assertEquals(1, DocMatcher.match(entries, "no paper").size)
    }

    @Test
    fun `text helper keeps words apart and drops tags`() {
        assertEquals("printer's tray, full", HtmlText.text("<span>printer</span>'s <b>tray</b>,  full"))
        assertEquals("no paper", HtmlText.norm("  No Paper! "))
    }

    private companion object {
        const val BROTHER_MFC = "https://support.brother.com/g/s/id/htmldoc/mfc/cv_mfcl2750dw/use/html/GUID-8FFDB66A-4F2F-4590-95E9-4ABFBD051B2E_336.html"
        const val BROTHER_HL = "https://support.brother.com/g/s/id/htmldoc/printer/cv_hll2310d/use/html/GUID-D508418E-CC5B-42EE-8001-EFFA0AFD6A51_118.html"
        const val ZEBRA_ZD = "https://docs.zebra.com/us/en/printers/desktop/bm-zd620-and-zd420-desktop-printers-user-guide-ditamap/c-zd620-420-troubleshooting/c-zd620-zd420-ug-resolve-alerts-and-errors.html"
        const val CANON_TABLE = "https://ij.manual.canon/ij/webmanual/Manual/All/G3010%20series/EN/NTR/ntr_t_07_01_c.html"
        const val CANON_CODE_1300 = "https://ij.manual.canon/ij/webmanual/ErrorCode/G3010 series/EN/ERR/1300.html"
        const val CANON_CODE_1000 = "https://ij.manual.canon/ij/webmanual/ErrorCode/G3010 series/EN/ERR/1000.html"
    }
}
