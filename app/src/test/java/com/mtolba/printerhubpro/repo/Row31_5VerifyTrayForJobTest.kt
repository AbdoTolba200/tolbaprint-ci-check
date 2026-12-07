package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.printing.JobNeeds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 31.5: the tray the user picked by hand is re-checked against the job before sending, through the
 * repository call the bridge actually uses.
 *
 * Reach: FlutterFrontendActivity.kt:2268 calls PrinterRepository.verifyTrayForJob for the
 * METHOD_VERIFY_TRAY_FOR_JOB bridge method, and verifyTrayForJob (PrinterRepository.kt:772) reads the saved
 * printer, builds its snapshot through PrintDecisionInputs.snapshot, asks PaperSelectionGuard.verifyManualTray
 * and then PaperSelectionGuard.suggestMonochrome with the repository's own low-supply policy.
 *
 * PaperSelectionGuardTest already proves the guard's rules on a tray handed in directly. What was missing is
 * anything that calls the repository: that the stored printer becomes the tray and the supplies the check runs
 * on, and that a printer the app has no row for is refused rather than waved through.
 *
 * Written, not compiled, not run: there is no Kotlin or Android toolchain on the machine this was written on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row31_5VerifyTrayForJobTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val trayJson =
        """[{"source":"Tray 1","state":"READY","mediaName":"A4","mediaType":"plain","levelPercent":60}]"""

    private fun seed(id: String = "p1", ink: String = """{"K":80,"C":70,"M":60,"Y":50}""") {
        runBlocking {
            AppDatabase.get(context).printerDao().upsert(
                PrinterDevice(id = id, name = "P", ip = "192.0.2.11", trayStatusJson = trayJson, inkLevelsJson = ink)
            )
        }
    }

    private fun verify(printerId: String = "p1", trayId: String? = "Tray 1", needs: JobNeeds) =
        runBlocking { PrinterRepository(context).verifyTrayForJob(printerId, trayId, needs) }

    /**
     * Mutation that must make it fail: in verifyTrayForJob, pass null as the tray instead of the snapshot's
     * tray, or skip PrintDecisionInputs.snapshot. The stored tray then never reaches the check.
     */
    @Test
    fun theStoredTrayIsWhatTheManualChoiceIsCheckedAgainst() {
        seed()
        val (verification, mono) = verify(needs = JobNeeds(pages = 3, mediaSize = "A4", mediaType = "plain"))
        assertTrue(verification.reasons.toString(), verification.compatible)
        assertTrue(verification.reasons.any { it.code == "TRAY_SIZE_OK" })
        // The type is what the printer declares, never a claim that the paper physically in the tray matches.
        assertTrue(verification.reasons.any { it.code == "TRAY_TYPE_DECLARED" })
        assertNull(mono)
    }

    /** A tray that does not hold the size the job needs is refused, not downgraded to a warning. */
    @Test
    fun aTrayThatDoesNotHoldTheJobsSizeIsRefused() {
        seed()
        val (verification, _) = verify(needs = JobNeeds(pages = 3, mediaSize = "A3"))
        assertFalse(verification.compatible)
        assertEquals("TRAY_SIZE_MISMATCH", verification.reasons.single().code)
    }

    /**
     * No saved printer means no tray was ever read, so the answer is "unknown", not "fine".
     * Mutation that must make it fail: returning a compatible result when the printer row is missing.
     */
    @Test
    fun aPrinterTheAppHasNoRowForIsNotWavedThrough() {
        val (verification, mono) = verify(printerId = "no-such-printer", needs = JobNeeds(mediaSize = "A4"))
        assertFalse(verification.compatible)
        assertEquals("TRAY_UNKNOWN", verification.reasons.single().code)
        assertNull(mono)
    }

    /**
     * The stored supplies are what the monochrome offer rests on: a colour job with a low cyan channel and
     * black fine offers black and white, and a job that is not colour gets no offer at all.
     * Mutation that must make it fail: drop the suggestMonochrome call, or pass it a snapshot with no supplies.
     */
    @Test
    fun aLowColourChannelOffersMonochromeForAColourJobOnly() {
        seed(ink = """{"K":80,"C":3,"M":70,"Y":60}""")
        val (_, colourJob) = verify(needs = JobNeeds(pages = 10, colorContent = true, mediaSize = "A4"))
        assertNotNull(colourJob)
        assertEquals("MONO_FALLBACK_AVAILABLE", colourJob?.code)
        assertTrue(colourJob?.textAr.orEmpty().contains("القرار لك"))

        val (_, blackAndWhiteJob) = verify(needs = JobNeeds(pages = 10, colorContent = false, mediaSize = "A4"))
        assertNull(blackAndWhiteJob)
    }
}
