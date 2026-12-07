package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 51.20 — «كل تحقق له مهلة زمنية قصيرة وحد أقصى للمحاولات»: the short timeout is not just a value in
 * a constant object, it is the value the probe actually runs under.
 *
 * ProbeBudgetTest pins clampTimeout as a pure function and DiscoveryProbeGuardTests pins the attempt count.
 * What neither proves is the join between them: that ProbeRunner hands the block the clamped timeout rather
 * than whatever the caller asked for. That join is one line (DiscoveryProbeGuard.kt:109 -> the `block(timeout)`
 * call at :113) and until now nothing exercised it, so a caller asking for sixty seconds would have been
 * believed by every test in the tree.
 *
 * Mutation that turns this red: pass `timeoutMs` to the block instead of `timeout`, or drop the clamp line,
 * or clamp after the block has already run. Also red if the guard stops refusing before the block runs: a
 * refused probe must not reach the network at all.
 *
 * What this does NOT cover: that the transport underneath honours the number it is given (that is Rust and a
 * device), the attempt ceiling itself (DiscoveryProbeGuardTests:88 counts the calls), or the recorded duration
 * (Row51_20ProbeRecordsPersistedTests).
 */
class Row51_20ProbeTimeoutAppliedTest {

    private fun runner() = ProbeRunner({ 0L })

    /** A TLS read with no payload is the one request the guard allows unconditionally. */
    private fun readRequest() = ProbeRequest(ProbeKind.TLS_CERT_READ)

    @Test
    fun `a probe asking for a long wait runs under the ceiling instead`() {
        var seen = -1
        runner().run("dev-1", readRequest(), timeoutMs = 60_000) { timeout ->
            seen = timeout
            ProbeOutcome.Ok("")
        }
        assertEquals(
            "the probe must not wait longer than the budget allows, whatever the caller asked for",
            ProbeBudget.MAX_TIMEOUT_MS,
            seen
        )
    }

    @Test
    fun `a probe asking for no wait at all still runs under the floor`() {
        var seen = -1
        runner().run("dev-2", readRequest(), timeoutMs = 0) { timeout ->
            seen = timeout
            ProbeOutcome.Ok("")
        }
        assertEquals(
            "a reply cannot arrive below the floor, so the floor is what the probe gets",
            ProbeBudget.MIN_TIMEOUT_MS,
            seen
        )
    }

    @Test
    fun `a timeout inside the window reaches the probe unchanged`() {
        var seen = -1
        runner().run("dev-3", readRequest(), timeoutMs = 800) { timeout ->
            seen = timeout
            ProbeOutcome.Ok("")
        }
        assertEquals(800, seen)
    }

    @Test
    fun `a refused probe never reaches the network`() {
        var called = false
        val outcome = runner().run(
            "dev-4",
            ProbeRequest(ProbeKind.HTTP_READ, "body".toByteArray(), method = "POST"),
            timeoutMs = 800
        ) { _ ->
            called = true
            ProbeOutcome.Ok("")
        }

        assertFalse("a write must be refused before any byte is sent", called)
        assertTrue("the refusal is reported as a failure", outcome is ProbeOutcome.Failed)
    }
}
