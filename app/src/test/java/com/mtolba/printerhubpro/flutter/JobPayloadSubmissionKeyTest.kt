package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 50.45: the job payload carries the key the job was journaled under, and never invents one.
 *
 * The failure block opens the recovery plan with this value, so an empty or substituted key would either hide a
 * plan that exists or open a plan belonging to another job.
 *
 * Written against the real signatures; compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class JobPayloadSubmissionKeyTest {

    private fun job(key: String) = PrintJob(
        printerName = "Printer One",
        printerIp = "10.0.0.5",
        documentName = "doc.pdf",
        protocolUsed = "IPP",
        // 0 keeps the payload's timestamp formatting out of a JVM test that has no Android DateUtils.
        createdAt = 0L,
        submissionKey = key
    )

    @Test
    fun thePayloadCarriesTheKeyTheJobWasJournaledUnder() {
        assertEquals("key-1", FlutterUiBridgeMapper.jobFullSummary(job("key-1"))["submissionKey"])
        // Diag job route: the two new keys ride the same payload (job() has no printerId and createdAt 0).
        assertEquals(listOf(null, 0L), FlutterUiBridgeMapper.jobFullSummary(job("key-1")).let { listOf(it["printerId"], it["createdAtMs"]) })
    }

    @Test
    fun aRowThatRecordedNoKeySaysSoInsteadOfBorrowingOne() {
        // Empty stays empty across the bridge: the surface then offers nothing rather than opening a plan
        // that may belong to another job.
        assertEquals("", FlutterUiBridgeMapper.jobFullSummary(job(""))["submissionKey"])
    }
}
