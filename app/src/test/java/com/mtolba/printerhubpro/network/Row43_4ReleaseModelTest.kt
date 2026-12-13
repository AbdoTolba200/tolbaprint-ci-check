package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Row43_4ReleaseModelTest {
    @Test fun Row43_4PlainJobPrintsNow() {
        val o = ReleaseModel.describe(false, false, false, false, false, false, false)
        assertFalse(o.hold == ReleaseModel.HoldState.WAITING)
        // Copy changed after gate run 48218091749: the card must not say a print is happening before the send
        // is attempted, because that send can still be refused. The test still asserts the same fact - a plain
        // job is not held - and the sentence it asserts is the one the screen shows.
        assertEquals(ReleaseModel.Reason.NOT_HELD, o.message)
    }
    @Test fun Row43_4HeldJobWithoutPinNamesThePin() {
        val o = ReleaseModel.describe(true, true, false, false, false, false, false)
        assertEquals(listOf(ReleaseModel.Field.PIN), o.missing); assertFalse(o.hold == ReleaseModel.HoldState.WAITING)
    }
    @Test fun Row43_4HeldJobWithPinWaits() {
        assertTrue(
            ReleaseModel.describe(
                true, true, false, false, true, false, false, holdValues = listOf("indefinite")
            ).hold == ReleaseModel.HoldState.WAITING
        )
    }
    @Test fun Row43_4UndeclaredReleaseIsNeverAssumed() {
        val o = ReleaseModel.describe(true, false, false, false, true, false, false)
        assertFalse(o.hold == ReleaseModel.HoldState.WAITING); assertEquals(ReleaseModel.Reason.NO_HELD_RELEASE_SUPPORT, o.message)
    }
    /**
     * 51.87: one hold field, three states, and the cause travels with the refusal.
     *
     * What it would catch: the two booleans coming back - a job that is refused being readable as a job
     * that waits, which is the confusion the row exists to stop - and a refusal with no cause, which
     * leaves the screen unable to say why.
     */
    @Test fun Row51_87TheHoldIsOneStateAndARefusalCarriesItsCause() {
        val waiting = ReleaseModel.describe(true, true, false, false, true, false, false, holdValues = listOf("indefinite"))
        assertEquals(ReleaseModel.HoldState.WAITING, waiting.hold)
        assertEquals("waiting", waiting.hold?.wire)
        assertEquals(ReleaseModel.Reason.WILL_HOLD, waiting.message)

        val needsDecision = ReleaseModel.describe(true, true, false, false, false, false, false)
        assertEquals(ReleaseModel.HoldState.NEEDS_DECISION, needsDecision.hold)
        assertEquals("needsDecision", needsDecision.hold?.wire)
        assertEquals("the decision the person has to make is named", listOf(ReleaseModel.Field.PIN), needsDecision.missing)

        val refused = ReleaseModel.describe(true, false, false, false, true, false, false)
        assertEquals(ReleaseModel.HoldState.REFUSED, refused.hold)
        assertEquals("refused", refused.hold?.wire)
        assertEquals("a refusal always carries its cause", ReleaseModel.Reason.NO_HELD_RELEASE_SUPPORT, refused.message)

        assertEquals("not a held job is an absence, not a fourth state", null, ReleaseModel.describe(false, false, false, false, false, false, false).hold)
    }

    @Test fun Row43_4AccountingFieldsRequiredOnlyWhenDeclared() {
        assertEquals(2, ReleaseModel.describe(false, false, true, true, false, false, false).missing.size)
        assertTrue(ReleaseModel.describe(false, false, false, true, false, false, false).missing.isEmpty())
    }
}
