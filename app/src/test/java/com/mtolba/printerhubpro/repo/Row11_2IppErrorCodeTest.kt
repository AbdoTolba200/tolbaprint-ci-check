package com.mtolba.printerhubpro.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Row 11.2 error code, the extraction half. The storage half is C18b + the v19 migration test. Written, not compiled, not run. */
class Row11_2IppErrorCodeTest {
    @Test fun aRealKeywordIsReturned() {
        val t = "IPP Print-Job failed: refused [class=PRINTER_REJECTED, http=200, ipp=1033:client-error-document-format-not-supported, outcome=FAILED, code=E]"
        assertEquals("client-error-document-format-not-supported", IppErrorCode.fromFailureText(t))
        assertEquals("server-error-busy", IppErrorCode.fromFailureText("x ipp=1292:server-error-busy]"))
    }

    @Test fun noKeywordMeansNull() {
        assertNull(IppErrorCode.fromFailureText("connection refused"))
        assertNull(IppErrorCode.fromFailureText(""))
        assertNull(IppErrorCode.fromFailureText("ipp=-1:"))
        assertNull(IppErrorCode.fromFailureText("[ipp=1030:, outcome=X]"))
    }

    @Test fun successStatusesAndFreeTextAreNotCodes() {
        assertNull(IppErrorCode.fromFailureText("ipp=0:successful-ok"))
        assertNull(IppErrorCode.fromFailureText("ipp=1030:Bad"))
        assertNull(IppErrorCode.fromFailureText("ipp=1030:client-error"))
        assertNull(IppErrorCode.fromFailureText("ipp=1030:something-else-entirely"))
    }

    @Test fun theFirstRealKeywordWinsAndEarlierEmptyOnesAreSkipped() {
        assertEquals("client-error-not-possible", IppErrorCode.fromFailureText("ipp=-1: later ipp=1030:client-error-not-possible"))
    }
}
