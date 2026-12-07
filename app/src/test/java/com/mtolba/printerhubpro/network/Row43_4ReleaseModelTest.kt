package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Row43_4ReleaseModelTest {
    @Test fun Row43_4PlainJobPrintsNow() {
        val o = ReleaseModel.describe(false, false, false, false, false, false, false)
        assertFalse(o.waitsForRelease); assertEquals("Will print now.", o.message)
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
