package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TraceIdRulesTest {

    @Test
    fun `plain ids are accepted`() {
        assertTrue(TraceIdRules.isValid("FLUTTER_1712345678_ab12cd34"))
        assertTrue(TraceIdRules.isValid("A"))
        assertTrue(TraceIdRules.isValid("a-b_c-9"))
    }

    @Test
    fun `empty, too long and unsafe ids are refused`() {
        assertFalse(TraceIdRules.isValid(""))
        assertFalse(TraceIdRules.isValid(null))
        assertFalse(TraceIdRules.isValid("a".repeat(65)))
        assertFalse(TraceIdRules.isValid("id with space"))
        assertFalse(TraceIdRules.isValid("id|printer"))
        assertFalse(TraceIdRules.isValid("id\n"))
        assertFalse(TraceIdRules.isValid("\u0663"))
    }

    @Test
    fun `sixty four characters is still fine`() {
        assertTrue(TraceIdRules.isValid("a".repeat(64)))
    }

    @Test
    fun `accept returns the id or null, never a rewritten one`() {
        assertEquals("abc-1", TraceIdRules.accept("abc-1"))
        assertNull(TraceIdRules.accept("abc 1"))
    }
}
