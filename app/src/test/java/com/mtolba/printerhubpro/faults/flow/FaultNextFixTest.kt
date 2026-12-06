import com.mtolba.printerhubpro.faults.flow.FaultNextFix
import com.mtolba.printerhubpro.faults.text.FaultDbRecord
import com.mtolba.printerhubpro.faults.text.FaultKeyKind
import com.mtolba.printerhubpro.faults.text.FaultKeyRecord
import com.mtolba.printerhubpro.faults.web.FaultQuery
import com.mtolba.printerhubpro.faults.web.StepKind
import com.mtolba.printerhubpro.faults.web.SupportHandoff
import com.mtolba.printerhubpro.faults.web.WebFixResult
import com.mtolba.printerhubpro.faults.web.WebFixStatus
import com.mtolba.printerhubpro.faults.web.WebFixStep
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The decision order in FaultNextFix: an untried maker-table fix first, then offline, then the web once.
 *
 * The record below is the shipped database's "Jam Tray" entry, word for word (brother |
 * brother-mfc-l2710dw | display_message | Jam Tray, record 1), so the extraction path is the real one.
 * The web answers are built here, because what is under test is what the flow does with each status,
 * not what a vendor page says.
 */
class FaultNextFixTest {

    private val jamTray = FaultDbRecord(
        key = FaultKeyRecord(1, "brother", "brother-mfc-l2710dw", FaultKeyKind.DISPLAY_MESSAGE, "Jam Tray"),
        meaningEn = "The paper is jammed in the indicated paper tray.",
        meaningAr = "الورق محشور في درج الورق المحدد.",
        stepsEn = listOf(
            "Pull the paper tray out completely and remove all jammed paper.",
            "Put the paper tray firmly back in the machine.",
        ),
        stepsAr = listOf("اسحب درج الورق بالكامل وشيل الورق المحشور.", "رجّع الدرج مكانه كويس."),
        appAction = "guide_fix",
        sourceUrl = "https://support.brother.com/",
    )
    private val records = listOf(jamTray)
    private val ref = "brother|brother-mfc-l2710dw|display_message|Jam Tray"

    private var webCalls = 0
    private var lastQuery: FaultQuery? = null

    private fun flow(online: Boolean, answer: WebFixResult? = null) = FaultNextFix(
        records = records,
        online = { online },
        web = { q -> webCalls++; lastQuery = q; answer },
    )

    private fun webFound(vararg steps: WebFixStep) = WebFixResult(
        status = WebFixStatus.FOUND,
        steps = steps.toList(),
        handoff = SupportHandoff("brother", "https://support.brother.com/"),
    )

    private fun step(text: String, kind: StepKind) = WebFixStep(
        text = text,
        sourceUrl = "https://support.brother.com/faq",
        sourceSection = "Jam Tray",
        fetchedAtMs = 1_000L,
        kind = kind,
    )

    @Test
    fun `an untried table fix is the answer and the web is never asked`() = runBlocking {
        val r = flow(online = true).next("brother-mfc-l2710dw", "printer's last reported state at failure: details=Jam Tray", emptyList())
        assertEquals("found", r["status"])
        assertEquals("db", r["source"])
        assertEquals(ref, r["fixKey"])
        assertEquals("The paper is jammed in the indicated paper tray.", r["meaningEn"])
        assertEquals(listOf(jamTray.stepsEn.first()), (r["stepsEn"] as String).lines())
        assertEquals(true, r["moreLocalFixes"])
        assertEquals("the web must not be asked while a table fix is untried", 0, webCalls)
    }

    @Test
    fun `the tried list shows words, never a raw key`() = runBlocking {
        val r = flow(online = true).next(
            "brother-mfc-l2710dw",
            "Jam Tray",
            listOf(ref, "$ref#2", "web|$ref", "some|stale|key")
        )
        val labels = (r["triedLabelsEn"] as String).lines()
        assertEquals(
            listOf("Jam Tray", "Jam Tray - step 2", "a fix from the maker's page", "a fix you tried"),
            labels
        )
        for (label in labels) {
            assertFalse("a key must never reach the label: $label", label.contains('|'))
            assertFalse("a step suffix must never reach the label: $label", label.contains('#'))
        }
        val arabic = (r["triedLabelsAr"] as String).lines()
        assertEquals(4, arabic.size)
        assertTrue("the step number stays with the record's name", arabic[1].startsWith("Jam Tray") && arabic[1].endsWith("2"))
        assertFalse(arabic.any { it.contains('|') || it.contains('#') })
    }

    @Test
    fun `the second press offers the record's second step, not the web`() = runBlocking {
        val f = flow(online = true, answer = webFound(step("Open the rear cover.", StepKind.INSTRUCTION)))
        val second = f.next("brother-mfc-l2710dw", "Jam Tray", listOf(ref))
        assertEquals("db", second["source"])
        assertEquals("$ref#2", second["fixKey"])
        assertEquals("Put the paper tray firmly back in the machine.", second["stepsEn"])
        assertEquals("رجّع الدرج مكانه كويس.", second["stepsAr"])
        assertEquals("one step at a time, so this is the last table step", false, second["moreLocalFixes"])
        assertEquals("the web must not be asked while a table step is untried", 0, webCalls)
    }

    @Test
    fun `once every table step is tried, offline says so instead of searching`() = runBlocking {
        // The record has two ordered steps, so the walk is over only when both keys are in tried.
        val r = flow(online = false).next("brother-mfc-l2710dw", "Jam Tray", listOf(ref, "$ref#2"))
        assertEquals("offline", r["status"])
        assertEquals("", r["stepsEn"])
        assertEquals("", r["source"])
        assertEquals("nothing may be fetched while offline", 0, webCalls)
    }

    @Test
    fun `online after the table is exhausted asks the web once with the record's own match key`() = runBlocking {
        val r = flow(
            online = true,
            answer = webFound(step("Open the rear cover and pull the jammed paper out.", StepKind.INSTRUCTION)),
        ).next("brother-mfc-l2710dw", "Jam Tray", listOf(ref, "$ref#2"))
        assertEquals("found", r["status"])
        assertEquals("web", r["source"])
        assertEquals(1, webCalls)
        assertEquals("brother", lastQuery?.vendor)
        assertEquals("brother-mfc-l2710dw", lastQuery?.modelFamily)
        assertEquals("Jam Tray", lastQuery?.matchValue)
        assertEquals("Open the rear cover and pull the jammed paper out.", r["stepsEn"])
    }

    @Test
    fun `a note on the page is context and never becomes an action`() = runBlocking {
        val r = flow(
            online = true,
            answer = webFound(
                step("This fault can also be caused by a paper size mismatch.", StepKind.NOTE),
                step("Set the paper guides to the size you loaded.", StepKind.INSTRUCTION),
            ),
        ).next("brother-mfc-l2710dw", "Jam Tray", listOf(ref, "$ref#2"))
        assertEquals("Set the paper guides to the size you loaded.", r["stepsEn"])
        assertFalse((r["stepsEn"] as String).contains("mismatch"))
    }

    @Test
    fun `a page without an actionable step is no fix, not a fix`() = runBlocking {
        val r = flow(
            online = true,
            answer = webFound(step("See the support code on the computer screen.", StepKind.NOTE)),
        ).next("brother-mfc-l2710dw", "Jam Tray", listOf(ref, "$ref#2"))
        assertEquals("no_fix", r["status"])
        assertEquals("", r["stepsEn"])
    }

    @Test
    fun `a vendor the provider cannot serve is unsupported, not a fix`() = runBlocking {
        val r = flow(
            online = true,
            answer = WebFixResult(
                status = WebFixStatus.VENDOR_UNSUPPORTED,
                steps = emptyList(),
                handoff = SupportHandoff("brother", null),
            ),
        ).next("brother-mfc-l2710dw", "Jam Tray", listOf(ref, "$ref#2"))
        assertEquals("unsupported", r["status"])
        assertEquals("", r["stepsEn"])
    }

    @Test
    fun `a fault the table does not name is unsupported and never queried`() = runBlocking {
        val r = flow(online = true).next("brother-mfc-l2710dw", "printer is warm", emptyList())
        assertEquals("unsupported", r["status"])
        assertEquals("no match key, so nothing to look up", 0, webCalls)
    }

    @Test
    fun `a web call that throws is no fix, never an exception`() = runBlocking {
        val f = FaultNextFix(records, { true }, { _ -> throw IllegalStateException("network down") })
        val r = f.next("brother-mfc-l2710dw", "Jam Tray", listOf(ref, "$ref#2"))
        assertEquals("no_fix", r["status"])
        assertTrue((r["stepsEn"] as String).isEmpty())
    }
}
