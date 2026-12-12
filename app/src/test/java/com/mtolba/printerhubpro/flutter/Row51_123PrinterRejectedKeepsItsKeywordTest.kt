package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.printing.IppFailureText
import com.mtolba.printerhubpro.printing.PrinterRejectedJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A Print-Job the printer refused must reach the screen as a refusal, not as an unknown outcome.
 *
 * Before this, the send path threw a plain IllegalStateException carrying the failure text, the bridge
 * had no branch for it, and the code arrived as GENERIC - which the confirm screen words as "the outcome
 * is unconfirmed, check the printer". So the printer answered "client-error-document-format-not-supported"
 * and the person was sent to look at a machine that had already said what was wrong.
 *
 * Both directions are pinned here: a refusal keeps its code and its keyword, and a failure that names no
 * keyword is still GENERIC, because "unconfirmed" is the honest answer when nothing is known.
 *
 * Row 51.123.
 */
class Row51_123PrinterRejectedKeepsItsKeywordTest {

    /**
     * A Print-Job exchange the printer answered and refused, built with the values that make "refused" true.
     *
     * Every argument is set, because the class has no defaults for most of them and because the three that
     * carry the meaning here must not be left to a default:
     *  - [ok] false: the exchange failed.
     *  - [status] and [keyword]: the printer's own IPP status, which is what the assertions read.
     *  - outcome "failed", not "uncertain": an uncertain exchange takes the PrintOutcomeUncertainException
     *    path instead, so a rejection is only ever a definitive failure.
     *  - httpStatus 200 and tcpReachable true: the printer answered. That is the difference between "the
     *    printer refused this job" and "the app could not reach the printer", and it is the whole point.
     * The rest are what a real Print-Job carries (a copy count, the attributes the job set, no job id
     * because the printer created none) and are irrelevant to what this file asserts.
     */
    private fun result(
        ok: Boolean = false,
        status: Int = 0x040A,
        keyword: String = "client-error-document-format-not-supported"
    ) = RustNetBridge.IppOperationResult(
        ok = ok,
        operation = "Print-Job",
        traceRequestId = "trace-51.123",
        classification = "PRINTER_REJECTED",
        reason = "refused",
        scheme = "ipp",
        host = "10.0.0.5",
        port = 631,
        path = "/ipp/print",
        endpointUrl = "ipp://10.0.0.5:631/ipp/print",
        printerUri = "ipp://10.0.0.5:631/ipp/print",
        serviceType = "ipp",
        protocolHint = "IPP",
        httpStatus = 200,
        ippStatusCode = status,
        ippStatusText = keyword,
        requestId = 1,
        tcpReachable = true,
        httpPostCount = 1,
        requestHasCopies = true,
        requestHasMediaSource = true,
        requestHasSides = true,
        requestHasPrintColorMode = true,
        requestHasPrintQuality = true,
        requestHasPrintScaling = true,
        requestHasPageRanges = true,
        requestedCopies = 1,
        copiesSupportedReported = true,
        copiesSupportedValues = "1-99",
        attributes = emptyList(),
        jobId = -1,
        outcome = "failed",
        error = ""
    )

    @Test
    fun aRefusedJobKeepsItsOwnCode() {
        val text = IppFailureText.printJobFailed(result())
        val refused = PrinterRejectedJob.of(result(), text)!!
        assertEquals(BridgeErrors.PRINTER_REJECTED, BridgeErrors.codeOf(refused))
        // Still the exception every catch on the send path already handles.
        assertTrue(refused is IllegalStateException)
    }

    @Test
    fun theKeywordAndWhetherItCouldHavePrintedTravelWithIt() {
        val clientError = PrinterRejectedJob.of(result(), "text")!!
        val details = BridgeErrors.detailsFor(clientError)!!
        assertEquals("client-error-document-format-not-supported", details["ippKeyword"])
        assertEquals(0x040A, details["ippStatus"])
        assertEquals(true, details["rejectedBeforePrint"])

        val serverError = PrinterRejectedJob.of(
            result(status = 0x0502, keyword = "server-error-busy"), "text"
        )!!
        assertEquals(false, BridgeErrors.detailsFor(serverError)!!["rejectedBeforePrint"])
    }

    @Test
    fun aFailureThatNamesNoKeywordStaysGeneric() {
        // The old shape, and the honest one: nothing here says the printer refused anything.
        val plain = IllegalStateException(IppFailureText.printJobFailed(result()))
        assertEquals(BridgeErrors.GENERIC, BridgeErrors.codeOf(plain))
        assertNull(BridgeErrors.detailsFor(plain))
        // And an untyped failure is still generic even when its text names a code family.
        assertEquals(BridgeErrors.GENERIC, BridgeErrors.codeOf(RuntimeException("socket closed")))
    }

    @Test
    fun noRefusalIsInventedFromAnOkResultOrANonErrorStatus() {
        assertNull(PrinterRejectedJob.of(result(ok = true), "text"))
        // 0x0000-0x03FF is success or an informational status, never a refusal.
        assertNull(PrinterRejectedJob.of(result(status = 0x0000, keyword = "successful-ok"), "text"))
        assertNull(PrinterRejectedJob.of(result(keyword = "   "), "text"))
    }
}
