package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.JobCancelMessages
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.resolveAutoProtocol
import com.mtolba.printerhubpro.model.resolveRequestedProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 10.3: the engine carries every component the row names, and the job state model is the ten states.
 * Naming a component here is a compile-time proof that it exists: deleting one breaks this test
 * before it can break a screen. The "never resend a job whose send is unconfirmed" clause is
 * enforced in Rust and proven there by ipp.rs a_key_whose_attempt_is_unknown_blocks_the_same_printer.
 */
class Row10_3EngineComponentsTest {

    @Test
    fun everyComponentTheRowNamesIsInTheEngine() {
        val components: List<Any> = listOf(
            // Protocol Selection
            PrinterDevice::resolveAutoProtocol,
            PrinterDevice::resolveRequestedProtocol,
            // Capability Validation
            ::resolveCapabilityState,
            // Print Job Preparation
            PrintJobArgs::class,
            // Document Conversion
            DocxTextExtractor::class,
            ArticlePdfRenderer::class,
            HeicToJpegConverter::class,
            // Job Submission: the repository and the bridge are the submit path; there is no controller class.
            // Retry Policy
            RetryGatePolicy::class,
            // Duplicate Submission Protection (the Rust gate is the enforcement; this is its journal)
            JobCheckpointJournal::class,
            // Error Classification
            PrintErrorClassifier::class,
            // Job Tracking
            JobTrackingEngine::class,
            // Cancellation Support
            JobCancelMessages::class,
            // Job State Model
            JobStateModel::class
        )
        assertEquals(13, components.size)
        assertTrue(components.none { it.toString().isBlank() })
    }

    /**
     * 10.3's list names a job-submission component this build no longer has. PrintFlowController went with
     * the framework print path (0068), and the list above is the thirteen that survive. The loss is an
     * assertion rather than a comment on purpose: the day a class of that name is back on the classpath,
     * the row has to be restated instead of quietly over-counting thirteen as the whole engine.
     *
     * What this does not prove: that the repository is a good submission component, only that the one the
     * row named is gone and the count still describes what is there.
     */
    @Test
    fun theSubmissionComponentTheRowNamesIsGoneWithTheFrameworkPath() {
        val looked = runCatching { Class.forName("com.mtolba.printerhubpro.printing.PrintFlowController") }
        assertTrue(
            "PrintFlowController is on the classpath again - restate 10.3's list against it",
            looked.exceptionOrNull() is ClassNotFoundException
        )
    }

    @Test
    fun theJobStateModelCarriesTheTenStatesTheRowLists() {
        assertEquals(
            listOf(
                "PREPARING", "QUEUED", "SENDING", "TRANSPORT_ACCEPTED", "PRINTER_ACCEPTED",
                "PRINTING", "COMPLETED", "FAILED", "CANCELLED", "UNKNOWN"
            ),
            JobPhase.entries.map { it.name }
        )
    }
}
