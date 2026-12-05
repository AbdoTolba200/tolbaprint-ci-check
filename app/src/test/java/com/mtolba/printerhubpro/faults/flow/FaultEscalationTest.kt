package com.mtolba.printerhubpro.faults.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The escalation sequence, tested as a sequence: the first fix, then the next one, then the web, then the hand-off.
 *
 * The two properties that matter most are here as their own tests: a web fix is never offered while a local fix is
 * untried, and running out never resolves the fault.
 */
class FaultEscalationTest {

    private fun next(state: FaultEscalationState, event: FaultEscalationEvent) = FaultEscalation.next(state, event)

    @Test
    fun `a fault with local fixes starts on the record's own fix`() {
        val s = FaultEscalation.start(3)
        assertEquals(FaultStage.DB_STEPS, s.stage)
        assertEquals(0, s.localIndex)
        assertEquals(3, s.localCount)
        assertTrue(s.isOfferingFix)
        assertFalse(s.isResolved)
        assertFalse(s.isExhausted)
    }

    @Test
    fun `a fault with no local fix starts at the web lookup, not at an empty fix`() {
        val s = FaultEscalation.start(0)
        assertEquals(FaultStage.WEB_LOOKUP, s.stage)
        assertFalse(s.isOfferingFix)
        assertFalse(s.isResolved)
        assertFalse(s.isExhausted)
    }

    @Test
    fun `did not work walks the local fixes and only then asks the web`() {
        var s = FaultEscalation.start(3)
        s = next(s, FaultEscalationEvent.FixDidNotWork)
        assertEquals(FaultStage.OTHER_CANDIDATES, s.stage)
        assertEquals(1, s.localIndex)
        s = next(s, FaultEscalationEvent.FixDidNotWork)
        assertEquals(FaultStage.OTHER_CANDIDATES, s.stage)
        assertEquals(2, s.localIndex)
        // The third local fix is still on screen: the web is not offered yet.
        assertTrue(s.isOfferingFix)
        assertEquals(FaultStage.OTHER_CANDIDATES, s.stage)
        s = next(s, FaultEscalationEvent.FixDidNotWork)
        assertEquals(FaultStage.WEB_LOOKUP, s.stage)
        assertFalse(s.isOfferingFix)
    }

    @Test
    fun `a single local fix goes straight to the web lookup when it fails`() {
        val s = next(FaultEscalation.start(1), FaultEscalationEvent.FixDidNotWork)
        assertEquals(FaultStage.WEB_LOOKUP, s.stage)
    }

    @Test
    fun `a web fix found is offered as a web fix`() {
        var s = next(FaultEscalation.start(1), FaultEscalationEvent.FixDidNotWork)
        s = next(s, FaultEscalationEvent.WebLookupFinished(1))
        assertEquals(FaultStage.WEB, s.stage)
        assertEquals(0, s.webIndex)
        assertEquals(1, s.webCount)
        assertTrue(s.isOfferingFix)
        assertFalse(s.isResolved)
    }

    @Test
    fun `the web lookup finding nothing is a hand-off and not a fix`() {
        val s = next(next(FaultEscalation.start(1), FaultEscalationEvent.FixDidNotWork), FaultEscalationEvent.WebLookupFinished(0))
        assertEquals(FaultStage.HANDOFF, s.stage)
        assertEquals(HandoffReason.WEB_FOUND_NOTHING, s.handoffReason)
        assertTrue(s.isExhausted)
        assertFalse(s.isResolved)
        assertFalse(s.isOfferingFix)
    }

    @Test
    fun `no internet at the web step is a hand-off with its own reason`() {
        val s = next(next(FaultEscalation.start(1), FaultEscalationEvent.FixDidNotWork), FaultEscalationEvent.NoInternet)
        assertEquals(FaultStage.HANDOFF, s.stage)
        assertEquals(HandoffReason.NO_INTERNET, s.handoffReason)
        assertFalse(s.isResolved)
    }

    @Test
    fun `the last web fix failing ends the flow exhausted, never resolved`() {
        var s = next(FaultEscalation.start(1), FaultEscalationEvent.FixDidNotWork)
        s = next(s, FaultEscalationEvent.WebLookupFinished(2))
        s = next(s, FaultEscalationEvent.FixDidNotWork)
        assertEquals(FaultStage.WEB, s.stage)
        assertEquals(1, s.webIndex)
        s = next(s, FaultEscalationEvent.FixDidNotWork)
        assertEquals(FaultStage.HANDOFF, s.stage)
        assertEquals(HandoffReason.ALL_FIXES_TRIED, s.handoffReason)
        assertFalse(s.isResolved)
    }

    @Test
    fun `worked resolves from any stage that was showing a fix`() {
        assertEquals(FaultStage.RESOLVED, next(FaultEscalation.start(2), FaultEscalationEvent.FixWorked).stage)

        var s = next(FaultEscalation.start(2), FaultEscalationEvent.FixDidNotWork)
        assertEquals(FaultStage.RESOLVED, next(s, FaultEscalationEvent.FixWorked).stage)

        s = next(s, FaultEscalationEvent.FixDidNotWork)
        s = next(s, FaultEscalationEvent.WebLookupFinished(1))
        val web = next(s, FaultEscalationEvent.FixWorked)
        assertEquals(FaultStage.RESOLVED, web.stage)
        assertTrue(web.isResolved)
        assertNull(web.handoffReason)
    }

    @Test
    fun `a web lookup result that arrives while nothing is being looked up is ignored`() {
        // A stale lookup must not push a flow that never asked for it into a web fix.
        val s = next(FaultEscalation.start(2), FaultEscalationEvent.WebLookupFinished(1))
        assertEquals(FaultStage.DB_STEPS, s.stage)
        assertFalse(s.stage == FaultStage.WEB)
    }

    @Test
    fun `a late lookup result does not pull a resolved flow back to the web`() {
        val resolved = next(FaultEscalation.start(2), FaultEscalationEvent.FixWorked)
        val after = next(resolved, FaultEscalationEvent.WebLookupFinished(1))
        assertEquals(FaultStage.RESOLVED, after.stage)
        assertTrue(after.isResolved)
    }

    @Test
    fun `terminal states ignore every event`() {
        val resolved = next(FaultEscalation.start(1), FaultEscalationEvent.FixWorked)
        assertEquals(resolved, next(resolved, FaultEscalationEvent.FixDidNotWork))
        assertEquals(resolved, next(resolved, FaultEscalationEvent.NoInternet))

        val handoff = next(next(FaultEscalation.start(1), FaultEscalationEvent.FixDidNotWork), FaultEscalationEvent.NoInternet)
        assertEquals(handoff, next(handoff, FaultEscalationEvent.FixWorked))
        assertEquals(handoff, next(handoff, FaultEscalationEvent.FixDidNotWork))
        assertEquals(handoff, next(handoff, FaultEscalationEvent.WebLookupFinished(3)))
        assertFalse(handoff.isResolved)
    }

    @Test
    fun `the stage names are the ones the event row already stores`() {
        assertEquals("db_steps", FaultStage.DB_STEPS.entityStage())
        assertEquals("other_candidates", FaultStage.OTHER_CANDIDATES.entityStage())
        assertEquals("web", FaultStage.WEB_LOOKUP.entityStage())
        assertEquals("web", FaultStage.WEB.entityStage())
        assertEquals("handoff", FaultStage.HANDOFF.entityStage())
        assertEquals("resolved", FaultStage.RESOLVED.entityStage())
    }

    @Test
    fun `an attempt records the source of the fix that was on screen`() {
        val local = FaultEscalation.attempt(FaultEscalation.start(2), FaultAttemptOutcome.DID_NOT_WORK, 1_700_000_000_000L)!!
        assertEquals(FaultEscalation.SOURCE_VENDOR_DOC, local.source)
        assertEquals("did_not_work", local.outcome)
        assertEquals("local:0", local.stepRef)

        val webState = next(next(FaultEscalation.start(1), FaultEscalationEvent.FixDidNotWork), FaultEscalationEvent.WebLookupFinished(1))
        val web = FaultEscalation.attempt(webState, FaultAttemptOutcome.WORKED, 5L)!!
        assertEquals(FaultEscalation.SOURCE_WEB_UNCONFIRMED, web.source)
        assertEquals("worked", web.outcome)
        assertEquals("web:0", web.stepRef)
    }

    @Test
    fun `an answer about no fix on screen is not an attempt`() {
        assertNull(FaultEscalation.attempt(FaultEscalation.start(0), FaultAttemptOutcome.WORKED, 1L))
        val handoff = next(next(FaultEscalation.start(1), FaultEscalationEvent.FixDidNotWork), FaultEscalationEvent.NoInternet)
        assertNull(FaultEscalation.attempt(handoff, FaultAttemptOutcome.DID_NOT_WORK, 1L))
    }

    @Test
    fun `a state cannot claim a fix it does not have`() {
        var threw = false
        try {
            FaultEscalationState(FaultStage.DB_STEPS, localIndex = 2, localCount = 2)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue("an index past the last local fix must be refused", threw)
    }

    @Test
    fun `a hand-off without a reason is refused`() {
        var threw = false
        try {
            FaultEscalationState(FaultStage.HANDOFF)
        } catch (e: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }
}
