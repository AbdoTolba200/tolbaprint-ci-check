package com.mtolba.printerhubpro.harness

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.flutter.BridgeErrors
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.printing.JobSettingsRefused
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * The bridge boundary for a refusal's facts: a JobSettingsRefused that names values reaches Dart as a
 * PlatformException whose details carry the map nested under "params", and one that names none arrives
 * with no details at all rather than an empty map.
 *
 * THIS TEST DEVIATES FROM THE HARNESS DOCTRINE ON PURPOSE, AND ON ONE CALL. FrontendChannelHarness spies a
 * real repository so every call still runs the real implementation, and that doctrine exists to stop a
 * fake standing in for the code under test. The code under test here is respondAsync's error envelope, not
 * the repository, and the real producer of this refusal cannot be reached on the JVM: JobSettingsRefused
 * is thrown only inside the submit path (PrinterRepository.kt 6936 and 6954), which refuses with
 * "No source selected" before either site when no print source session is set, and a session comes from
 * the Android file picker. So exactly one call, cancelJob, is made to return the failure the repository
 * itself returns. Nothing is replaced: the activity, the channel, the handler, respondAsync, the codec and
 * every other repository call are the production ones, and the refusal is the repository's own
 * Result.failure shape. A real path made to fail on purpose is not a fake standing in for real code.
 *
 * The reply is decoded by FrontendChannelHarness.invoke with StandardMethodCodec, so the map asserted below
 * is the map Dart receives, not the map Kotlin built. A details map that encodes wrong is the same as none.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RefusalParamsReachDartTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var harness: FrontendChannelHarness

    @Before
    fun setUp() {
        harness = FrontendChannelHarness.start(context)
    }

    @After
    fun tearDown() {
        FrontendChannelHarness.stop()
    }

    /**
     * The one deviation: the repository call this handler makes returns the refusal instead of a job.
     *
     * cancelJob is a suspend function on a spy, so it is stubbed inside the coroutine with the matcher
     * form the other suspend stubs in this suite use. The blocking helper stubbed nothing here: the real
     * cancelJob ran, found no job called [JOB_ID], and answered "Job not found", which BridgeErrors turns
     * into flutter_bridge_error - so the reply under test was never the refusal's.
     */
    private fun refuseCancelWith(error: Throwable) {
        runBlocking {
            // anyOrNull on both arguments on purpose: mockito-kotlin's any() does not match a null, and
            // cancelJob's reason is a defaulted parameter, so a matcher that misses the call the handler
            // makes leaves the real implementation answering instead of the stub.
            whenever(harness.repo.cancelJob(anyOrNull(), anyOrNull()))
                .thenReturn(Result.failure<PrintJob>(error))

            // The stub has to be in effect before the reply is asserted, and this line is what makes the
            // test establish that instead of assuming it. This test was order-sensitive once: on
            // 48487153220 attempt 1 the stub silently did not take, the real cancelJob ran, answered
            // "Job not found", and the failure surfaced three lines below as a code mismatch
            // (flutter_bridge_error where JOB_SETTINGS_REFUSED was expected) that reads like a product
            // bug. The same commit passed on attempt 2 with no push. Order-sensitive is not flaky: if this
            // goes red, read the answer printed here and find out why the stub did not take, do not
            // re-run it until it goes green.
            val answered = harness.repo.cancelJob(JOB_ID, REASON)
            check(answered.exceptionOrNull() === error) {
                "the stub did not take: cancelJob($JOB_ID, $REASON) answered $answered instead of the " +
                    "refusal this test installed. The handler would have been answered by the real " +
                    "repository, so the reply asserted below would not be the one this test set up."
            }
        }
    }

    private fun cancel() = harness.invoke(
        FlutterUiBridgeContract.METHOD_CANCEL_JOB,
        mapOf(FlutterUiBridgeContract.ARG_JOB_ID to JOB_ID, "reason" to REASON)
    )

    @Test
    fun `a refusal's params reach dart under params`() {
        refuseCancelWith(JobSettingsRefused("scaling", "SCALING_UNSUPPORTED", mapOf("mode" to "FIT")))

        val error = cancel() as FrontendChannelHarness.Reply.Error

        assertEquals(BridgeErrors.JOB_SETTINGS_REFUSED, error.code)
        assertEquals("SCALING_UNSUPPORTED", error.message)
        assertEquals(mapOf("params" to mapOf("mode" to "FIT")), error.details)
    }

    @Test
    fun `a refusal with no params reaches dart with no details`() {
        refuseCancelWith(JobSettingsRefused("copies", "COPIES_AT_LEAST_ONE"))

        val error = cancel() as FrontendChannelHarness.Reply.Error

        assertEquals(BridgeErrors.JOB_SETTINGS_REFUSED, error.code)
        assertNull("an empty map is not the same as none: the reply must carry no details at all", error.details)
    }

    private companion object {
        const val JOB_ID = "job-params"
        const val REASON = "user tapped cancel"
    }
}
