package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Row43_4ReleaseModelTest {
    @Test fun Row43_4PlainJobPrintsNow() {
        val o = ReleaseModel.describe(false, false, false, false, false, false, false)
        assertFalse(o.waitsForRelease)
        // Copy changed after gate run 48218091749: the card must not say a print is happening before the send
        // is attempted, because that send can still be refused. The test still asserts the same fact - a plain
        // job is not held - and the sentence it asserts is the one the screen shows.
        assertEquals("Not held at the printer: it prints when the send is accepted.", o.message)
    }
    @Test fun Row43_4HeldJobWithoutPinNamesThePin() {
        val o = ReleaseModel.describe(true, true, false, false, false, false, false)
        assertEquals(listOf(ReleaseModel.Field.PIN), o.missing); assertFalse(o.waitsForRelease)
    }
    @Test fun Row43_4HeldJobWithPinWaits() {
        assertTrue(
            ReleaseModel.describe(
                true, true, false, false, true, false, false, holdValues = listOf("indefinite")
            ).waitsForRelease
        )
    }
    @Test fun Row43_4UndeclaredReleaseIsNeverAssumed() {
        val o = ReleaseModel.describe(true, false, false, false, true, false, false)
        assertFalse(o.waitsForRelease); assertTrue(o.message.contains("does not say"))
    }
    @Test fun Row43_4AccountingFieldsRequiredOnlyWhenDeclared() {
        assertEquals(2, ReleaseModel.describe(false, false, true, true, false, false, false).missing.size)
        assertTrue(ReleaseModel.describe(false, false, false, true, false, false, false).missing.isEmpty())
    }
}
