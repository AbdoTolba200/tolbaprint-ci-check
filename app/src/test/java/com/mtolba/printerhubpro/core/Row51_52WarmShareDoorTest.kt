package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 51.52: the cold door and the warm door open the same thing.
 *
 * The defect this pins: a shared file delivered to an app that was already open called recreate() when the
 * share card was not mounted yet, so that a fresh shell would consume the URI through bootstrap. A recreate
 * re-enters onCreate with a saved state, LaunchDoor.onColdStart refuses to re-read the intent by design, and
 * takePendingSharedFile answered "no file" - the cold door delivered the share and the warm door dropped it.
 * printer-sim run 38 is what that looks like from outside: SEND at 19:36:31, process up at +3s290ms, Home,
 * four minutes of nothing.
 *
 * The decision lives in SharedFileDoor rather than in the activity so this is a plain JVM test: a witness
 * that has to stand up an Activity is a witness the next refactor deletes.
 *
 * What must turn it red: putting the restart back. Either a new delivery value, which the second test
 * refuses until someone decides what it means, or making WAIT return RING_THE_BELL, which the table catches.
 */
class Row51_52WarmShareDoorTest {

    @Test
    fun `a shared file that arrives warm is kept and rung for, never restarted`() {
        // Every combination the door can be in. The URI count is the only thing that decides NOTHING, and no
        // combination decides anything that throws the file away.
        val table = listOf(
            // uriCount, cardMounted, sinkPresent -> expected
            Triple(Triple(0, true, true), SharedFileDelivery.NOTHING, "no share at all: an ordinary warm launch"),
            Triple(Triple(0, false, false), SharedFileDelivery.NOTHING, "no share, nothing listening"),
            Triple(Triple(2, true, true), SharedFileDelivery.RING_THE_BELL, "card up and Dart listening"),
            Triple(Triple(2, true, false), SharedFileDelivery.WAIT, "card up but nothing listening yet"),
            Triple(Triple(2, false, true), SharedFileDelivery.WAIT, "the case that used to restart and lose the file"),
            Triple(Triple(2, false, false), SharedFileDelivery.WAIT, "nothing up yet: the file waits"),
        )
        table.forEach { (input, expected, why) ->
            val (count, card, sink) = input
            assertEquals(
                "uriCount=$count cardMounted=$card sinkPresent=$sink ($why)",
                expected,
                SharedFileDoor.delivery(uriCount = count, cardMounted = card, sinkPresent = sink),
            )
        }
    }

    @Test
    fun `there is no delivery that throws the file away`() {
        // The guard against the defect coming back by name: a restart, a drop or a clear would be a fourth
        // value, and this fails until someone says what it means. It is not a source-text assertion - it reads
        // the type the activity switches on.
        assertEquals(
            "a new delivery means a new decision about a user's file; decide it here first",
            setOf(
                SharedFileDelivery.NOTHING,
                SharedFileDelivery.RING_THE_BELL,
                SharedFileDelivery.WAIT,
            ),
            SharedFileDelivery.values().toSet(),
        )
    }

    @Test
    fun `the warm door and the cold door read the same intent to the same request`() {
        // The other half of the row, on the reader's own entry points: the same action read cold and read warm
        // must ask for the same thing, so what the door opens cannot depend on whether the app was running.
        val cold = LaunchRequest.onColdStart(
            savedStatePresent = false,
            action = QuickPrintWidgetProvider.ACTION_QUICK_PRINT,
            dataUri = null,
            openSection = null,
        )
        val warm = LaunchRequest.onNewIntent(
            action = QuickPrintWidgetProvider.ACTION_QUICK_PRINT,
            dataUri = null,
            openSection = null,
        )
        assertNotNull("a fresh launch reads the door", cold)
        assertNotNull("a warm door press reads the door", warm)
        assertEquals(cold!!.section, warm!!.section)
        assertEquals(cold.printLastDocument, warm.printLastDocument)
        assertEquals(cold.taggedPrinter?.host, warm.taggedPrinter?.host)

        // And a recreate is not a door press: the cold rule answers nothing when the activity was rebuilt, which
        // is why a warm share must never be turned into one.
        assertNull(
            "a rebuilt activity is not a door press",
            LaunchRequest.onColdStart(
                savedStatePresent = true,
                action = QuickPrintWidgetProvider.ACTION_QUICK_PRINT,
                dataUri = null,
                openSection = null,
            ),
        )
    }

    @Test
    fun `a tag's printer is read the same way cold and warm`() {
        val uri = "tolbaprint://printer?ip=192.168.1.20&name=Office%20LaserJet&channel=IPP"
        val cold = LaunchRequest.onColdStart(false, null, uri, null)
        val warm = LaunchRequest.onNewIntent(null, uri, null)
        assertEquals("the same tag names the same printer", cold?.taggedPrinter?.host, warm?.taggedPrinter?.host)
        assertEquals("192.168.1.20", warm?.taggedPrinter?.host)
        assertFalse("a tag does not print the last document", warm?.printLastDocument ?: true)
        assertTrue("and it lands in the print flow", warm?.section == OpenSection.PRINT_SOURCE)
    }
}
