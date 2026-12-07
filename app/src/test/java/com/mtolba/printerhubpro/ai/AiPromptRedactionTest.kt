package com.mtolba.printerhubpro.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The consent screen promises the provider gets the printer's model, status, diagnostics, recent
 * attempts and the typed question, and no network address and no file path. These assertions hold
 * that promise for the free-form parts of the prompt, where a diagnostics line can carry an address
 * or a local path of its own.
 */
class AiPromptRedactionTest {

    @Test
    fun removesEveryAddressFormAndKeepsTheFacts() {
        val raw = "Printer OfficeJet Pro 9010 at 192.168.1.42, queue ipp://192.168.1.42:631/ipp/print, " +
            "mdns hp-office.local, also http://hp-office.local:631/printers/x, fault PAPER_JAMMED"
        val out = AiPromptRedaction.scrub(raw)

        assertFalse(out.contains("192.168.1.42"))
        assertFalse(out.contains("631"))
        assertFalse(out.contains("hp-office.local"))
        assertTrue(out.contains("OfficeJet Pro 9010"))
        assertTrue(out.contains("PAPER_JAMMED"))
        assertTrue(out.contains(AiPromptRedaction.PLACEHOLDER))
    }

    @Test
    fun removesANamedHostnameThatNoPatternWouldCatch() {
        // The caller knows the printer, so the bare hostname is passed in as an exact string and
        // needs no heuristic. The diagnostics sentence around it must stay readable.
        val diagnostics = "diagnostics: reachable, hp-office answered in 12 ms, tray 2 loaded"
        val out = AiPromptRedaction.scrub(diagnostics, listOf("hp-office", "192.168.1.42"))

        assertFalse(out.contains("hp-office"))
        assertTrue(out.contains("answered in 12 ms"))
        assertTrue(out.contains("tray 2 loaded"))
    }

    @Test
    fun aNamedLiteralNeverEatsPartOfALongerWord() {
        val text = "the shop-office suite"
        assertTrue(AiPromptRedaction.scrub(text, listOf("hp-office")) == text)
    }

    @Test
    fun removesAbsoluteFilePathsFromAFreeFormMessage() {
        // A print attempt's message is copied verbatim from the print path, and an exception there
        // carries the document's own path. The file name is the user's business, not the provider's.
        val raw = "IPP send failed: java.io.FileNotFoundException: " +
            "/storage/emulated/0/DCIM/lease-agreement.pdf, source " +
            "C:\\Users\\me\\Documents\\report.docx, fault PAPER_JAMMED"
        val out = AiPromptRedaction.scrub(raw)

        assertFalse(out.contains("lease-agreement.pdf"))
        assertFalse(out.contains("/storage/emulated/0"))
        assertFalse(out.contains("report.docx"))
        assertTrue(out.contains("IPP send failed"))
        assertTrue(out.contains("PAPER_JAMMED"))
    }

    @Test
    fun aDateIsNotAPath() {
        // Two slashes are not a file path: a scrub that ate 3/4/2026 would quietly rewrite the facts
        // it was asked to keep.
        val raw = "job sent 3/4/2026, pages 2-3, quality High"
        assertTrue(AiPromptRedaction.scrub(raw) == raw)
    }

    @Test
    fun leavesAddressFreeTextAlone() {
        val raw = "fault PAPER_JAMMED, model HL-L2350DW, quality High, pages 2-3"
        assertTrue(AiPromptRedaction.scrub(raw) == raw)
    }
}
