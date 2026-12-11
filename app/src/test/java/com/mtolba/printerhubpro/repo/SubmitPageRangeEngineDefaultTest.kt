package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.printing.CanonicalPreparedDocument
import com.mtolba.printerhubpro.printing.PrintExecutionPath
import com.mtolba.printerhubpro.printing.buildCanonicalPrintPlan
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import com.mtolba.printerhubpro.harness.SubmitOutcome
import com.mtolba.printerhubpro.harness.SubmitRoad

/**
 * The page-range seam in PrinterRepository.submitCanonicalPrintPlan has to stay a seam: the default
 * is the engine's answer, so a caller that passes nothing gets Rust, and an engine that is not
 * loaded is a failure rather than a plausible string.
 *
 * What this catches: a default that stops being RustNetBridge.effectivePageRange, whether by being
 * replaced with a Kotlin rule or by the parameter being dropped and the rule inlined. Without this
 * test the seam could become the only path and nothing would say so, because every caller that
 * passes a seam keeps working.
 *
 * It does not test the dedup rule itself. The rule's own tests are the engine's (Rust, page-range
 * tests), and this file asserts only which code the production path asks.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class SubmitPageRangeEngineDefaultTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun printer() = PrinterDevice(
        id = "p-page-range-default",
        name = "Page range default",
        ip = "127.0.0.1",
        rawSupported = true,
        rawPort = 1,
        connectionType = "LAN",
        status = "IDLE"
    )

    private fun payload() = PrintPayload(
        protocol = PrinterProtocol.RAW,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.UNKNOWN,
        quality = PrintQuality.UNKNOWN,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.AUTO,
        margins = "عادي"
    )

    /**
     * The production entry point, called exactly as production calls it: no seam argument. The engine
     * is made absent, so the only honest outcome is the engine's own absence, [DiscoveryChannelUnavailable].
     * A fallback that answered "All" here would print without the dedup rule and would pass every
     * test that hands in a seam.
     */
    @Test
    fun `submitting with no seam asks the engine for the page range`() = runBlocking {
        val previous = RustNetBridge.runtimeLoadedOverrideForTest
        RustNetBridge.runtimeLoadedOverrideForTest = false
        try {
            val printer = printer()
            val plan = buildCanonicalPrintPlan(
                printer = printer,
                selectedProtocol = PrinterProtocol.RAW,
                requestedPayload = payload(),
                executionPath = PrintExecutionPath.DIRECT_BACKEND,
                sourceUris = emptyList(),
                selectedPages = setOf(1, 2),
                totalPages = 2,
                pageRangeText = "All",
                preparedDocuments = listOf(
                    CanonicalPreparedDocument(
                        displayName = "default-range.pdf",
                        mimeType = "application/pdf",
                        sizeBytes = 1024,
                        pageCount = 2
                    )
                )
            )
            val repo = PrinterRepository(context)

            val outcome = SubmitRoad.drive { repo.submitCanonicalPrintPlan(printer, plan) }

            assertTrue(
                "with no seam the page range must come from the engine, so an absent engine is a " +
                    "failure and not a fallback value: $outcome",
                outcome is SubmitOutcome.NativeEngineMissing
            )
            // And it is a throw rather than a failed Result, which is what this road does when the engine is
            // absent. That distinction is why the harness carries `thrown`: it is a claim about the shape of
            // the answer, and a test that needs it can still make it.
            assertTrue(
                "expected the call to throw rather than answer a failed Result: $outcome",
                (outcome as SubmitOutcome.NativeEngineMissing).thrown
            )
        } finally {
            RustNetBridge.runtimeLoadedOverrideForTest = previous
        }
    }
}
