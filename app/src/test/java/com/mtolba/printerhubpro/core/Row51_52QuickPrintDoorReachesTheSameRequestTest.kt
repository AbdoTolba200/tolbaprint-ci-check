package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.tile.QuickPrintDoor
import com.mtolba.printerhubpro.tile.QuickPrintDoorAnswer
import com.mtolba.printerhubpro.widget.QuickPrintWidgetProvider
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 51.52, the half its sentence names and the two existing witnesses do not cover: the warm door
 * (onNewIntent) must reach the same request as the cold door, and a one-shot door must deliver once.
 *
 * Why this is written now: 51.61 made the quick-print door answer asynchronously - the activity reads the stored
 * printers, asks QuickPrintDoor, and only then holds the request - and that path calls the delivery twice (once
 * from onNewIntent, once when the answer arrives). OneShotLaunch.take() is what makes the second call deliver
 * nothing, and this pins it for this door rather than trusting that it holds.
 *
 * What must turn it red: holding the request twice without the one-shot (the second delivery is the defect the
 * row names), or reading the warm door through a different rule than the cold one.
 *
 * Written, not run: no Kotlin compiler where this was written. CI is the first execution.
 */
class Row51_52QuickPrintDoorReachesTheSameRequestTest {

    private val quickPrint = QuickPrintWidgetProvider.ACTION_QUICK_PRINT

    /** Same reader EntryPointsReachTest uses: the file is loaded from the project root, either layout. */
    private fun source(vararg candidates: String): File {
        val tried = candidates.flatMap { listOf("app/$it", it) }.map(::File)
        val found = tried.firstOrNull { it.isFile }
        assertNotNull("guard must load ${candidates.joinToString(" or ")}", found)
        return found!!
    }

    @Test
    fun `the cold door and the warm door read the quick-print launch into the same request`() {
        val cold = LaunchRequest.onColdStart(
            savedStatePresent = false,
            action = quickPrint,
            dataUri = null,
            openSection = null,
        )
        val warm = LaunchRequest.onNewIntent(action = quickPrint, dataUri = null, openSection = null)
        assertNotNull("the cold door must read the quick-print launch", cold)
        assertEquals("the warm door must open what the cold door opens", cold, warm)
        assertTrue("the quick-print door must be the one the host asks about", cold!!.quickPrintDoor)
        assertEquals(OpenSection.PRINT_SOURCE, cold.section)
    }

    @Test
    fun `a recreated activity asks for nothing, so a rotation cannot fire the door again`() {
        // The other half of "fires once": the same intent arrives again on a recreate, and it must not be read.
        assertNull(
            LaunchRequest.onColdStart(
                savedStatePresent = true,
                action = quickPrint,
                dataUri = null,
                openSection = null,
            )
        )
    }

    @Test
    fun `the Compose activity's onNewIntent carries no door, and reads nothing`() {
        // Row 51.52 names MainActivity.onNewIntent (:1259) as a second warm door. It is not one: the manifest gives
        // every door filter to FlutterFrontendActivity and none to the Compose activity, and EntryPointsReachTest
        // already proves that from the manifest. So the override stores the intent and reads nothing - and this
        // pins that half, so a later reader cannot quietly add a second door reader there and give the row the
        // defect it describes.
        val compose = source("src/main/java/com/mtolba/printerhubpro/MainActivity.kt").readText()
        val onNewIntent = compose.substringAfter("override fun onNewIntent(", "").substringBefore("\n    }")
        assertFalse("MainActivity.onNewIntent must not read a launch request", onNewIntent.contains("LaunchRequest"))
        assertFalse("MainActivity.onNewIntent must not deliver a request", onNewIntent.contains("launchDoor"))
        assertTrue("the override still records the intent", onNewIntent.contains("setIntent(intent)"))
    }

    @Test
    fun `the door's answer is delivered once even though two calls ask for it`() {
        val door = OneShotLaunch()
        val request = LaunchRequest.onNewIntent(action = quickPrint, dataUri = null, openSection = null)!!
        // What the activity does: hold as soon as the launch arrives, then hold again with the answer.
        door.hold(request)
        val decision = QuickPrintDoor.decide(emptyList())
        assertEquals(QuickPrintDoorAnswer.REFUSE, decision.answer)
        door.hold(
            request.copy(
                quickPrintAnswer = decision.answer.name,
                quickPrintReason = decision.reason.name,
                quickPrintPrinterName = decision.printerName,
            )
        )

        val delivered = door.take()
        assertNotNull(delivered)
        // The delivered request carries the answer, not the bare launch.
        assertEquals(QuickPrintDoorAnswer.REFUSE.name, delivered!!.quickPrintAnswer)
        assertEquals("NO_PRINTERS", delivered.quickPrintReason)
        // And the second delivery - the one a second flush would ask for - has nothing to give.
        assertNull("a door that fired once must not fire again", door.take())
    }
}
