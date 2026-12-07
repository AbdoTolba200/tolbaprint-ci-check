package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.printing.PrintJobQueue
import com.mtolba.printerhubpro.repo.ProbeFreezeRules.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Row 34.13 / 33.6 wiring rule. Not covered: the monitor loop itself and a real unreachable printer. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class Row34_13ProbeFreezeRulesTest {
    @Test fun noAnswerFreezesAPrinterThatIsNotFrozen() {
        assertEquals(Action.FREEZE, ProbeFreezeRules.decide(false, null))
    }

    @Test fun anAnswerReleasesOnlyItsOwnFreeze() {
        assertEquals(Action.UNFREEZE, ProbeFreezeRules.decide(true, ProbeFreezeRules.REASON))
        assertEquals(Action.NONE, ProbeFreezeRules.decide(true, "the last job's outcome is unknown"))
        assertEquals(Action.NONE, ProbeFreezeRules.decide(true, "user stopped it"))
        assertEquals(Action.NONE, ProbeFreezeRules.decide(true, null))
    }

    @Test fun anAlreadyFrozenPrinterIsNotFrozenAgainAndKeepsItsFirstReason() {
        assertEquals(Action.NONE, ProbeFreezeRules.decide(false, "user stopped it"))
        assertEquals(Action.NONE, ProbeFreezeRules.decide(false, ProbeFreezeRules.REASON))
    }

    @Test fun theRulesDriveTheRealQueueAndOtherPrintersAreUnaffected() {
        val q = PrintJobQueue()
        q.enqueue("a", "p1"); q.enqueue("b", "p2")
        assertEquals(Action.FREEZE, ProbeFreezeRules.decide(false, q.freezeReason("p1")))
        assertTrue(q.freezePrinter("p1", ProbeFreezeRules.REASON))
        assertEquals(null, q.takeNext("p1"))
        assertEquals("b", q.takeNext("p2")?.id)
        assertEquals(Action.UNFREEZE, ProbeFreezeRules.decide(true, q.freezeReason("p1")))
        assertTrue(q.unfreezePrinter("p1"))
        assertFalse(q.isPrinterFrozen("p1"))
        assertEquals("a", q.takeNext("p1")?.id)
    }
}
