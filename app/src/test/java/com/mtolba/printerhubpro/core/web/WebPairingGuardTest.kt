package com.mtolba.printerhubpro.core.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPairingGuardTest {
    private var now = 1_000_000L
    private fun guard(perSource: Int = 5, perCode: Int = 10) = WebPairingGuard(
        clock = { now },
        maxFailuresPerSource = perSource,
        failureWindowMs = 60_000L,
        lockoutMs = 300_000L,
        maxFailuresPerCode = perCode
    )

    @Test fun `the Nth wrong code from one source locks that source and no other`() {
        val g = guard(perSource = 5)
        repeat(4) { assertFalse(g.recordFailure("10.0.0.5").lockedOut) }
        assertFalse(g.isLockedOut("10.0.0.5"))
        assertTrue(g.recordFailure("10.0.0.5").lockedOut)
        assertTrue(g.isLockedOut("10.0.0.5"))
        assertFalse(g.isLockedOut("10.0.0.6"))
    }

    @Test fun `a lockout ends after the lockout time and the source starts clean`() {
        val g = guard(perSource = 2)
        g.recordFailure("a"); g.recordFailure("a")
        assertTrue(g.isLockedOut("a"))
        now += 299_999L
        assertTrue(g.isLockedOut("a"))
        now += 1L
        assertFalse(g.isLockedOut("a"))
        assertFalse("one failure after a lockout must not lock again", g.recordFailure("a").lockedOut)
    }

    @Test fun `failures older than the window do not count towards a lockout`() {
        val g = guard(perSource = 5)
        repeat(4) { g.recordFailure("a") }
        now += 60_000L
        assertFalse(g.recordFailure("a").lockedOut)
        assertFalse(g.isLockedOut("a"))
    }

    @Test fun `the Nth failure on the current code from any sources tells the caller to replace the code`() {
        val g = guard(perSource = 100, perCode = 10)
        repeat(9) { i -> assertFalse(g.recordFailure(if (i % 2 == 0) "a" else "b").rotateCode) }
        assertTrue(g.recordFailure("a").rotateCode)
        assertFalse("the count starts again for the new code", g.recordFailure("a").rotateCode)
    }

    @Test fun `a right code clears that source's failures and the per-code count`() {
        val g = guard(perSource = 3, perCode = 3)
        g.recordFailure("a"); g.recordFailure("a")
        g.recordSuccess("a")
        assertFalse(g.recordFailure("a").lockedOut)
        assertFalse(g.recordFailure("a").rotateCode)
    }

    @Test fun `clear forgets every lockout`() {
        val g = guard(perSource = 1)
        g.recordFailure("a")
        assertTrue(g.isLockedOut("a"))
        g.clear()
        assertFalse(g.isLockedOut("a"))
    }

    @Test fun `codesMatch accepts only the identical code and never a blank one`() {
        assertTrue(WebPairingGuard.codesMatch("123456", "123456"))
        assertFalse(WebPairingGuard.codesMatch("123456", "123457"))
        assertFalse(WebPairingGuard.codesMatch("123456", "12345"))
        assertFalse(WebPairingGuard.codesMatch("123456", "1234567"))
        assertFalse(WebPairingGuard.codesMatch("", ""))
        assertEquals(false, WebPairingGuard.codesMatch("", "123456"))
    }
}
