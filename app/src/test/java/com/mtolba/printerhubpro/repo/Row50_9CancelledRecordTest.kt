package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.JobStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 50.9, the record half: a cancel that wins inside the hold window leaves one job row and one event
 * that say the user cancelled it and nothing was sent.
 *
 * What this file is for: the spec's acceptance criterion wants the cancel provable in the job record, and
 * a test of the registry only proves nothing was dispatched. This one reads the stored row back.
 *
 * Fails if the write stops happening, if the row is recorded as FAILED instead of CANCELED, if it claims a
 * truthful estimate or a printer as its source, or if the message stops saying nothing was sent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row50_9CancelledRecordTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun `a cancelled hold is recorded as cancelled, with an event that says nothing was sent`() {
        val repo = PrinterRepository(context)
        val job = runBlocking {
            repo.recordCancelledHold(
                printerName = "Office LaserJet",
                printerIp = "192.0.2.10",
                documentName = "report.pdf",
                protocolUsed = "IPP",
                printerId = "p1",
                traceId = "REQ_row50_9"
            )
        }

        val stored = runBlocking { AppDatabase.get(context).printJobDao().getById(job.id) }
        assertEquals(JobStatus.CANCELED.name, stored?.status)
        assertEquals(JobStatus.CANCELED.name, stored?.lifecycleState)
        // A cancel is never a failure: the user chose it.
        assertNotEquals(JobStatus.FAILED.name, stored?.status)
        assertEquals(PrinterRepository.STATUS_SOURCE_APP, stored?.statusSource)
        assertFalse(stored?.truthfulEstimate ?: true)
        assertEquals("REQ_row50_9", stored?.traceId)
        assertEquals("report.pdf", stored?.documentName)
        // The sentence has to say the thing that matters: nothing reached the printer.
        assertTrue(stored?.message.orEmpty().contains("لم يُرسل"))
        // A cancelled row carries no proof of output, so it can never satisfy a "confirmed print" query.
        assertEquals(0L, stored?.completedAt)

        val events = runBlocking {
            AppDatabase.get(context).historyDao().getJobEventsByJob(job.id, 10)
        }
        assertEquals(1, events.size)
        assertEquals(PrinterRepository.EVENT_CANCELLED_BY_USER, events.first().state)
        assertNotEquals(JobStatus.FAILED.name, events.first().state)
        assertTrue(events.first().message.contains("لم يُرسل"))
    }
}
