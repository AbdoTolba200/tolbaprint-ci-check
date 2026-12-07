package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 11.2: the producer half of the error-code wire.
 *
 * The reader's rule lives in Rust (native/printer_core/src/ipp.rs) and
 * [com.mtolba.printerhubpro.repo.IppErrorCode.fromFailureText] delegates to it, and
 * AreaCErrorCodeTest asserts that markFailed keeps a code it is handed. What was untested is the text
 * between them: this pins the exact shape the send path writes, which is the only thing the reader can
 * parse. Change the "ipp=" prefix, drop the status text, or reorder the bracket, and this fails while
 * the reader's own tests stay green - the state where every failed job carries a null code.
 *
 * The other half (text -> keyword) cannot run here: it is a JNI call, and the native engine is not loaded
 * in the JVM unit-test job. Row11_2IppErrorCodeJoinTest drives that half on an emulator, where it is.
 */
class Row11_2IppFailureTextTest {

    private fun result(
        ippStatusText: String = "client-error-document-format-not-supported",
        outcome: String = "FAILED",
        error: String = "E"
    ) = RustNetBridge.IppOperationResult(
        ok = false,
        operation = "Print-Job",
        traceRequestId = "trace-11-2",
        classification = "PRINTER_REJECTED",
        reason = "refused",
        scheme = "ipp",
        host = "10.0.0.5",
        port = 631,
        path = "/ipp/print",
        endpointUrl = "ipp://10.0.0.5:631/ipp/print",
        printerUri = "ipp://10.0.0.5:631/ipp/print",
        serviceType = "_ipp._tcp.local",
        protocolHint = "IPP",
        httpStatus = 200,
        ippStatusCode = 1033,
        ippStatusText = ippStatusText,
        requestId = 7,
        tcpReachable = true,
        httpPostCount = 1,
        requestHasCopies = false,
        requestHasMediaSource = false,
        requestHasSides = false,
        requestHasPrintColorMode = false,
        requestHasPrintQuality = false,
        requestHasPrintScaling = false,
        requestHasPageRanges = false,
        requestedCopies = 1,
        copiesSupportedReported = false,
        copiesSupportedValues = "",
        attributes = emptyList(),
        jobId = 0,
        outcome = outcome,
        error = error
    )

    @Test
    fun `the print job failure text carries the ipp code and keyword where the reader looks`() {
        val text = IppFailureText.printJobFailed(result())
        assertEquals(
            "IPP Print-Job failed: refused [class=PRINTER_REJECTED, http=200, " +
                "ipp=1033:client-error-document-format-not-supported, outcome=FAILED, code=E]",
            text
        )
        assertTrue(
            "the ipp field must read ipp=<decimal>:<keyword>, was: $text",
            text.contains("ipp=1033:client-error-document-format-not-supported")
        )
    }

    @Test
    fun `a per copy fallback failure keeps the same ipp field`() {
        val text = IppFailureText.fallbackCopyFailed(2, result())
        assertEquals(
            "IPP fallback copy 2 failed: refused [class=PRINTER_REJECTED, http=200, " +
                "ipp=1033:client-error-document-format-not-supported]",
            text
        )
        assertTrue(text.contains("ipp=1033:client-error-document-format-not-supported"))
    }

    @Test
    fun `the network tool shape drops only outcome and code, never the ipp field`() {
        val text = IppFailureText.printJobFailed(result(), outcome = null, error = null)
        assertEquals(
            "IPP Print-Job failed: refused [class=PRINTER_REJECTED, http=200, " +
                "ipp=1033:client-error-document-format-not-supported]",
            text
        )
    }
}
