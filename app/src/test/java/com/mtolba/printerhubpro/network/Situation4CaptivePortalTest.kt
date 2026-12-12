package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.repo.PrinterSaveValidation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Situation 4: a captive portal is not a printer.
 *
 * What this witnesses: the decision is made on what the response said - a redirect to a host that is
 * not the address we asked - and on nothing else. A relative Location or a redirect on the same host
 * is the device answering about itself, and a redirect the app cannot parse is not evidence of
 * anything. No login-page heuristic is tested here because there is none, on purpose: a printer's own
 * admin page is a sign-in page too, and withdrawing a real printer is worse than the defect.
 *
 * The two sentences are witnessed as rows: the withdrawn case is a notice that says what it saw and
 * can never be saved as a printer, and the kept case says the printer is still listed while its web
 * page went elsewhere.
 */
class Situation4CaptivePortalTest {

    @Test
    fun aRedirectToAnotherHostIsSomewhereElse() {
        assertTrue(
            redirectedSomewhereElse("192.168.1.1", "http://portal.example.net/login?next=192.168.1.1")
        )
        assertTrue(redirectedSomewhereElse("192.168.1.1", "https://192.168.1.2/"))
    }

    @Test
    fun aRedirectOnTheSameHostIsTheDeviceAnsweringAboutItself() {
        assertFalse(
            "an http-to-https redirect on the same address is not a portal",
            redirectedSomewhereElse("192.168.1.1", "https://192.168.1.1/")
        )
        assertFalse(
            "a relative Location is the same host by definition",
            redirectedSomewhereElse("192.168.1.1", "/login")
        )
    }

    @Test
    fun noLocationAndNoParseableLocationAreNotClaims() {
        assertFalse(redirectedSomewhereElse("192.168.1.1", ""))
        assertFalse(redirectedSomewhereElse("192.168.1.1", "   "))
        assertFalse(
            "a redirect the app cannot read is not evidence that something intercepted it",
            redirectedSomewhereElse("192.168.1.1", "not a url at all")
        )
    }

    @Test
    fun theWithdrawnCaseSaysWhatItSawAndCannotBeSavedAsAPrinter() {
        val notice = interceptedWebNotice("192.168.1.1", "http://portal.example.net/login")

        assertTrue("it is a notice, not a device", isNoticeRow(notice))
        assertTrue("it names the address", notice.name.contains("192.168.1.1"))
        assertTrue(
            "it says where the app was sent",
            notice.lastStatusDetails.contains("http://portal.example.net/login")
        )
        assertTrue(
            "it says nothing else answered there",
            notice.lastStatusDetails.contains("nothing else answered")
        )
        assertTrue(
            "it says the 200-login-page case is not covered",
            notice.lastStatusDetails.contains("not covered")
        )
        assertFalse(
            "a portal notice cannot be saved as a printer",
            PrinterSaveValidation.validate(notice).allowed
        )
    }

    @Test
    fun theKeptCaseSaysThePrinterIsStillListed() {
        val notice = webPageWentElsewhereNotice("192.168.1.50", "http://portal.example.net/login")

        assertTrue("it is a notice, not a device", isNoticeRow(notice))
        assertTrue("it names the address", notice.name.contains("192.168.1.50"))
        assertTrue(
            "it says the printer is still listed, so nobody reads it as a printer that disappeared",
            notice.lastStatusDetails.contains("listed as a printer")
        )
        assertTrue(
            "it says the network may want a sign-in",
            notice.lastStatusDetails.contains("sign-in")
        )
    }
}
