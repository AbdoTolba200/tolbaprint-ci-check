package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.core.DeviceOverrides
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 51.24, the half the pure tests cannot reach: the user's correction is written to the database
 * (kindOverride and kindOverrideAt), and it is still there after the app reloads and after discovery finds
 * the same device again.
 *
 * Real PrinterRepository on real Room under Robolectric, the same set-up as SavePrinterClaimsClearTest. The
 * "reload" is a NEW PrinterRepository over the same file-backed database, so a value held only in memory
 * cannot pass. The "rediscovery" is savePrinter with a fresh row that knows nothing about the correction,
 * the way a scan hands it over. Each scenario uses its own IP because the database persists across methods.
 *
 * What breaks, by test:
 *  - the write test fails if setDeviceCorrection stops writing the two columns (or the read-back check);
 *  - the reload test fails if the entity columns or their mapping are lost;
 *  - the rediscovery test fails if the savePrinter merge goes back to taking the incoming blank kindOverride
 *    (the `kindOverride = currentByIp?.kindOverride...` line), which would silently undo the user's choice;
 *  - the refusal test fails if a label outside the four is written.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row51_24CorrectionSurvivesReloadTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private fun newRepo() =
        PrinterRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    /**
     * Reads the stored row through allDevices, the list with nothing left out. repo.printers deliberately
     * drops a device the user marked "not a printer" (51.24), so reading through it made those rows look
     * missing: that was this test's fixture, not the product. It waits for the row at [ip] instead of taking
     * the first emission, and fails with the list it saw if the row really is not stored.
     */
    private suspend fun rowAt(repo: PrinterRepository, ip: String): PrinterDevice {
        var last: List<PrinterDevice> = emptyList()
        return try {
            withTimeout(5_000) {
                repo.allDevices.first { list -> last = list; list.any { it.ip == ip } }.first { it.ip == ip }
            }
        } catch (e: TimeoutCancellationException) {
            throw AssertionError("no stored row at $ip; allDevices held ${last.map { it.ip }}")
        }
    }

    private val bandLabels = listOf("طابعة مؤكدة", "جهاز محتمل", "جهاز غير معروف")

    @Test
    fun theCorrectionIsWrittenAndTheReplySaysAcceptedOnlyBecauseItWas() = runBlocking {
        val ip = "10.51.24.1"
        val repo = newRepo()
        repo.savePrinter(PrinterDevice(id = "c-write", name = "Dev", ip = ip))
        val reply = repo.setDeviceCorrection("c-write", "جهاز محتمل")
        assertEquals(true, reply["accepted"])
        val row = rowAt(repo, ip)
        assertEquals("جهاز محتمل", row.kindOverride)
        assertTrue("a real time was stored", row.kindOverrideAt > 0L)
    }

    @Test
    fun theCorrectionIsStillThereAfterAReload() = runBlocking {
        for ((i, label) in (bandLabels + DeviceOverrides.NOT_A_PRINTER_LABEL).withIndex()) {
            val ip = "10.51.24.${10 + i}"
            val before = newRepo()
            before.savePrinter(PrinterDevice(id = "c-reload-$i", name = "Dev", ip = ip))
            assertEquals(label, true, before.setDeviceCorrection("c-reload-$i", label)["accepted"])
            val written = rowAt(before, ip)

            val after = newRepo() // a fresh repository: nothing is held in memory
            val back = rowAt(after, ip)
            assertEquals(label, label, back.kindOverride)
            assertEquals(label, written.kindOverrideAt, back.kindOverrideAt)
        }
    }

    @Test
    fun aRediscoveryThatKnowsNothingDoesNotUndoTheCorrection() = runBlocking {
        for ((i, label) in (bandLabels + DeviceOverrides.NOT_A_PRINTER_LABEL).withIndex()) {
            val ip = "10.51.24.${20 + i}"
            val repo = newRepo()
            repo.savePrinter(PrinterDevice(id = "c-merge-$i", name = "Dev", ip = ip))
            assertEquals(label, true, repo.setDeviceCorrection("c-merge-$i", label)["accepted"])
            val written = rowAt(repo, ip)

            // The scan finds the same device: a new row, same IP, no correction on it.
            repo.savePrinter(PrinterDevice(id = "c-merge-new-$i", name = "Dev", ip = ip))

            val back = rowAt(newRepo(), ip)
            assertEquals("$label survives the merge", label, back.kindOverride)
            assertEquals("$label keeps its date", written.kindOverrideAt, back.kindOverrideAt)
            assertEquals("the stored row id is kept, not replaced by the scan's", "c-merge-$i", back.id)
            if (label == DeviceOverrides.NOT_A_PRINTER_LABEL) {
                assertTrue("not a printer stays not a printer", DeviceOverrides.isNotAPrinter(back))
                assertTrue(DeviceOverrides.hiddenFromPrinterLists(back))
                // The product behaviour that tripped the old fixture: the row is stored, and the printer list omits it.
                assertTrue("the printer list omits it", newRepo().printers.first().none { it.ip == ip })
            } else {
                // The label the repository derives from the correction, written out here rather
                // than asked of the engine: a JVM unit test has no libprinter_core, and the
                // label-to-band mapping is proven in Rust
                // (band_for_row_prefers_the_correction_then_the_stored_band). What this row asserts
                // is that the merge keeps the user's correction, not that the mapping works.
                assertEquals("the kind is the corrected band's label", label, back.deviceKind)
                assertFalse(DeviceOverrides.hiddenFromPrinterLists(back))
            }
        }
    }

    @Test
    fun aRefusedLabelWritesNothingAndSaysSo() = runBlocking {
        val ip = "10.51.24.40"
        val repo = newRepo()
        repo.savePrinter(PrinterDevice(id = "c-refuse", name = "Dev", ip = ip))
        for (bad in listOf("", "printer", "CONFIRMED_PRINTER", "طابعة")) {
            val reply = repo.setDeviceCorrection("c-refuse", bad)
            assertEquals(bad, false, reply["accepted"])
            assertEquals(bad, "LABEL_REFUSED", reply["error"])
        }
        val row = rowAt(newRepo(), ip)
        assertEquals("", row.kindOverride)
        assertEquals(0L, row.kindOverrideAt)
        assertNotNull(row)
    }
}
