package com.mtolba.printerhubpro.repo

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 4: a later capability read may correct an earlier one, but only when it is strictly better.
 *
 * The defect this covers: `stored.ifBlank { incoming }` kept the stored list whenever it was
 * non-blank, so a printer described by a poor first read stayed described that way for good.
 */
class CapabilityListMergeTest {

    @Test
    fun `an empty stored list takes the incoming one`() {
        assertEquals("A4,LETTER", CapabilityListMerge.merge("", listOf("A4", "LETTER")))
    }

    @Test
    fun `an empty incoming list never erases what is stored`() {
        assertEquals("A4", CapabilityListMerge.merge("A4", emptyList()))
    }

    @Test
    fun `a strictly wider incoming list replaces the stored one`() {
        assertEquals(
            "A4,LETTER,LEGAL",
            CapabilityListMerge.merge("A4,LETTER", listOf("A4", "LETTER", "LEGAL"))
        )
    }

    @Test
    fun `a narrower incoming list keeps the stored one`() {
        // A printer that stopped reporting LEGAL is not evidence that it lost the ability to print
        // legal: dropping a capability the user can still use is worse than keeping a quiet one.
        assertEquals("A4,LETTER,LEGAL", CapabilityListMerge.merge("A4,LETTER,LEGAL", listOf("A4")))
    }

    @Test
    fun `a different list of the same size keeps the stored one`() {
        assertEquals("A4,LETTER", CapabilityListMerge.merge("A4,LETTER", listOf("A4", "LEGAL")))
    }

    @Test
    fun `the same list in a different order or with duplicates keeps the stored bytes`() {
        assertEquals("A4,LETTER", CapabilityListMerge.merge("A4,LETTER", listOf("LETTER", "A4", "A4")))
    }

    @Test
    fun `the incoming order is kept when it wins`() {
        assertEquals(
            "LEGAL,A4,LETTER",
            CapabilityListMerge.merge("A4", listOf("LEGAL", "A4", "LETTER"))
        )
    }
}
