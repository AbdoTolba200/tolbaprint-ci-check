package com.mtolba.printerhubpro.faults.flow

import com.mtolba.printerhubpro.faults.text.FaultDbRecord
import com.mtolba.printerhubpro.faults.text.FaultKeyKind
import com.mtolba.printerhubpro.faults.text.FaultKeyRecord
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
 * The end of the flow: a web fix the user rejects must end in a hand-off, not come back again.
 *
 * Each test names what breaks. They call FaultNextFix and FaultNextFix.parseTried, the same two the
 * bridge calls. They do not reach the bridge itself (that needs BrainUiPort); the one call that joins
 * the bridge to parseTried is a single line and is covered by the check in the report, not by these.
 */
class FaultNextFixExhaustionTest {

    private val jamTray = FaultDbRecord(
        key = FaultKeyRecord(1, "brother", "brother-mfc-l2710dw", FaultKeyKind.DISPLAY_MESSAGE, "Jam Tray"),
        meaningEn = "The paper is jammed in the indicated paper tray.",
        meaningAr = "الورق محشور في درج الورق المحدد.",
        stepsEn = listOf("Pull the paper tray out completely and remove all jammed paper."),
        stepsAr = listOf("اسحب درج الورق بالكامل وشيل الورق المحشور."),
        appAction = "guide_fix",
        sourceUrl = "https://support.brother.com/",
    )
    private val ref = "brother|brother-mfc-l2710dw|display_message|Jam Tray"
    private var webCalls = 0

    private fun webAnswer() = WebFixResult(
        status = WebFixStatus.FOUND,
        steps = listOf(
            WebFixStep(
                text = "Open the rear cover and pull the jammed paper out.",
                sourceUrl = "https://support.brother.com/faq",
                sourceSection = "Jam Tray",
                fetchedAtMs = 1_000L,
                kind = StepKind.INSTRUCTION,
            )
        ),
        handoff = SupportHandoff("brother", "https://support.brother.com/"),
    )

    private fun flow(online: Boolean = true) = FaultNextFix(
        records = listOf(jamTray),
        online = { online },
        web = { _ -> webCalls++; webAnswer() },
    )

    private suspend fun next(f: FaultNextFix, tried: List<String>) =
        f.next("brother-mfc-l2710dw", "Jam Tray", tried)

    @Test
    fun `the whole walk uses each reply's own key and ends in exhausted`() = runBlocking {
        val f = flow()
        val first = next(f, emptyList())
        assertEquals("db", first["source"])
        val second = next(f, listOf(first["fixKey"] as String))
        assertEquals("web", second["source"])
        val third = next(f, listOf(first["fixKey"] as String, second["fixKey"] as String))
        // Breaks if FaultNextFix stops recognising its own web key: the same web fix comes back forever.
        assertEquals("exhausted", third["status"])
        assertEquals("", third["stepsEn"])
        assertEquals("", third["source"])
        assertEquals("the web is asked once, not again after the user rejected it", 1, webCalls)
    }

    @Test
    fun `exhausted holds when the phone has gone offline since the web fix`() = runBlocking {
        val r = next(flow(online = false), listOf(ref, "web|$ref"))
        // Breaks if the exhausted check sits after the connection check: this would say "offline".
        assertEquals("exhausted", r["status"])
        assertEquals(0, webCalls)
    }

    @Test
    fun `keys the host did not issue cannot skip a fix`() = runBlocking {
        val r = next(flow(), listOf("web|some|other|record", "anything", "local:0"))
        // Breaks if a tried key is treated as "something was tried, move on": this would go to the web.
        assertEquals("db", r["source"])
        assertEquals(ref, r["fixKey"])
        assertEquals(0, webCalls)
    }

    @Test
    fun `a web key alone does not skip the table fix`() = runBlocking {
        val r = next(flow(), listOf("web|$ref"))
        assertEquals("the table fix is still untried", "db", r["source"])
        assertEquals(0, webCalls)
    }

    @Test
    fun `real fix keys survive the channel`() {
        // The table ref has '|' and a space. The bridge's id pattern rejects both; if parseTried were swapped
        // back for it, every key is dropped, tried is always empty, and the panel repeats the first fix.
        assertFalse(Regex("^[A-Za-z0-9_.:-]{1,128}$").matches(ref))
        assertEquals(listOf(ref, "web|$ref"), FaultNextFix.parseTried(listOf(ref, " web|$ref ")))
    }

    @Test
    fun `parseTried drops what is not a usable key`() {
        val many = (1..50).map { "k$it" }
        assertEquals(32, FaultNextFix.parseTried(many).size)
        assertTrue(FaultNextFix.parseTried(null).isEmpty())
        assertTrue(FaultNextFix.parseTried("not a list").isEmpty())
        assertEquals(listOf("ok"), FaultNextFix.parseTried(listOf("ok", 7, null, "", "  ", "bad\u0000key", "x".repeat(300))))
    }
}
