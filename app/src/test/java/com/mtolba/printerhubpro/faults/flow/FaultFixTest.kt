package com.mtolba.printerhubpro.faults.flow

import com.mtolba.printerhubpro.faults.web.StepKind
import com.mtolba.printerhubpro.faults.web.SupportHandoff
import com.mtolba.printerhubpro.faults.web.WebFixResult
import com.mtolba.printerhubpro.faults.web.WebFixStatus
import com.mtolba.printerhubpro.faults.web.WebFixStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a fix may and may not carry, and how a web lookup becomes one.
 *
 * The rules under test are the ones that keep a web fix from borrowing the authority of a database fix: no animation
 * key (there is none for it, and a nearby one is not used), a page URL always, and the unconfirmed source.
 */
class FaultFixTest {

    private fun step(text: String, url: String = PAGE, kind: StepKind = StepKind.INSTRUCTION) =
        WebFixStep(text = text, cause = null, sourceUrl = url, sourceSection = null, fetchedAtMs = 1L, kind = kind)

    private fun result(status: WebFixStatus, steps: List<WebFixStep>) =
        WebFixResult(status = status, steps = steps, handoff = SupportHandoff("brother", "https://support.brother.com/"))

    @Test
    fun `a web fix cannot carry an animation key`() {
        var threw = false
        try {
            FaultFix(
                id = "x",
                source = FaultFixSource.WEB,
                lines = listOf(FaultFixLine("Turn it off and on again.")),
                animationKey = "power_cycle",
                sourceUrl = PAGE
            )
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue("a web fix with an animation key must be refused", threw)
    }

    @Test
    fun `a web fix must name the page it came from`() {
        var threw = false
        try {
            FaultFix(id = "x", source = FaultFixSource.WEB, lines = listOf(FaultFixLine("Open the cover.")))
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun `a fix that is only context is refused, because there is nothing to do`() {
        var threw = false
        try {
            FaultFix(
                id = "x",
                source = FaultFixSource.VENDOR_DATABASE,
                lines = listOf(FaultFixLine("The toner cartridge is low.", StepKind.NOTE))
            )
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun `a database fix may carry an animation and is confirmed`() {
        val fix = FaultFix(
            id = "brother/no-paper",
            source = FaultFixSource.VENDOR_DATABASE,
            lines = listOf(FaultFixLine("Load paper in the tray.")),
            animationKey = "load_tray_1"
        )
        assertTrue(fix.confirmed)
        assertTrue(fix.isActionable)
        assertEquals("load_tray_1", fix.animationKey)
    }

    @Test
    fun `a found web result becomes one unconfirmed fix with the page's own steps`() {
        val r = result(
            WebFixStatus.FOUND,
            listOf(
                step("Open the front cover."),
                step("Remove the jammed paper.", kind = StepKind.INSTRUCTION),
                step("The inside of the printer might be hot.", kind = StepKind.NOTE)
            )
        )
        val fix = WebFixAdapter.toFix(r)
        assertNotNull(fix)
        assertEquals(FaultFixSource.WEB, fix!!.source)
        assertFalse(fix.confirmed)
        assertNull("a web fix never carries an animation", fix.animationKey)
        assertEquals(PAGE, fix.sourceUrl)
        assertEquals(3, fix.lines.size)
        assertEquals(StepKind.NOTE, fix.lines[2].kind)
        assertEquals(1, WebFixAdapter.foundCount(r))
    }

    @Test
    fun `a lookup that found no fix becomes no fix, not an empty one`() {
        for (status in listOf(WebFixStatus.DOC_FOUND_CODE_ABSENT, WebFixStatus.DOC_FOUND_NO_STEPS, WebFixStatus.DOC_UNREACHABLE, WebFixStatus.VENDOR_UNSUPPORTED)) {
            val r = result(status, emptyList())
            assertNull("$status must not produce a fix", WebFixAdapter.toFix(r))
            assertEquals(0, WebFixAdapter.foundCount(r))
        }
    }

    @Test
    fun `a web fix with no page on its steps is not turned into a fix`() {
        val r = result(WebFixStatus.FOUND, listOf(step("Open the cover.", url = "")))
        assertNull(WebFixAdapter.toFix(r))
    }

    private companion object {
        const val PAGE = "https://support.brother.com/g/s/id/htmldoc/mfc/cv_mfcl2750dw/use/html/GUID-8FFDB66A-4F2F-4590-95E9-4ABFBD051B2E_336.html"
    }
}
