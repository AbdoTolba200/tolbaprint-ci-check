package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Rows 43.2/43.5 (store half): values kept per trace id, refused when unusable, bounded, cleared. Sending is covered by the bridge and CI integration, not here. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
class Row43_2JobAccountingStoreTest {
    @Test fun storesTrimmedPairPerTraceId() {
        val s = JobAccountingStore()
        assertTrue(s.put("t1", " acct-7 ", "u42"))
        assertEquals(JobAccountingStore.Entry("acct-7", "u42"), s.peek("t1"))
        assertNull(s.peek("t2"))
        s.clear("t1"); assertNull(s.peek("t1"))
    }

    @Test fun blankOrControlOrTooLongIsRefusedAndStoresNothing() {
        val s = JobAccountingStore()
        assertEquals("ACCOUNT_ID_INVALID", s.validate("", "u"))
        assertEquals("ACCOUNTING_USER_ID_INVALID", s.validate("a", "  "))
        assertEquals("ACCOUNT_ID_INVALID", s.validate("a\nb", "u"))
        assertEquals("ACCOUNT_ID_INVALID", s.validate("x".repeat(256), "u"))
        assertNull(s.validate("x".repeat(255), "u"))
        assertFalse(s.put("t", "", "u")); assertNull(s.peek("t"))
        assertFalse(s.put("", "a", "u"))
    }

    @Test fun keepsOnlyTheNewestEntries() {
        val s = JobAccountingStore(maxEntries = 2)
        s.put("1", "a", "u"); s.put("2", "a", "u"); s.put("3", "a", "u")
        assertNull(s.peek("1")); assertTrue(s.peek("3") != null)
    }

    @Test fun ignoredNoticeSaysTheJobIsNotAccounted() = assertTrue(JobAccountingStore.IGNORED_NOTICE.contains("not accounted"))
}
