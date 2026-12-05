package com.mtolba.printerhubpro.faults.web

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A step is either something the user does or something the page is telling them, and the difference has to survive
 * from the parser to the screen. These are the sentences the real pages actually use.
 */
class StepKindTest {

    private val dir = "src/test/resources/faults/web"

    private fun fixture(url: String): String? {
        val name = mapOf(
            EPSON_L3250 to "epson_l3250.html",
            BROTHER_MFC to "brother1.html",
            ZEBRA_ZD to "zebra.html"
        )[url] ?: return null
        return File("$dir/$name").readText()
    }

    private fun provider() = VendorDocProvider(
        object : DocFetcher {
            override suspend fun fetch(url: String): String? = fixture(url)
        }
    ) { 1_700_000_000_000L }

    @Test
    fun `an imperative sentence is an instruction`() {
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("Turn the product off and then back on again."))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("Load paper in the tray."))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("Press FEED one time."))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("Do not overfill the paper tray."))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("Do not pull the paper out of the tray."))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("Open the front cover and remove the drum unit."))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("See the user guide for more information."))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("Try the following:"))
    }

    @Test
    fun `a sentence with no imperative is a note`() {
        assertEquals(StepKind.NOTE, StepClassifier.kind("Paper or protective material is stuck inside the product."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("An ink pad is nearing or at the end of its service life."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("The product was not turned off correctly."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("There is not enough ink."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("The toner cartridge is low."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("This error may occur when the machine is connected to a network."))
    }

    @Test
    fun `a conditional or modal sentence that carries an action is an instruction`() {
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("If the paper tears, remove the paper from inside the printer."))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("If the error persists, contact your dealer."))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("You may need to press FEED one time or press PAUSE."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("If the problem continues, the product may be damaged."))
    }

    @Test
    fun `the shapes the real pages use are classified the way a reader would`() {
        // Brother writes a purpose clause before the action, and prints the models in front of the sentence.
        assertEquals(
            StepKind.INSTRUCTION,
            StepClassifier.kind("To prevent you from losing the received fax data in the machine's memory, transfer the data to another Fax machine or to your computer before turning off the machine.")
        )
        assertEquals(
            StepKind.INSTRUCTION,
            StepClassifier.kind("( MFC-L2690DW/MFC-L2690DWXL/MFC-L2710DW/MFC-L2717DW ) To prevent you from losing the received fax data, transfer the data to another Fax machine before turning off the machine.")
        )
        // A warning sentence followed by a real instruction is an instruction; the cell is what the user acts on.
        assertEquals(
            StepKind.INSTRUCTION,
            StepClassifier.kind("There are no operator serviceable parts in the cutter unit. Never remove the cutter cover (bezel).")
        )
        assertEquals(
            StepKind.INSTRUCTION,
            StepClassifier.kind("The ambient temperature at the printer's location is below the specified operating range. Turn printer power OFF, then move the printer to a warmer location and wait for it to warm naturally.")
        )
        // Sentences that only describe the state stay notes, even when they mention the machine doing something.
        assertEquals(StepKind.NOTE, StepClassifier.kind("The print operation will resume after the printhead has cooled."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("Using unapproved tools, cotton swabs, solvents (including alcohol), etc. may damage or shorten the cutter's usable life."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("Borderless printing is not available until the ink pad is replaced."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("Paper sizes available for automatic 2-sided printing are Letter, Legal and Folio."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("The ink pad is nearing the end of its service life."))
        assertEquals(StepKind.NOTE, StepClassifier.kind("."))
    }

    @Test
    fun `a hand-off is an instruction even when it does not open with a verb`() {
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("Brother Customer Service"))
        assertEquals(StepKind.INSTRUCTION, StepClassifier.kind("Contact Lexmark support for assistance."))
    }

    @Test
    fun `every step from a real page carries a kind`() = runBlocking {
        val p = provider()

        val epson = p.find(FaultQuery("epson", "epson-ecotank-l3250", MatchKind.LIGHT_PATTERN, "ink+paper flashing simultaneously"))
        assertEquals(WebFixStatus.FOUND, epson.status)
        assertTrue(epson.steps.isNotEmpty())
        // "Contact Epson for support" is the action; the cause above it is context, carried as cause.
        assertEquals(StepKind.INSTRUCTION, epson.steps.first().kind)
        assertTrue(epson.steps.none { it.kind == StepKind.NOTE && it.text.startsWith("Contact", true) })

        val brother = p.find(FaultQuery("brother", "brother-mfc-l2710dw", MatchKind.DISPLAY_MESSAGE, "No Paper"))
        assertEquals(WebFixStatus.FOUND, brother.status)
        assertTrue(brother.steps.all { it.kind == StepKind.INSTRUCTION })

        val zebra = p.find(FaultQuery("zebra", "zebra-zd420", MatchKind.DISPLAY_MESSAGE, "Media Out"))
        assertEquals(WebFixStatus.FOUND, zebra.status)
        assertTrue(zebra.steps.all { it.kind == StepKind.INSTRUCTION })
    }

    @Test
    fun `the cause sentence is never carried as a step`() = runBlocking {
        val r = provider()
            .find(FaultQuery("epson", "epson-ecotank-l3250", MatchKind.LIGHT_PATTERN, "ink+paper flashing simultaneously"))
        val cause = r.steps.first().cause!!
        assertTrue(r.steps.none { HtmlText.norm(it.text) == HtmlText.norm(cause) })
    }

    @Test
    fun `a step with no words in it is dropped rather than shown`() = runBlocking {
        // Brother's Drum ! row carries a lone "." cell; it is not a step and must not reach the screen.
        val r = provider().find(FaultQuery("brother", "brother-mfc-l2710dw", MatchKind.DISPLAY_MESSAGE, "Drum !"))
        assertEquals(WebFixStatus.FOUND, r.status)
        assertTrue(r.steps.none { it.text.trim().trim('.', ',', ':', ';', '!', '?').isEmpty() })
    }

    private companion object {
        const val EPSON_L3250 = "https://files.support.epson.com/docid/cpd6/cpd62154/source/troubleshooting/reference/l3250/problem_light_status_l3250.html"
        const val BROTHER_MFC = "https://support.brother.com/g/s/id/htmldoc/mfc/cv_mfcl2750dw/use/html/GUID-8FFDB66A-4F2F-4590-95E9-4ABFBD051B2E_336.html"
        const val ZEBRA_ZD = "https://docs.zebra.com/us/en/printers/desktop/bm-zd620-and-zd420-desktop-printers-user-guide-ditamap/c-zd620-420-troubleshooting/c-zd620-zd420-ug-resolve-alerts-and-errors.html"
    }
}
