package com.mtolba.printerhubpro.nativecore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 43.3. These run on the JVM against the JSON the Rust side returns, so the mapping is checked
 * without a printer and without loading the native library.
 *
 * The distinction that matters for the screen: a printer holding nothing and a query that failed are
 * both "no jobs to show", and only one of them is the truth. [RustNetBridge.HeldJobsResult.ok] keeps
 * them apart.
 */
class PullPrintBridgeTest {

    @Test fun heldJobsAreMappedWithTheirReasons() {
        val result = RustNetBridge.parseHeldJobs(
            """
            {
              "ok": true, "operation": "Get-Jobs", "classification": "Success", "reason": "",
              "error": "", "endpointUrl": "ipp://10.0.0.5:631/ipp/print", "printerUri": "ipp://10.0.0.5:631/ipp/print",
              "ippStatusCode": 0, "ippStatusText": "successful-ok", "outcome": "success",
              "jobs": [
                {"jobId": 12, "jobName": "TolbaPrint-A4.pdf", "jobState": "pending-held",
                 "jobStateReasons": ["job-hold-until-specified"], "jobHoldUntil": "indefinite",
                 "user": "ahmed", "sizeKOctets": 240},
                {"jobId": 13, "jobName": "Report.docx", "jobState": "pending-held",
                 "jobStateReasons": [], "jobHoldUntil": "indefinite", "user": "sara", "sizeKOctets": 88}
              ]
            }
            """.trimIndent()
        )

        assertTrue(result.ok)
        assertEquals(2, result.jobs.size)
        assertEquals(12, result.jobs[0].jobId)
        assertEquals("TolbaPrint-A4.pdf", result.jobs[0].jobName)
        assertEquals("pending-held", result.jobs[0].jobState)
        assertEquals(listOf("job-hold-until-specified"), result.jobs[0].jobStateReasons)
        assertEquals("indefinite", result.jobs[0].jobHoldUntil)
        assertEquals("ahmed", result.jobs[0].user)
        assertEquals(240, result.jobs[0].sizeKOctets)
        assertEquals("success", result.outcome)
    }

    @Test fun aPrinterHoldingNothingIsOkWithNoJobs() {
        val result = RustNetBridge.parseHeldJobs(
            """{"ok": true, "operation": "Get-Jobs", "classification": "Success", "jobs": []}"""
        )

        assertTrue(result.ok)
        assertTrue(result.jobs.isEmpty())
    }

    @Test fun aFailedQueryIsNeverAnEmptyList() {
        val result = RustNetBridge.parseHeldJobs(
            """{"ok": false, "operation": "Get-Jobs", "classification": "Unreachable",
                "reason": "connection refused", "error": "transport", "outcome": "failed", "jobs": []}"""
        )

        assertFalse(result.ok)
        assertEquals("Unreachable", result.classification)
        assertEquals("connection refused", result.reason)
        assertTrue(result.jobs.isEmpty())
    }

    @Test fun malformedPayloadIsReportedNotSwallowed() {
        val result = RustNetBridge.parseHeldJobs("not json at all")

        assertFalse(result.ok)
        assertTrue(result.error.isNotEmpty())
        assertEquals("Unsupported", result.classification)
        assertTrue(result.jobs.isEmpty())
    }

    @Test fun pullPrintSupportIsReadFromTheAnnouncedAttributes() {
        val support = RustNetBridge.parsePullPrintSupport(
            """{"pullPrintSupported": true, "pinReleaseSupported": true}"""
        )

        assertTrue(support.pullPrintSupported)
        assertTrue(support.pinReleaseSupported)
        assertFalse(support.malformed)
    }

    @Test fun aPrinterThatAnnouncesNeitherIsNotSupported() {
        val support = RustNetBridge.parsePullPrintSupport(
            """{"pullPrintSupported": false, "pinReleaseSupported": false}"""
        )

        assertFalse(support.pullPrintSupported)
        assertFalse(support.pinReleaseSupported)
        assertFalse(support.malformed)
    }

    @Test fun unreadableSupportAnswerIsUnknownNotNo() {
        val support = RustNetBridge.parsePullPrintSupport("")

        assertTrue(support.malformed)
        assertFalse(support.pullPrintSupported)
        assertFalse(support.pinReleaseSupported)
    }
}
