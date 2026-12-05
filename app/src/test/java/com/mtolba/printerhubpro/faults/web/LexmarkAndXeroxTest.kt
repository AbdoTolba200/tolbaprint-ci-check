package com.mtolba.printerhubpro.faults.web

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two vendors that publish one article per fault instead of a table: Lexmark's HTML user guide and Xerox's
 * knowledge base. Both are read from saved copies of the live pages.
 *
 * The rules under test are the strict ones: an unregistered fault is no fix found, an article that does not name this
 * machine is refused, and a page that gives a cause without an action is not dressed up as a fix.
 */
class LexmarkAndXeroxTest {

    private val dir = "src/test/resources/faults/web"

    private val pages = mapOf(
        LEX_DOOR_A to "lexmark_door_a.html",
        LEX_REGION to "lexmark_region_mismatch.html",
        LEX_INDICATOR to "lexmark_indicator.html",
        XEROX_TONER to "xerox_toner.html",
        XEROX_DADF to "xerox_dadf.html"
    )

    private class FixtureFetcher(private val pages: Map<String, String>, private val dir: String) : DocFetcher {
        override suspend fun fetch(url: String): String? {
            val file = pages[url] ?: return null
            return File("$dir/$file").readText()
        }
    }

    private fun provider() = VendorDocProvider(FixtureFetcher(pages, dir)) { 1_700_000_000_000L }

    private fun page(name: String) = File("$dir/$name").readText()

    // --- Lexmark -------------------------------------------------------------------------------------------

    @Test
    fun `lexmark topic page gives its ordered steps and keeps the warnings as their own lines`() = runBlocking {
        val r = provider().find(FaultQuery("lexmark", "lexmark-ms421dn", MatchKind.DISPLAY_MESSAGE, "Paper jam in door A"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertEquals("Remove the tray.", r.steps.first().text)
        assertTrue(r.steps.any { it.text == "Open door A." })
        assertTrue(r.steps.any { it.text == "Close door A." })
        assertTrue(r.steps.all { it.sourceUrl == LEX_DOOR_A })
        assertTrue(r.steps.all { it.sourceSection == "Paper jam in door A" })
        // "Do not expose the imaging unit to direct light" is a real instruction, and so is the hot-surface caution,
        // which ends in "allow the surface to cool before touching it".
        assertEquals(StepKind.INSTRUCTION, r.steps.first { it.text.startsWith("Do not expose", true) }.kind)
        assertEquals(StepKind.INSTRUCTION, r.steps.first { it.text.contains("might be hot", true) }.kind)
    }

    @Test
    fun `lexmark supply page gives the action it prints and drops the region table`() = runBlocking {
        val r = provider().find(FaultQuery("lexmark", "lexmark-ms421dn", MatchKind.PRINTED_ERROR_CODE, "42.xy"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertTrue(r.steps.any { it.text.startsWith("To correct this problem, purchase a cartridge", true) })
        // The region table is reference material, not a step.
        assertTrue(r.steps.none { it.text.contains("Worldwide or Undefined region", true) })
        // The two bullets only explain the numbers: they are context, not steps.
        assertEquals(StepKind.NOTE, r.steps.first { it.text.contains("The first number in the message after 42", true) }.kind)
    }

    @Test
    fun `a lexmark page that only gives a cause is no fix found, not a fix`() = runBlocking {
        // The indicator-light page says "Red: The printer requires user intervention" and gives no action.
        val r = provider().find(FaultQuery("lexmark", "lexmark-ms421dn", MatchKind.LIGHT_PATTERN, "indicator light red"))
        assertEquals(WebFixStatus.DOC_FOUND_NO_STEPS, r.status)
        assertTrue(r.steps.isEmpty())
    }

    @Test
    fun `a lexmark fault with no article is no fix found`() = runBlocking {
        val r = provider().find(FaultQuery("lexmark", "lexmark-ms421dn", MatchKind.DISPLAY_MESSAGE, "Toner cartridge missing"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, r.status)
        assertTrue(r.steps.isEmpty())
        assertEquals("https://support.lexmark.com/", r.handoff.supportUrl)
    }

    @Test
    fun `a lexmark model the guide does not cover is unsupported`() = runBlocking {
        val r = provider().find(FaultQuery("lexmark", "lexmark-mx622ade", MatchKind.DISPLAY_MESSAGE, "Paper jam in door A"))
        assertEquals(WebFixStatus.VENDOR_UNSUPPORTED, r.status)
        assertTrue(r.steps.isEmpty())
    }

    // --- Xerox ---------------------------------------------------------------------------------------------

    @Test
    fun `xerox article gives its numbered steps`() = runBlocking {
        val r = provider().find(FaultQuery("xerox", "xerox-workcentre-6515", MatchKind.DISPLAY_MESSAGE, "Out of Toner"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertEquals("Open the front door to access the toner cartridges.", r.steps.first().text)
        assertTrue(r.steps.any { it.text.startsWith("Close the front door", true) })
        assertTrue(r.steps.all { it.sourceUrl == XEROX_TONER })
        assertEquals("Replace a Toner Cartridge", r.steps.first().sourceSection)
        // The note printed beside step 1 is context; it is not an action of its own.
        assertTrue(r.steps.any { it.text.contains("There are 4 toner cartridges", true) && it.kind == StepKind.NOTE })
    }

    @Test
    fun `reorder toner and out of toner both land on the toner article`() = runBlocking {
        val reorder = provider().find(FaultQuery("xerox", "xerox-workcentre-6515", MatchKind.DISPLAY_MESSAGE, "Reorder Toner"))
        assertEquals(WebFixStatus.FOUND, reorder.status)
        assertEquals(XEROX_TONER, reorder.steps.first().sourceUrl)
    }

    @Test
    fun `xerox document feeder jam gives the DADF steps`() = runBlocking {
        val r = provider().find(
            FaultQuery("xerox", "xerox-workcentre-6515", MatchKind.DISPLAY_MESSAGE, "Paper jam in the document feeder")
        )
        assertEquals(WebFixStatus.FOUND, r.status)
        assertTrue(r.steps.first().text.startsWith("Open the Top Cover", true))
        assertTrue(r.steps.all { it.sourceUrl == XEROX_DADF })
    }

    @Test
    fun `a xerox fault with no article is no fix found`() = runBlocking {
        // "Paper jam" alone names no location, and Xerox's articles are per location: there is no honest single answer.
        val r = provider().find(FaultQuery("xerox", "xerox-workcentre-6515", MatchKind.DISPLAY_MESSAGE, "Paper jam"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, r.status)
        assertTrue(r.steps.isEmpty())
    }

    @Test
    fun `a xerox model the article does not cover is unsupported`() = runBlocking {
        val r = provider().find(FaultQuery("xerox", "xerox-workcentre-7855", MatchKind.DISPLAY_MESSAGE, "Out of Toner"))
        assertEquals(WebFixStatus.VENDOR_UNSUPPORTED, r.status)
    }

    @Test
    fun `an article that does not list this machine is refused`() = runBlocking {
        // The product guard: a page whose "Product support for" list omits the machine must not answer for it.
        val other = page("xerox_dadf.html").replace("WorkCentre 6515", "WorkCentre 7855")
        val fetcher = object : DocFetcher {
            override suspend fun fetch(url: String): String? = if (url == XEROX_DADF) other else pages[url]?.let { File("$dir/$it").readText() }
        }
        val r = VendorDocProvider(fetcher) { 1L }
            .find(FaultQuery("xerox", "xerox-workcentre-6515", MatchKind.DISPLAY_MESSAGE, "Paper jam in the document feeder"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, r.status)
        assertTrue(r.steps.isEmpty())
    }

    @Test
    fun `the xerox product list is read from the page`() {
        assertTrue(XeroxKbParser.products(page("xerox_toner.html")).contains("WorkCentre 6515"))
        assertEquals("Replace a Toner Cartridge", XeroxKbParser.title(page("xerox_toner.html")))
    }

    @Test
    fun `a page that is not the article is unreachable rather than empty`() {
        assertNull(XeroxKbParser.entries("<html><body>Access Denied</body></html>"))
        assertNull(LexmarkTopicParser.entries("<html><body>Access Denied</body></html>"))
    }

    private companion object {
        const val LEX_DOOR_A = "https://publications.lexmark.com/publications/lexmark_hardware/B2338_B2442_M1242_MS321_MS421/UG/html/en/paper-jam-in-door-a-topic.html"
        const val LEX_REGION = "https://publications.lexmark.com/publications/lexmark_hardware/B2338_B2442_M1242_MS321_MS421/UG/html/en/message-replace-cartridge-printer-region-mismatch-topic.html"
        const val LEX_INDICATOR = "https://publications.lexmark.com/publications/lexmark_hardware/B2338_B2442_M1242_MS321_MS421/UG/html/en/understanding-status-of-power-button-and-indicator-light-topic.html"
        const val XEROX_TONER = "https://www.support.xerox.com/en-us/article/KB0091045"
        const val XEROX_DADF = "https://www.support.xerox.com/en-us/article/KB0230068"
    }
}
