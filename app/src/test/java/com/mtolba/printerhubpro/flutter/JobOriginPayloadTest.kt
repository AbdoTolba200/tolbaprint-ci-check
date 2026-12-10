package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.printing.JobOrigin
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The job's origin reaches the queue through the payload the host sends for every row, and a row that recorded
 * none sends an empty value rather than a guess.
 *
 * Written against the real signature; compiled and run by CI's Kotlin unit-test job. createdAt = 0 keeps the
 * payload's timestamp formatting out of a JVM test with no Android DateUtils.
 */
class JobOriginPayloadTest {

    private fun job(origin: String) = PrintJob(
        printerName = "Printer One",
        printerIp = "10.0.0.5",
        documentName = "doc.pdf",
        protocolUsed = "IPP",
        createdAt = 0L,
        origin = origin
    )

    @Test
    fun thePayloadCarriesTheOriginTheRowRecorded() {
        assertEquals(
            "print_service",
            FlutterUiBridgeMapper.jobFullSummary(job(JobOrigin.PRINT_SERVICE.wire))["origin"],
        )
        assertEquals("app", FlutterUiBridgeMapper.jobFullSummary(job(JobOrigin.APP.wire))["origin"])
    }

    @Test
    fun aRowThatRecordedNoOriginSaysNothingInsteadOfTheApp() {
        assertEquals("", FlutterUiBridgeMapper.jobFullSummary(job(""))["origin"])
    }
}
