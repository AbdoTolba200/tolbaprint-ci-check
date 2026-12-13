package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.network.ReleaseModel.Field
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rows 43.1, 43.2, 43.4 and the pure half of 43.5: what the printer declared, and what the app says about a job
 * (prints now, waits for release, which fields are missing). NOT covered and NOT claimed:
 * - 43.2/43.5 sending job-account-id and job-accounting-user-id: RustNetBridge.IppJobOptions carries only the
 *   PIN and hold-until, so the accounting fields never leave the app. Needs a native/bridge change.
 * - the screen (43.4 host), pull printing / print-management link (43.3, see report), a real releasing printer.
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row43ReleaseModelTest {
    // 51.66/51.72: the job-password answer is the engine's, so these rows go in with a stated answer. null is the
    // answer a printer that never said gives, and it is the one these tests default to.
    private fun d(vararg a: Pair<String, String>) = ReleaseCapabilities.from(a.toList(), passwordAnswer = { null })

    @Test fun nothingDeclaredMeansNothingAssumed() {
        val x = d()
        assertEquals(ReleaseCapabilities.Declared(false, false, false), x)
        assertFalse(x.accounting)
    }

    @Test fun releaseIsDeclaredByAHoldingValueOrByTheEnginesPasswordAnswer() {
        assertTrue(d("job-hold-until-supported" to "no-hold,indefinite").release)
        assertFalse(d("job-hold-until-supported" to "no-hold").release)
        assertFalse(d("job-hold-until-supported" to "no-hold-never").release)
        // 51.66/51.72: a row that names job-password-supported no longer decides release here. The answer is the
        // engine's, and a printer that never gave one declares no release on the strength of its own row text.
        assertFalse(d("job-password-supported" to "255").release)
        assertFalse(d("job-password-length-supported" to "4-1020").release)
        val rows = listOf("job-password-supported" to "255")
        assertTrue(ReleaseCapabilities.from(rows, passwordAnswer = { true }).release)
        assertFalse(ReleaseCapabilities.from(rows, passwordAnswer = { false }).release)
        assertFalse(ReleaseCapabilities.from(rows, passwordAnswer = { null }).release)
    }

    @Test fun accountingNeedsBothFieldsDeclared() {
        val both = d("job-creation-attributes-supported" to "copies,job-account-id,job-accounting-user-id")
        assertTrue(both.accountId); assertTrue(both.accountingUserId); assertTrue(both.accounting)
        val one = d("job-creation-attributes-supported" to "job-account-id")
        assertTrue(one.accountId); assertFalse(one.accountingUserId); assertFalse(one.accounting)
        assertTrue(d("job-account-id-supported" to "true", "job-accounting-user-id-supported" to "true").accounting)
    }

    @Test fun aHeldJobOnAPrinterThatDoesNotDeclareReleaseIsNotHeld() {
        val o = ReleaseModel.describe(true, false, false, false, true, false, false)
        assertFalse(o.hold == ReleaseModel.HoldState.WAITING)
        // 51.72: the host answers with a key and the screen words it, so this asserts the key, not a sentence.
        assertEquals(ReleaseModel.Reason.NO_HELD_RELEASE_SUPPORT, o.message)
    }

    @Test fun aHeldJobNeedsAPinAndSaysSo() {
        val o = ReleaseModel.describe(true, true, false, false, false, false, false)
        assertEquals(listOf(Field.PIN), o.missing)
        assertFalse(o.hold == ReleaseModel.HoldState.WAITING)
        assertEquals(ReleaseModel.Reason.NEEDS_FIELDS, o.message)
        // 43.2: a PIN alone only waits on a printer that said it takes one. Before this the rule
        // was "the printer declares release", which never said which mechanism would hold the job.
        val ok = ReleaseModel.describe(
            true, true, false, false, true, false, false, holdValues = listOf("indefinite")
        )
        assertTrue(ok.hold == ReleaseModel.HoldState.WAITING)
        assertEquals("indefinite", ok.holdUntil)
        assertEquals(ReleaseModel.Reason.WILL_HOLD, ok.message)
    }

    @Test fun accountingFieldsAreRequiredOnlyWhenTheyAreRequiredAndDeclared() {
        val missing = ReleaseModel.describe(false, false, true, true, false, false, false)
        assertEquals(listOf(Field.ACCOUNT_ID, Field.ACCOUNTING_USER_ID), missing.missing)
        val notDeclared = ReleaseModel.describe(false, false, false, true, false, false, false)
        assertTrue(notDeclared.missing.isEmpty())
        val full = ReleaseModel.describe(false, false, true, true, false, true, true)
        assertEquals(ReleaseModel.Reason.NOT_HELD, full.message)
        assertFalse(full.hold == ReleaseModel.HoldState.WAITING)
    }

    @Test fun theMechanismDecidesWhetherTheJobReallyWaits() {
        // 43.2: "indefinite" is the only keyword that waits for a release, and it is sent only when
        // the printer listed it.
        val indefinite = ReleaseModel.describe(
            true, true, false, false, true, false, false, holdValues = listOf("indefinite")
        )
        assertTrue(indefinite.hold == ReleaseModel.HoldState.WAITING)
        assertFalse(indefinite.hold == ReleaseModel.HoldState.REFUSED)
        // A printer that only offers a PIN still holds a job, by the PIN alone.
        val pinOnly = ReleaseModel.describe(
            true, true, false, false, true, false, false, passwordSupported = true
        )
        assertTrue(pinOnly.hold == ReleaseModel.HoldState.WAITING)
        assertEquals("", pinOnly.holdUntil)
        // "night" is a hold that prints on a timer, so it is not a release.
        val nightOnly = ReleaseModel.describe(
            true, true, false, false, true, false, false, holdValues = listOf("night")
        )
        assertFalse(nightOnly.hold == ReleaseModel.HoldState.WAITING)
        assertTrue(nightOnly.hold == ReleaseModel.HoldState.REFUSED)
    }

    @Test fun pinAndAccountingTogether() {
        val o = ReleaseModel.describe(true, true, true, true, false, false, true)
        assertEquals(listOf(Field.PIN, Field.ACCOUNT_ID), o.missing)
        val all = ReleaseModel.describe(
            true, true, true, true, true, true, true, holdValues = listOf("indefinite")
        )
        assertTrue(all.hold == ReleaseModel.HoldState.WAITING); assertTrue(all.missing.isEmpty())
    }
}
