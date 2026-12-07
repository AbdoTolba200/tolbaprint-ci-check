package com.mtolba.printerhubpro.acceptance

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.printing.TransportDecisionPolicy
import com.mtolba.printerhubpro.printing.TransportPreviewPolicy
import com.mtolba.printerhubpro.printing.TransportReason
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Spec row 38.22: protocol limits are documented and shown - a plaintext-only transport is
 * shown as plaintext with the reason, and a transport that cannot report job state never has
 * its delivery shown as printed.
 *
 * The emulator test pins the preview/decision policy and the tracking vocabulary. The
 * hardware test reads the job row a real RAW or LPD print left behind.
 * Exact observation: docs/ACCEPTANCE_HARNESS.md, 38.22.
 *
 * Status: written, compiled and run by CI's androidtest job (run 47529121474, green: 20 tests, 0 failed, 9 skipped).
 */
@RunWith(AndroidJUnit4::class)
class Row38_22ProtocolLimitsShownTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val traceId = "acc3822" + System.currentTimeMillis().toString(36)

    @After
    fun cleanup() {
        JobTrackingEngine.clearSnapshot(traceId)
    }

    @Test
    fun plaintextTransportsAreShownAsPlaintextWithTheReason() {
        val preview = TransportPreviewPolicy.build(
            requested = PrinterProtocol.RAW,
            rawSequence = listOf(PrinterProtocol.RAW),
            ippEndpointEncrypted = null
        )
        assertEquals(PrinterProtocol.RAW, preview.resolved)
        assertEquals("RAW 9100 is plain TCP and is shown as such", false, preview.transportEncrypted)
        assertFalse(preview.fallbackAllowed)

        val decision = TransportDecisionPolicy.decide(
            preview,
            requestedByUser = false,
            encryptedOffered = false,
            certificateTrustable = null
        )
        assertNotNull(decision)
        assertEquals(false, decision!!.encrypted)
        assertEquals("the reason the app runs unencrypted is shown", TransportReason.ONLY_OFFERED, decision.reason)

        val map = decision.toBridgeMap()
        assertEquals(false, map["encrypted"])
        assertEquals("ONLY_OFFERED", map["reason"])
    }

    @Test
    fun deliveryWithoutPrinterEvidenceIsShownAsUnconfirmedNeverPrinted() {
        JobTrackingEngine.markTransportDeliveredEstimate(
            traceId,
            "RAW socket written; this protocol cannot report job state"
        )
        val snapshot = JobTrackingEngine.snapshot(traceId)
        assertNotNull(snapshot)
        assertEquals("handing bytes to a transport is not printing",
            JobStatus.UNKNOWN, snapshot!!.state)
        assertTrue("the unconfirmed state is flagged as an estimate", snapshot.truthfulEstimate)
    }

    @Ignore(
        "Requires a physical device, one real RAW-9100-only printer and one real IPP printer: " +
            "print the same one-page document to each. The IPP job reaches a printer-evidenced " +
            "state; the RAW job must not. See docs/ACCEPTANCE_HARNESS.md (38.22)."
    )
    @Test
    fun aRealRawJobNeverClaimsPrinterEvidence() = runBlocking {
        val db = AppDatabase.get(context)
        val jobs = db.printJobDao().getAllOnce()
        val rawJobs = jobs.filter {
            it.protocolUsed.startsWith("RAW") || it.protocolUsed.startsWith("LPD")
        }
        assertTrue("no RAW/LPD print recorded - drive the two prints first", rawJobs.isNotEmpty())
        rawJobs.forEach { job ->
            val claimedByPrinter =
                job.lifecycleState == JobStatus.COMPLETED.name &&
                    job.statusSource == JobTrackingEngine.SOURCE_PRINTER
            assertFalse(
                "a RAW/LPD job can never carry printer-evidenced completion: ${job.id}",
                claimedByPrinter
            )
        }
        Unit
    }
}
