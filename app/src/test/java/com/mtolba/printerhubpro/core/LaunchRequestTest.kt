package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 50.51 / row 50.56: every door the app publishes opens the app's one print flow.
 *
 * The doors are: the Quick Settings tile, the home-screen widget, the Quick Print launcher shortcut,
 * print-the-last-document, start-a-scan, the `tolbaprint://printer` deep link and an NFC tag. This
 * drives the exact action and URI each of them produces and asserts what the shell is asked to do,
 * so a door whose action nothing reads fails here by name instead of opening nothing on a phone.
 *
 * These are the host's half. What the shell then does with the request is
 * flutter_ui/test/launch_request_test.dart, and the door-to-activity wiring is
 * EntryPointsReachTest.
 */
class LaunchRequestTest {

    @Test
    fun `the tile, the widget and the quick print shortcut ask for the print flow`() {
        // All three send this one action; the tile and the widget each build it themselves.
        val request = LaunchRequest.read(QuickPrintWidgetProvider.ACTION_QUICK_PRINT, null, null)
        assertEquals(OpenSection.PRINT_SOURCE, request.section)
        assertFalse(request.printLastDocument)
        assertNull(request.taggedPrinter)
        assertFalse("a quick print asks for the flow, it is not an empty launch", request.asksForNothing)
    }

    @Test
    fun `print the last document asks for the flow and its one tap action`() {
        val request = LaunchRequest.read(LaunchRequest.ACTION_PRINT_LAST_DOCUMENT, null, null)
        assertEquals(OpenSection.PRINT_SOURCE, request.section)
        assertTrue(
            "the shortcut is named for what the user is doing: the flow has to take the last-document action, " +
                "not just open on the document step",
            request.printLastDocument,
        )
    }

    @Test
    fun `the scan shortcut opens the scan centre and is not turned into a print launch`() {
        val request = LaunchRequest.read("com.mtolba.printerhubpro.action.START_SCAN", null, OpenSection.SCAN_CENTER)
        assertEquals(OpenSection.SCAN_CENTER, request.section)
        assertFalse(request.printLastDocument)
        assertNull(request.taggedPrinter)
    }

    @Test
    fun `a printer link names the printer and opens the print flow`() {
        val request = LaunchRequest.read(
            action = "android.intent.action.VIEW",
            dataUri = "tolbaprint://printer?ip=192.168.1.20&name=HP%20LaserJet&channel=IPP" +
                "&endpoint=ipp%3A%2F%2F192.168.1.20%3A631%2Fipp%2Fprint&source=tag",
            openSection = null,
        )
        val tag = request.taggedPrinter
        assertNotNull("a tolbaprint://printer URI is a printer, not an ordinary link", tag)
        assertEquals("192.168.1.20", tag!!.host)
        // The printer's own name arrives percent-encoded and may be Arabic; it must come back whole.
        assertEquals("HP LaserJet", tag.name)
        assertEquals("IPP", tag.channel)
        assertEquals("ipp://192.168.1.20:631/ipp/print", tag.endpoint)
        assertEquals("tag", tag.source)
        assertEquals(OpenSection.PRINT_SOURCE, request.section)
    }

    @Test
    fun `an NFC tag is read the same way as a link`() {
        // The tag's NDEF record is the same URI; the manifest filter matches scheme and host, and this reads the data.
        val request = LaunchRequest.read(
            action = "android.nfc.action.NDEF_DISCOVERED",
            dataUri = "tolbaprint://printer?ip=10.0.0.7",
            openSection = null,
        )
        assertEquals("10.0.0.7", request.taggedPrinter?.host)
        assertEquals("", request.taggedPrinter?.name)
        assertEquals(OpenSection.PRINT_SOURCE, request.section)
    }

    @Test
    fun `an ordinary launch and an action nothing serves ask for nothing`() {
        assertTrue(LaunchRequest.read(null, null, null).asksForNothing)
        assertTrue(LaunchRequest.read("android.intent.action.MAIN", null, null).asksForNothing)
        assertTrue(
            "an unknown action is not silently treated as a door: it asks for nothing, and the door that " +
                "published it is the thing to fix",
            LaunchRequest.read("com.mtolba.printerhubpro.action.UNKNOWN", null, null).asksForNothing,
        )
        // from() is the same rule behind the Android type: nothing to act on means no request at all.
        assertNull(LaunchRequest.from(null))
    }

    @Test
    fun `a section the shell does not have is dropped, not guessed at`() {
        val request = LaunchRequest.read("com.mtolba.printerhubpro.action.START_SCAN", null, "PRINT_SETUP")
        assertNull(request.section)
        assertTrue(request.asksForNothing)
    }

    @Test
    fun `a link that only looks like a printer link is not one`() {
        assertNull(LaunchRequest.taggedPrinterFrom("https://example.com/printer?ip=10.0.0.1"))
        assertNull(LaunchRequest.taggedPrinterFrom("tolbaprint://settings?ip=10.0.0.1"))
        assertNull(LaunchRequest.taggedPrinterFrom(null))
        assertNull(LaunchRequest.taggedPrinterFrom(""))
    }

    @Test
    fun `the print flow's first step is a section the shell has`() {
        assertTrue(
            "printSource is Dart's own AppSection name; a name the shell does not have would open nothing",
            OpenSection.KNOWN.contains(OpenSection.PRINT_SOURCE),
        )
    }
}
