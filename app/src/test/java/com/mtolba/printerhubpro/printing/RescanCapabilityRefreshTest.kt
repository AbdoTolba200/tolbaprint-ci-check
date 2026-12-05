package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The capability half of a user-triggered rescan: it runs when the user asks, it runs at most once, it does not run while
 * a job for that printer is in flight, and a failed query never fails the rescan.
 */
class RescanCapabilityRefreshTest {

    private fun job(printerId: String?, status: JobStatus) = PrintJob(
        printerId = printerId,
        printerName = "HP LaserJet Pro M404dn",
        printerIp = "192.168.1.20",
        documentName = "test page",
        protocolUsed = "IPP",
        status = status.name
    )

    private fun answered(replyOk: Boolean = true, firmware: String? = "1.2.3") =
        CapabilityRefresh.Outcome(replyOk = replyOk, storedFirmwareVersion = firmware, error = null)

    @Test fun aJobInFlightSkipsTheRefresh() = runBlocking {
        var calls = 0
        val result = RescanCapabilityRefresh.run("p1", listOf(job("p1", JobStatus.PRINTING))) {
            calls++
            answered()
        }
        assertEquals("the query must not run under a printing job", 0, calls)
        assertFalse(result.attempted)
        assertEquals(RescanCapabilityRefresh.SKIPPED_JOB_IN_FLIGHT, result.skipped)
    }

    @Test fun everyInFlightStatusSkipsTheRefresh() = runBlocking {
        for (status in RescanCapabilityRefresh.inFlightStatuses) {
            var calls = 0
            val result = RescanCapabilityRefresh.run("p1", listOf(job("p1", JobStatus.valueOf(status)))) {
                calls++
                answered()
            }
            assertEquals("$status must skip", 0, calls)
            assertEquals(RescanCapabilityRefresh.SKIPPED_JOB_IN_FLIGHT, result.skipped)
        }
        assertEquals(
            setOf("QUEUED", "PENDING", "SUBMITTED", "SPOOLING", "PRINTING", "UNKNOWN"),
            RescanCapabilityRefresh.inFlightStatuses
        )
    }

    @Test fun terminalJobsDoNotSkipTheRefresh() = runBlocking {
        for (status in listOf(JobStatus.COMPLETED, JobStatus.SUCCESS, JobStatus.FAILED, JobStatus.CANCELED)) {
            var calls = 0
            val result = RescanCapabilityRefresh.run("p1", listOf(job("p1", status))) {
                calls++
                answered()
            }
            assertEquals("$status must not skip", 1, calls)
            assertTrue(result.attempted)
            assertNull(result.skipped)
        }
        var calls = 0
        RescanCapabilityRefresh.run("p1", emptyList()) {
            calls++
            answered()
        }
        assertEquals("no jobs at all still refreshes", 1, calls)
    }

    @Test fun anotherPrintersJobDoesNotSkip() = runBlocking {
        var calls = 0
        val result = RescanCapabilityRefresh.run("p1", listOf(job("p2", JobStatus.PRINTING))) {
            calls++
            answered()
        }
        assertEquals(1, calls)
        assertTrue(result.attempted)
        assertNull(result.skipped)
    }

    @Test fun theQueryIsCalledOnceAndItsAnswerIsReported() = runBlocking {
        var calls = 0
        var askedAbout = ""
        val result = RescanCapabilityRefresh.run("p1", emptyList()) { id ->
            calls++
            askedAbout = id
            answered(replyOk = true, firmware = "9.9.9")
        }
        assertEquals(1, calls)
        assertEquals("p1", askedAbout)
        assertTrue(result.attempted)
        assertTrue(result.replyOk)
        assertEquals("9.9.9", result.firmwareVersion)
        assertNull(result.error)
    }

    @Test fun aFailedQueryIsReportedAndDoesNotFailTheRescan() = runBlocking {
        val result = RescanCapabilityRefresh.run("p1", emptyList()) {
            throw IllegalStateException("native bridge refused")
        }
        assertTrue(result.attempted)
        assertFalse(result.replyOk)
        assertEquals("native bridge refused", result.error)
    }

    @Test fun aPrinterThatIsNoLongerSavedIsReported() = runBlocking {
        val result = RescanCapabilityRefresh.run("gone", emptyList()) { null }
        assertTrue(result.attempted)
        assertEquals(RescanCapabilityRefresh.PRINTER_NOT_SAVED, result.error)
    }

    @Test fun theRescanHandlerCallsTheRefreshOnce() {
        val candidates = listOf(
            "src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt",
            "app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt"
        )
        val file = candidates.map(::File).first { it.exists() }
        val text = file.readText(Charsets.UTF_8)
        val marker = "METHOD_RESCAN_PRINTER ->"
        val start = text.indexOf(marker)
        assertTrue("the rescan handler is in the bridge", start >= 0)
        val rest = text.substring(start + marker.length)
        val next = rest.indexOf("FlutterUiBridgeContract.METHOD_")
        val block = if (next >= 0) rest.substring(0, next) else rest
        assertEquals(
            "the rescan handler calls the capability refresh exactly once",
            1,
            Regex("""RescanCapabilityRefresh\.run\(""").findAll(block).count()
        )
        assertTrue("the rescan reply carries the refresh outcome", block.contains("capabilityRefresh"))
    }
}
