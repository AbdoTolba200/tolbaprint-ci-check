package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.network.PrinterNetworkTools
import com.mtolba.printerhubpro.util.PrintDocumentHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mandatory reliability tests (A): SINGLE OWNER of copies & page range per transport
 * path. Range x copies math is verified at the plan-normalization level, the filtered
 * file level (effectivePageRange dedup) and the per-path payload level (IPP attribute
 * plan and framing repetition count).
 */
class PrintOwnershipMatrixTest {

    private fun payload(
        copies: Int,
        pageRange: String = "All",
        protocol: PrinterProtocol = PrinterProtocol.RAW
    ) = PrintPayload(
        protocol = protocol,
        paperSource = PaperSource.AUTO,
        copies = copies,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "Normal",
        pageRange = pageRange
    )

    private fun printer(protocol: PrinterProtocol) = PrinterDevice(
        name = "HP Test",
        ip = "192.168.1.77",
        rawSupported = protocol == PrinterProtocol.RAW,
        ippSupported = protocol == PrinterProtocol.IPP,
        lpdSupported = protocol == PrinterProtocol.LPD,
        capabilityTruth = "AVAILABLE",
        // Non-empty direct capability lists keep the resolver on the direct path
        // (org.json is a mocked stub in JVM unit tests).
        supportedPaperSources = "AUTO",
        supportedPaperSizes = "A4",
        supportedQualities = "NORMAL",
        supportedColorModes = "MONO",
        supportedDuplexModes = "SIMPLEX"
    )

    private fun plan(
        copies: Int,
        pageRange: String,
        totalPages: Int,
        selectedPages: Set<Int>,
        fromPageFiltering: Boolean,
        protocol: PrinterProtocol = PrinterProtocol.IPP
    ): CanonicalPrintPlan {
        val requested = payload(copies = copies, pageRange = pageRange, protocol = protocol)
        return buildCanonicalPrintPlan(
            printer = printer(protocol),
            selectedProtocol = protocol,
            requestedPayload = requested,
            executionPath = PrintExecutionPath.DIRECT_BACKEND,
            sourceUris = emptyList(),
            selectedPages = selectedPages,
            totalPages = totalPages,
            pageRangeText = pageRange,
            preparedDocuments = listOf(
                CanonicalPreparedDocument(
                    displayName = "doc.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 1024,
                    pageCount = if (fromPageFiltering) selectedPages.size else totalPages,
                    fromPageFiltering = fromPageFiltering
                )
            )
        )
    }

    // ---- Mandatory 1: range x copies math ----

    @Test
    fun `ten page doc range 2-3 with one copy selects exactly pages 2 and 3 once`() {
        val parsed = PrintDocumentHelper.parsePageRange("2-3", 10)
        assertEquals(null, parsed.error)
        assertEquals(setOf(2, 3), parsed.pages)

        val canonical = plan(
            copies = 1,
            pageRange = "2-3",
            totalPages = 10,
            selectedPages = parsed.pages,
            fromPageFiltering = true
        )
        // Copies owner applies exactly once: one copy requested, one copy in the plan.
        assertEquals(1, canonical.effectivePayload.copies)
        assertEquals(setOf(2, 3), canonical.selectedPages)
        // The filtered file IS the selection: nothing outside pages 2-3 can be printed,
        // so the IPP page-ranges attribute must NOT also be set.
        assertTrue(canonical.hasPreparedFilteredDocument)
        assertEquals("All", effectivePageRange(canonical))
        // Pipeline order (as in submitCanonicalPrintPlan): effectivePageRange rewrites
        // the payload, THEN the attribute plan is built from the rewritten payload.
        val submitted = canonical.effectivePayload.copy(pageRange = effectivePageRange(canonical))
        assertEquals(
            "Pre-filtered documents must carry no page-ranges attribute (blank = attribute not encoded)",
            "",
            buildIppJobAttributePlan(submitted).pageRange
        )
    }

    @Test
    fun `ten page doc range 2-3 with two copies prints the two pages exactly twice`() {
        val parsed = PrintDocumentHelper.parsePageRange("2-3", 10)
        assertEquals(setOf(2, 3), parsed.pages)

        val canonical = plan(
            copies = 2,
            pageRange = "2-3",
            totalPages = 10,
            selectedPages = parsed.pages,
            fromPageFiltering = true
        )
        // Owner applied once: two copies of the SAME two filtered pages, range owner
        // stays the pre-filtered PDF (no attribute double application).
        assertEquals(2, canonical.effectivePayload.copies)
        assertEquals(2, canonical.selectedPages.size)
        assertEquals("All", effectivePageRange(canonical))
        // IPP payload level: copies encoded exactly once (single field), no page-ranges.
        val submitted = canonical.effectivePayload.copy(pageRange = effectivePageRange(canonical))
        val ipp = buildIppJobAttributePlan(submitted)
        assertEquals(2, ipp.copies)
        assertEquals("", ipp.pageRange)
        // RAW framing payload level: byte stream repetition == copies (2 frames),
        // each frame carrying @PJL SET COPIES=1 so the printer never repeats again.
        assertEquals(2, framingRepetitionCount(canonical.effectivePayload.copies))
        assertEquals(1, PJL_FRAME_COPIES_VALUE)
    }

    @Test
    fun `single page with three copies produces three copies only`() {
        val parsed = PrintDocumentHelper.parsePageRange("3", 10)
        assertEquals(setOf(3), parsed.pages)
        assertEquals("3", PrintDocumentHelper.compressPagesToRange(parsed.pages, 10))

        val canonical = plan(
            copies = 3,
            pageRange = "3",
            totalPages = 10,
            selectedPages = parsed.pages,
            fromPageFiltering = true
        )
        assertEquals(3, canonical.effectivePayload.copies)
        assertEquals(1, canonical.selectedPages.size)
        // Exactly one owner: framing repeats 3x (RAW) OR the IPP attribute carries 3
        // once — never both.
        assertEquals(3, framingRepetitionCount(canonical.effectivePayload.copies))
        assertEquals(3, buildIppJobAttributePlan(canonical.effectivePayload).copies)
    }

    @Test
    fun `range 1-5 prints nothing outside pages one to five`() {
        val parsed = PrintDocumentHelper.parsePageRange("1-5", 10)
        assertEquals((1..5).toSet(), parsed.pages)
        assertEquals("1-5", PrintDocumentHelper.compressPagesToRange(parsed.pages, 10))

        // Unfiltered path (no page filtering available): the IPP attribute is the range
        // owner and must carry exactly 1-5.
        val unfiltered = plan(
            copies = 1,
            pageRange = "1-5",
            totalPages = 10,
            selectedPages = parsed.pages,
            fromPageFiltering = false
        )
        assertEquals("1-5", effectivePageRange(unfiltered))
        assertEquals("1-5", buildIppJobAttributePlan(unfiltered.effectivePayload).pageRange)

        // Filtered path: the pre-filtered file is the owner, attribute must be absent.
        val filtered = unfiltered.copy(
            preparedDocuments = unfiltered.preparedDocuments.map { it.copy(fromPageFiltering = true, pageCount = 5) }
        )
        assertEquals("All", effectivePageRange(filtered))
        val submitted = filtered.effectivePayload.copy(pageRange = effectivePageRange(filtered))
        assertEquals("", buildIppJobAttributePlan(submitted).pageRange)
    }

    @Test
    fun `all-pages range never encodes an ipp page-ranges attribute`() {
        val ipp = buildIppJobAttributePlan(payload(copies = 1, pageRange = "All", protocol = PrinterProtocol.IPP))
        assertEquals("", ipp.pageRange)
        val arabic = buildIppJobAttributePlan(payload(copies = 1, pageRange = "الكل", protocol = PrinterProtocol.IPP))
        assertEquals("", arabic.pageRange)
    }

    @Test
    fun `ipp attribute plan carries copies exactly once and sanitized`() {
        val ipp = buildIppJobAttributePlan(payload(copies = 5, pageRange = "2-3", protocol = PrinterProtocol.IPP))
        assertEquals(5, ipp.copies)
        assertEquals(999, buildIppJobAttributePlan(payload(copies = 5000)).copies)
        assertEquals(1, buildIppJobAttributePlan(payload(copies = 0)).copies)
    }

    // ---- Mandatory 1 (per-copy fallback): fires only on demonstrable non-support ----

    @Test
    fun `ipp copies fallback fires only when endpoint demonstrably cannot honor copies`() {
        // Demonstrable: endpoint REPORTED copies-supported and it excludes 3.
        val fallback = ippCopiesDecision(
            requestedCopies = 3,
            copiesSupportedReported = true,
            supportsRequestedCopies = false
        )
        assertEquals(1, fallback.effectiveCopies)
        assertTrue(fallback.fallbackAuthorized)
        assertEquals(2..3, fallback.fallbackCopies)

        // Endpoint silent: send the requested copies attribute; NEVER compound with
        // extra jobs and never fall back.
        val silent = ippCopiesDecision(
            requestedCopies = 3,
            copiesSupportedReported = false,
            supportsRequestedCopies = false
        )
        assertEquals(3, silent.effectiveCopies)
        assertFalse(silent.fallbackAuthorized)
        assertEquals(IntRange.EMPTY, silent.fallbackCopies)

        // Endpoint reports support: single job carries the attribute.
        val supported = ippCopiesDecision(
            requestedCopies = 3,
            copiesSupportedReported = true,
            supportsRequestedCopies = true
        )
        assertEquals(3, supported.effectiveCopies)
        assertFalse(supported.fallbackAuthorized)

        // Single copy: nothing to do on any path.
        val single = ippCopiesDecision(1, copiesSupportedReported = true, supportsRequestedCopies = false)
        assertEquals(1, single.effectiveCopies)
        assertEquals(IntRange.EMPTY, single.fallbackCopies)
    }

    @Test
    fun `framing transports repeat exactly the sanitized copy count`() {
        assertEquals(1, framingRepetitionCount(1))
        assertEquals(3, framingRepetitionCount(3))
        assertEquals(999, framingRepetitionCount(999))
        assertEquals(1, framingRepetitionCount(0))
        assertEquals(1, framingRepetitionCount(-5))
    }

    // ---- Mandatory 1 (framework + print service paths) ----

    @Test
    fun `android framework path normalizes copies to one and leaves range to the framework`() {
        val canonical = buildCanonicalPrintPlan(
            printer = printer(PrinterProtocol.RAW),
            selectedProtocol = PrinterProtocol.RAW,
            requestedPayload = payload(copies = 4, pageRange = "2-3"),
            executionPath = PrintExecutionPath.ANDROID_FRAMEWORK,
            sourceUris = emptyList(),
            selectedPages = setOf(2, 3),
            totalPages = 10,
            pageRangeText = "2-3"
        )
        // The framework spooler is the copies owner: the plan payload is normalized to 1
        // so no transport repeats pages underneath it.
        assertEquals(1, canonical.effectivePayload.copies)
        assertTrue(canonical.limitations.isNotEmpty())
        assertFalse(canonical.honoring.copies)
    }

    @Test
    fun `print service path keeps transport copies and all-pages spool contract`() {
        val canonical = buildCanonicalPrintPlan(
            printer = printer(PrinterProtocol.RAW),
            selectedProtocol = PrinterProtocol.RAW,
            requestedPayload = payload(copies = 3, pageRange = "All"),
            executionPath = PrintExecutionPath.ANDROID_PRINT_SERVICE,
            sourceUris = emptyList(),
            selectedPages = emptySet(),
            totalPages = 10,
            pageRangeText = "All"
        )
        // The framework spool PDF is already laid out (range owner = framework); copies
        // stay with the TolbaPrint transport exactly once.
        assertEquals(3, canonical.effectivePayload.copies)
        assertEquals("All", canonical.effectivePayload.pageRange)
        assertEquals(PrintExecutionPath.ANDROID_PRINT_SERVICE, canonical.executionPath)
    }

    @Test
    fun `raw and lpd plans preserve copies as the transport owner`() {
        val raw = buildCanonicalPrintPlan(
            printer = printer(PrinterProtocol.RAW),
            selectedProtocol = PrinterProtocol.RAW,
            requestedPayload = payload(copies = 2, pageRange = "All", protocol = PrinterProtocol.RAW),
            executionPath = PrintExecutionPath.DIRECT_BACKEND,
            sourceUris = emptyList(),
            selectedPages = emptySet(),
            totalPages = 10,
            pageRangeText = "All"
        )
        assertEquals(2, raw.effectivePayload.copies)
        assertTrue(raw.honoring.copies)

        val lpd = buildCanonicalPrintPlan(
            printer = printer(PrinterProtocol.LPD),
            selectedProtocol = PrinterProtocol.LPD,
            requestedPayload = payload(copies = 2, pageRange = "All", protocol = PrinterProtocol.LPD),
            executionPath = PrintExecutionPath.DIRECT_BACKEND,
            sourceUris = emptyList(),
            selectedPages = emptySet(),
            totalPages = 10,
            pageRangeText = "All"
        )
        assertEquals(2, lpd.effectivePayload.copies)
        assertTrue(lpd.honoring.copies)
    }

    // ---- P-4: collation semantics ----

    /**
     * Collation-by-construction (P-4): on the framing transports (RAW 9100, USB,
     * BT SPP) copies are emitted as N separate, self-contained framed segments —
     * prefix + payload + suffix repeated once per copy — so copy 1 finishes
     * completely before copy 2 starts regardless of printer-side collate support.
     * On IPP the single `copies` job attribute delegates the count (and therefore
     * collation) to the printer, which is correct per IPP; the per-copy fallback
     * is reserved for demonstrable non-support (see ippCopiesDecision).
     */
    @Test
    fun `framing transports are collated by construction and ipp delegates to the printer`() {
        val pdfBytes = "%PDF-1.4 collation-test".toByteArray(Charsets.ISO_8859_1)
        val framed = PrinterNetworkTools.frameRawJobPayload(
            pdfBytes,
            payload(copies = 3, protocol = PrinterProtocol.RAW)
        )

        // Each copy is its own complete framed segment: three @PJL JOB openings,
        // three verbatim payload copies, three UEL closures. Because each segment
        // is self-contained, the printer emits a fully ordered copy before starting
        // the next one — collated by construction, no printer collate feature needed.
        val jobMarker = "@PJL JOB NAME=\"TolbaPrint\"".toByteArray(Charsets.US_ASCII)
        assertEquals(3, countOccurrences(framed, jobMarker))
        assertEquals(3, countOccurrences(framed, pdfBytes))
        assertEquals(3, countOccurrences(framed, PrinterNetworkTools.buildPjlSuffix()))
        // Each segment carries @PJL SET COPIES=1 exactly once: the repetition is
        // the copy owner, the printer never multiplies on top of it.
        val copiesLine = "@PJL SET COPIES=1\r\n".toByteArray(Charsets.US_ASCII)
        assertEquals(3, countOccurrences(framed, copiesLine))

        // IPP side: one job, one `copies` attribute carrying the requested count
        // exactly once — collation delegated to the printer, never replicated by
        // an automatic per-copy job loop.
        val ippPlan = buildIppJobAttributePlan(payload(copies = 3, protocol = PrinterProtocol.IPP))
        assertEquals(3, ippPlan.copies)
        val decision = ippCopiesDecision(
            requestedCopies = 3,
            copiesSupportedReported = false,
            supportsRequestedCopies = false
        )
        assertEquals(3, decision.effectiveCopies)
        assertFalse("a silent endpoint must never trigger per-copy compounding", decision.fallbackAuthorized)
        assertEquals(IntRange.EMPTY, decision.fallbackCopies)
    }

    private fun countOccurrences(haystack: ByteArray, needle: ByteArray): Int {
        var count = 0
        var from = 0
        while (from + needle.size <= haystack.size) {
            var matched = false
            outer@ for (i in from..haystack.size - needle.size) {
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                count++
                from = i + needle.size
                matched = true
                break
            }
            if (!matched) break
        }
        return count
    }
}
