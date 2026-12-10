package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.56: a shortcut opens the app and the app opens what the shortcut promised - with the app
 * closed and with the app already open.
 *
 * What was missing before this: the rule that decides which launch is read lived inside the activity
 * (`pendingLaunch = if (savedInstanceState == null) ... else null`), so nothing could drive it. The
 * existing ShortcutDoorsHaveReadersTest proves every shortcut in the XML has a reader; it says in its
 * own words that the cold/warm half needs an activity. This is that half, at the level it can be
 * tested without a Flutter engine: the same rule the activity now calls.
 *
 * What these tests prove: a shortcut pressed on a cold start delivers its request; the same intent
 * arriving again because the activity was rebuilt (rotation, theme) delivers nothing; a shortcut
 * pressed while the app is open delivers again; a plain launch delivers nothing; and a launch that
 * names a section the shell does not know opens nothing rather than the wrong screen.
 *
 * What they do not prove: that FlutterFrontendActivity hands the request to the Dart shell, which
 * needs the activity. The two call sites are asserted by reading, not by this test.
 */
class LaunchDoorDeliveryTest {

    private val quickPrint = "com.mtolba.printerhubpro.action.QUICK_PRINT"
    private val printLast = LaunchRequest.ACTION_PRINT_LAST_DOCUMENT
    private val startScan = "com.mtolba.printerhubpro.action.START_SCAN"

    @Test
    fun `the quick print shortcut on a cold start opens the print flow`() {
        val request = LaunchRequest.onColdStart(false, quickPrint, null, null)
        assertNotNull("a shortcut that opens the app must ask for something", request)
        assertEquals(OpenSection.PRINT_SOURCE, request!!.section)
        assertFalse(request.asksForNothing)
    }

    @Test
    fun `print the last document on a cold start opens the flow and asks for the one-tap action`() {
        val request = LaunchRequest.onColdStart(false, printLast, null, null)
        assertNotNull(request)
        assertEquals(OpenSection.PRINT_SOURCE, request!!.section)
        assertTrue(request.printLastDocument)
    }

    @Test
    fun `the scan shortcut on a cold start opens the scan centre, not the print flow`() {
        val request = LaunchRequest.onColdStart(false, startScan, null, OpenSection.SCAN_CENTER)
        assertNotNull(request)
        assertEquals(OpenSection.SCAN_CENTER, request!!.section)
        assertFalse("a scan shortcut must not become a print launch", request.printLastDocument)
    }

    @Test
    fun `a rebuilt activity does not replay the door the user already left`() {
        assertNull(LaunchRequest.onColdStart(true, quickPrint, null, null))
        assertNull(LaunchRequest.onColdStart(true, printLast, null, null))
        assertNull(LaunchRequest.onColdStart(true, startScan, null, OpenSection.SCAN_CENTER))
    }

    @Test
    fun `a shortcut pressed while the app is open delivers again`() {
        val warm = LaunchRequest.onNewIntent(quickPrint, null, null)
        assertNotNull("the app being open must not swallow the door", warm)
        assertEquals(OpenSection.PRINT_SOURCE, warm!!.section)
    }

    @Test
    fun `an ordinary launch asks for nothing, so no screen is opened for it`() {
        assertNull(LaunchRequest.onColdStart(false, null, null, null))
        assertNull(LaunchRequest.onNewIntent(null, null, null))
    }

    @Test
    fun `a section the shell does not know opens nothing rather than the wrong screen`() {
        assertNull(LaunchRequest.onColdStart(false, startScan, null, "someScreenThisBuildDoesNotHave"))
        assertNull(LaunchRequest.onNewIntent(startScan, null, "someScreenThisBuildDoesNotHave"))
    }

    @Test
    fun `a printer link opens the flow with the printer it named`() {
        val request = LaunchRequest.onColdStart(
            false,
            null,
            "tolbaprint://printer?ip=192.168.1.20&name=Office%20LaserJet",
            null,
        )
        assertNotNull(request)
        assertEquals(OpenSection.PRINT_SOURCE, request!!.section)
        assertEquals("192.168.1.20", request.taggedPrinter?.host)
        assertEquals("Office LaserJet", request.taggedPrinter?.name)
    }
}
