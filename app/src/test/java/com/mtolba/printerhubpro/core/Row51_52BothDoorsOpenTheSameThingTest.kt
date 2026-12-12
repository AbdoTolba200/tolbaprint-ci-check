package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 51.52: the cold door and the warm door open the same thing, and a door that fires once fires once.
 *
 * Two claims, and the row names both:
 *  1. the same intent read at a cold start (`onColdStart`, the app was closed) and while the app is open
 *     (`onNewIntent`) must produce the same request. They are two entry points into one rule, and a door that
 *     answered differently depending on whether the app happened to be running would open a different screen
 *     for the same tap;
 *  2. the doors that fire once - the print-last-document shortcut, the home-screen widget and the Quick
 *     Settings tile - must fire once. That is the one-shot holder the activity delivers through: a held
 *     request is taken exactly once, a rebuild neither re-reads the intent nor resurrects a delivered one, and
 *     a door that asks for nothing does not clear what another door already asked for.
 *
 * This is the level the row can be witnessed without a Flutter engine: the rules the activity calls, driven
 * directly. What it does not prove is that FlutterFrontendActivity calls them - that half needs the activity,
 * and it is the same gap LaunchDoorDeliveryTest names in its own words.
 */
class Row51_52BothDoorsOpenTheSameThingTest {

    /** Every door the app publishes, as the three values the rule reads. */
    private data class Door(val name: String, val action: String?, val uri: String?, val section: String?)

    private val doors = listOf(
        Door("the widget and the tile", QuickPrintWidgetProvider.ACTION_QUICK_PRINT, null, null),
        Door("print the last document", LaunchRequest.ACTION_PRINT_LAST_DOCUMENT, null, null),
        Door("the scan shortcut", "com.mtolba.printerhubpro.action.START_SCAN", null, OpenSection.SCAN_CENTER),
        Door("a printer tag or link", null, "tolbaprint://printer?ip=192.168.1.20&name=Office%20LaserJet", null),
        Door("an ordinary launch", null, null, null),
    )

    @Test
    fun `the cold door and the warm door open the same thing, door by door`() {
        for (door in doors) {
            val cold = LaunchRequest.onColdStart(false, door.action, door.uri, door.section)
            val warm = LaunchRequest.onNewIntent(door.action, door.uri, door.section)
            assertEquals(
                "${door.name}: the app being open must not change what the door opens",
                cold,
                warm,
            )
        }
        // And the ordinary launch is the case where both are nothing rather than two equal somethings.
        assertNull(LaunchRequest.onColdStart(false, null, null, null))
        assertNull(LaunchRequest.onNewIntent(null, null, null))
    }

    @Test
    fun `a door that fires once is delivered once, and a rebuild delivers nothing`() {
        for (door in doors.filter { it.action != null }) {
            val request = LaunchRequest.onColdStart(false, door.action, door.uri, door.section)
            assertNotNull("${door.name} must ask for something on a fresh launch", request)

            val held = OneShotLaunch()
            held.hold(request)
            assertEquals("${door.name}: the first delivery is the door's request", request, held.take())
            assertNull("${door.name}: the second delivery must be nothing", held.take())

            // A rebuild carries the same intent again. It must not even read the door, and what it reads
            // (nothing) must not wipe a request that has not been delivered yet.
            val undelivered = OneShotLaunch()
            undelivered.hold(request)
            val rebuild = LaunchRequest.onColdStart(true, door.action, door.uri, door.section)
            assertNull("${door.name}: a rebuild must not re-read the door", rebuild)
            undelivered.hold(rebuild)
            assertEquals(
                "${door.name}: a rebuild must not clear what is still waiting to be delivered",
                request,
                undelivered.take(),
            )
        }
    }

    @Test
    fun `the widget, the tile and the print-last shortcut all ask for the print flow`() {
        // Three surfaces, one action each, and the row's point is that they open the same thing once.
        val quickPrint = LaunchRequest.onNewIntent(QuickPrintWidgetProvider.ACTION_QUICK_PRINT, null, null)
        val printLast = LaunchRequest.onNewIntent(LaunchRequest.ACTION_PRINT_LAST_DOCUMENT, null, null)
        assertNotNull(quickPrint)
        assertNotNull(printLast)
        assertEquals(OpenSection.PRINT_SOURCE, quickPrint!!.section)
        assertEquals(OpenSection.PRINT_SOURCE, printLast!!.section)
        assertTrue("the print-last shortcut asks for its one-tap action", printLast.printLastDocument)
        assertTrue("the widget and the tile open the flow, not the last document", !quickPrint.printLastDocument)
    }
}
