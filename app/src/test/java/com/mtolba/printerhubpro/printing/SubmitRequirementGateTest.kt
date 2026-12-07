package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 8.47: the requirement named at pick time is checked again at submit, in the same words.
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class SubmitRequirementGateTest {

    @Test
    fun `a document that meets its requirements is not refused`() {
        assertNull(SubmitRequirementGate.refusal(emptyList()))
        assertNull(SubmitRequirementGate.refusal(FormatRequirements.unmetOn(DocumentTypeRouter.Kind.PDF, 21)))
    }

    @Test
    fun `a heic photo on an old phone is refused with the pick's own words`() {
        val unmet = FormatRequirements.unmetOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 24)
        val refusal = SubmitRequirementGate.refusal(unmet)

        assertEquals("REQUIREMENT_NOT_MET: ${unmet.single()}", refusal)
        assertTrue("the submit refusal must carry the pick message verbatim", refusal!!.contains(unmet.single()))
        assertTrue(refusal.contains("26"))
    }

    @Test
    fun `every unmet requirement is named, not just the first`() {
        val refusal = SubmitRequirementGate.refusal(listOf("first requirement", "second requirement"))
        assertTrue(refusal!!.startsWith(SubmitRequirementGate.CODE + ": "))
        assertTrue(refusal.contains("first requirement"))
        assertTrue(refusal.contains("second requirement"))
    }
}
