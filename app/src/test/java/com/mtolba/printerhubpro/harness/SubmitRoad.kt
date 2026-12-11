package com.mtolba.printerhubpro.harness

import com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable
import com.mtolba.printerhubpro.printing.JobSettingsRefused
import com.mtolba.printerhubpro.printing.isAppRefusal

/**
 * How a submit ended, for every test that drives one.
 *
 * Why this file exists. Three roads - `printFiles`, `submitCanonicalPrintPlan` and `printPreparedFiles` - carry
 * on past the gate a witness is usually about, and into the native discovery engine, which a JVM does not load.
 * The submit then throws [DiscoveryChannelUnavailable], and a witness that called the road bare failed on that
 * throw before it could say anything about the thing it exists to check. That happened twice in one morning, in
 * patch A's witnesses and again in 0068's, and the shape that used to show the answer - Row37_5, which wrapped
 * the call in runCatching - left the tree with the framework print path.
 *
 * So the answer is a value. [SubmitRoad.drive] catches whatever the call does, a thrown exception or a failed
 * Result (the repository answers both ways), and says which of four things happened. A test then asserts the one
 * it is about, and a negative can say both halves: the road died past the gate, and it did not die as a refusal.
 *
 * What a green on [SubmitOutcome.NativeEngineMissing] proves: the gate did not refuse this file. It does not
 * prove a job was submitted, and it does not prove a printer answered. It is not end-to-end, and no test may
 * quote it as if it were.
 */
sealed class SubmitOutcome<out T> {

    /** The call returned a value. */
    data class Ok<T>(val value: T) : SubmitOutcome<T>()

    /**
     * The app refused before sending: a document-identity refusal, an unreadable document, a job settings
     * refusal. This is the outcome a refusal witness asserts.
     */
    data class Refused(val error: Throwable, val thrown: Boolean) : SubmitOutcome<Nothing>()

    /**
     * The road went past the gate and the native discovery engine a JVM does not have is missing. [thrown] is
     * false when the repository answered with a failed Result instead of throwing, for the tests that are about
     * the shape of the answer rather than the answer.
     */
    data class NativeEngineMissing(val error: DiscoveryChannelUnavailable, val thrown: Boolean) : SubmitOutcome<Nothing>()

    /** Anything else that went wrong, which is neither a refusal nor the missing engine. */
    data class Failed(val error: Throwable, val thrown: Boolean) : SubmitOutcome<Nothing>()
}

object SubmitRoad {

    /**
     * Drives one submit and answers what happened. The block is the repository call itself, so a test still names
     * the road it drives and the arguments it drives it with; nothing here stands in for the road.
     */
    suspend fun <T> drive(block: suspend () -> Result<T>): SubmitOutcome<T> {
        val result = runCatching { block() }
        val thrown = result.isFailure
        val error = result.fold({ it.exceptionOrNull() }, { it })
        return when {
            error == null -> SubmitOutcome.Ok(result.getOrThrow().getOrThrow())
            error is DiscoveryChannelUnavailable -> SubmitOutcome.NativeEngineMissing(error, thrown)
            // The app's own rule first, then the settings refusal it does not cover: both are decisions this app
            // made before anything left, which is what "refused" means here.
            error.isAppRefusal() || error is JobSettingsRefused -> SubmitOutcome.Refused(error, thrown)
            else -> SubmitOutcome.Failed(error, thrown)
        }
    }
}
