package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 50.84: the capability cleanup was a read-then-write over whole rows.
 *
 * It read every printer, built cleaned copies and wrote them all back with upsertMany - an
 * @Insert(onConflict = REPLACE) - so any write that landed between the read and the write was reverted
 * without a word: the row written back carried the fields the cleanup had read before the change.
 *
 * The cleanup is now one UPDATE whose condition travels in the WHERE clause and whose SET list names only the
 * seven capability lists and the sync stamp, so there is no read to be stale and no gap to interleave in.
 *
 * This test holds that shape to what it promises, and it forces the interleaving rather than racing it. A
 * test that let two coroutines compete for the database would report which one won on that run, not what the
 * code does. The seam runs the other writer's call at the one moment that used to matter: immediately before
 * the cleanup writes.
 *
 * It goes red if anyone puts a whole-row rewrite back around that seam, which is the only way the defect can
 * return.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row50_84PurgeDoesNotRevertAWriteTest {

    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()

    private fun context() = InstrumentationRegistry.getInstrumentation().targetContext

    /** A row the cleanup does change: the printer said it cannot do this, and the row carries lists anyway. */
    private fun clearedRow(id: String, ip: String) = PrinterDevice(
        id = id,
        name = "Before the cleanup ran",
        ip = ip,
        ippSupported = true,
        supportedPaperSources = "AUTO,TRAY1",
        supportedColorModes = "MONO,COLOR",
        capabilityTruth = CapabilityAvailability.UNSUPPORTED.name
    )

    @Test
    fun aWriteThatLandsWhileTheCleanupIsRunningIsNotThrownAway() = runBlocking {
        val repo = PrinterRepository(context())
        repo.awaitColdStartPassForTest()
        repo.upsertPrinterRaw(clearedRow(id = "p-purge-a", ip = "10.31.2.21"))

        // The other writer, at the moment the cleanup is about to write: the user renames the printer, or a
        // discovery pass rewrites it. The name is a column the cleanup does not own, so nothing about the
        // cleanup's own job justifies reverting it.
        var otherWriterRan = false
        repo.purgeBetweenReadAndWriteForTest = {
            otherWriterRan = true
            val current = repo.printers.first().first { it.id == "p-purge-a" }
            repo.upsertPrinterRaw(current.copy(name = "Renamed while the cleanup ran"))
        }

        repo.runUnconfirmedCapabilityPurgeForTest()

        assertTrue(
            "test precondition: the other writer ran before the cleanup wrote",
            otherWriterRan
        )
        val row = repo.printers.first().first { it.id == "p-purge-a" }
        assertEquals(
            "the name written while the cleanup was running is still the name on the row",
            "Renamed while the cleanup ran",
            row.name
        )
        assertEquals(
            "and the cleanup still did its own job on the columns it owns",
            "",
            row.supportedColorModes
        )
    }
}
