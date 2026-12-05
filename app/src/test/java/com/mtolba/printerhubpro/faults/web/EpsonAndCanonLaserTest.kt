package com.mtolba.printerhubpro.faults.web

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The two sources added after the first four: Epson's product light status pages (19 records) and Canon's
 * imageRUNNER error-code list (23 records). Same rules as the others, checked against saved real pages.
 */
class EpsonAndCanonLaserTest {

    private val dir = "src/test/resources/faults/web"

    private class FixtureFetcher(private val pages: Map<String, String>, private val dir: String) : DocFetcher {
        override suspend fun fetch(url: String): String? {
            val file = pages[url] ?: return null
            return File("$dir/$file").readText()
        }
    }

    private val pages = mapOf(
        EPSON_L3250 to "epson_l3250.html",
        EPSON_L3110 to "epson_l3110.html",
        CANON_IR to "ir2425_codes.html",
        CANON_TABLE to "canon.html"
    )

    private fun provider() = VendorDocProvider(FixtureFetcher(pages, dir)) { 1_700_000_000_000L }

    private fun page(name: String) = File("$dir/$name").readText()

    // --- Epson ---------------------------------------------------------------------------------------------

    @Test
    fun `epson page yields one entry per light pattern`() {
        val entries = EpsonLightPatternParser.parse(page("epson_l3250.html"))!!
        assertEquals(10, entries.size)
        val keys = entries.map { EpsonLightPatternParser.canonicalKey(it.label) }
        assertTrue(keys.all { it != null })
        assertEquals(keys.size, keys.distinct().size)
    }

    @Test
    fun `a page row and the database key for the same pattern canonicalise identically`() {
        assertEquals(
            EpsonLightPatternParser.canonicalKey("The ink and paper lights are flashing simultaneously"),
            EpsonLightPatternParser.canonicalKey("ink+paper flashing simultaneously")
        )
        assertEquals(
            EpsonLightPatternParser.canonicalKey("The Wi-Fi and Wi-Fi Direct lights are flashing"),
            EpsonLightPatternParser.canonicalKey("wifi+wifi-direct flashing")
        )
        assertEquals(
            EpsonLightPatternParser.canonicalKey("The ink light is on The paper light is on"),
            EpsonLightPatternParser.canonicalKey("ink on + paper on")
        )
        assertEquals(
            EpsonLightPatternParser.canonicalKey("The power light is on or flashing The ink light is on The paper light is on"),
            EpsonLightPatternParser.canonicalKey("power on/flashing + ink on + paper on")
        )
        assertNull(EpsonLightPatternParser.canonicalKey("the drum light is flashing"))
    }

    @Test
    fun `epson light pattern gives the page's condition and its steps`() = runBlocking {
        val r = provider().find(FaultQuery("epson", "epson-ecotank-l3250", MatchKind.LIGHT_PATTERN, "ink+paper flashing simultaneously"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertEquals(2, r.steps.size)
        assertTrue(r.steps.first().text.startsWith("Contact Epson for support"))
        assertEquals("An ink pad is nearing or at the end of its service life.", r.steps.first().cause)
        assertTrue(r.steps.all { it.sourceUrl == EPSON_L3250 })
    }

    @Test
    fun `four lights lit does not match the row where only two are lit`() = runBlocking {
        // Set equality, not overlap: the four-light pattern is its own row (firmware update error), and a matcher that
        // took the closest row would answer "the product was not turned off correctly" instead.
        val four = provider().find(
            FaultQuery("epson", "epson-ecotank-l3250", MatchKind.LIGHT_PATTERN, "ink on + paper on + wifi on + wifi-direct on")
        )
        assertEquals(WebFixStatus.FOUND, four.status)
        assertTrue(four.steps.any { it.text.contains("firmware", true) })

        val two = provider().find(FaultQuery("epson", "epson-ecotank-l3250", MatchKind.LIGHT_PATTERN, "ink on + paper on"))
        assertEquals(WebFixStatus.FOUND, two.status)
        assertTrue(two.steps.first().cause?.contains("not turned off correctly", true) == true)
        assertNotEquals(four.steps.first().cause, two.steps.first().cause)
    }

    @Test
    fun `a pattern the page does not have is a no fix found`() = runBlocking {
        val r = provider().find(FaultQuery("epson", "epson-l3110", MatchKind.LIGHT_PATTERN, "drum flashing"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, r.status)
        assertTrue(r.steps.isEmpty())
    }

    @Test
    fun `the two epson pages answer their own models`() = runBlocking {
        val l3110 = provider().find(FaultQuery("epson", "epson-l3110", MatchKind.LIGHT_PATTERN, "power off + ink on + paper on"))
        assertEquals(WebFixStatus.FOUND, l3110.status)
        assertTrue(l3110.steps.all { it.sourceUrl == EPSON_L3110 })
        assertTrue(l3110.steps.any { it.text.contains("firmware", true) })

        // The L3250 page has no such pattern; it must not answer with the L3110 page's row.
        val wrongModel = provider().find(FaultQuery("epson", "epson-ecotank-l3250", MatchKind.LIGHT_PATTERN, "power off + ink on + paper on"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, wrongModel.status)
    }

    // --- Canon laser ---------------------------------------------------------------------------------------

    @Test
    fun `canon laser page parses every code heading and keeps causes apart`() {
        val entries = CanonLaserDocParser.parse(page("ir2425_codes.html"))!!
        assertTrue(entries.size > 100)
        val first = entries.first { it.label == "#001" }
        assertEquals(2, first.causes.size)
        assertTrue(first.causes.first().steps.isNotEmpty())
    }

    @Test
    fun `canon laser code with its remedy in a plain list is still a fix`() = runBlocking {
        // #919 is the one code whose remedy sits in a plain "list" div instead of "list_level1".
        val r = provider().find(FaultQuery("canon", "canon-ir-2425", MatchKind.PRINTED_ERROR_CODE, "#919"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertEquals(1, r.steps.size)
        assertTrue(r.steps.first().text.contains("Print PS Errors"))
        assertTrue(r.steps.all { it.sourceUrl == CANON_IR })
    }

    @Test
    fun `canon laser service code keeps the dealer hand-off as its step`() = runBlocking {
        val r = provider().find(FaultQuery("canon", "canon-ir-2425", MatchKind.PRINTED_ERROR_CODE, "#749"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertTrue(r.steps.first().text.contains("authorized Canon dealer"))
    }

    @Test
    fun `a canon laser code the page does not list is a no fix found`() = runBlocking {
        val r = provider().find(FaultQuery("canon", "canon-ir-2425", MatchKind.PRINTED_ERROR_CODE, "#123"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, r.status)
        assertTrue(r.steps.isEmpty())
    }

    @Test
    fun `a code that only points at another page has no step to show`() = runBlocking {
        val html = """
            <html><body><!--CONTENT_START--><div id="id_content">
            <h3><a id="022_h3_001"></a>#001</h3>
            <div class="text_level3"><a href="other.html#x">Loading Paper</a></div>
            </div></body></html>
        """.trimIndent()
        val provider = VendorDocProvider(object : DocFetcher {
            override suspend fun fetch(url: String): String? = html
        }) { 0L }
        val r = provider.find(FaultQuery("canon", "canon-ir-2425", MatchKind.PRINTED_ERROR_CODE, "#001"))
        assertEquals(WebFixStatus.DOC_FOUND_NO_STEPS, r.status)
        assertTrue(r.steps.isEmpty())
    }

    @Test
    fun `canon sends each model family to its own manual`() = runBlocking {
        // The inkjet G3010 has no "#001" list, and the laser manual has no "E02" table. Neither may answer for the other.
        val inkjetTableAskedForLaserCode = provider().find(FaultQuery("canon", "canon-pixma-g3410", MatchKind.PRINTED_ERROR_CODE, "#001"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, inkjetTableAskedForLaserCode.status)

        val inkjetForLaser = provider().find(FaultQuery("canon", "canon-ir-2425", MatchKind.PRINTED_ERROR_CODE, "E02"))
        assertEquals(WebFixStatus.DOC_FOUND_CODE_ABSENT, inkjetForLaser.status)
        assertFalse(inkjetForLaser.steps.isNotEmpty())
    }

    private companion object {
        const val EPSON_L3250 = "https://files.support.epson.com/docid/cpd6/cpd62154/source/troubleshooting/reference/l3250/problem_light_status_l3250.html"
        const val EPSON_L3110 = "https://files.support.epson.com/docid/cpd5/cpd55457/source/troubleshooting/reference/l3110/problem_light_status_l3110.html"
        const val CANON_IR = "https://oip.manual.canon/USRMA-4816-zz-CSL-2425-enUV/contents/devu-trb-msg-error-error_code.html"
        const val CANON_TABLE = "https://ij.manual.canon/ij/webmanual/Manual/All/G3010%20series/EN/NTR/ntr_t_07_01_c.html"
    }
}
