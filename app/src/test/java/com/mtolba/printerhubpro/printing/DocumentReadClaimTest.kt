package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §8.46 with §8.18. The expected claims are written here by hand: a photo that decoded is a
 * photo, a photo that did not decode is text, and the claim must change, not just the note.
 */
class DocumentReadClaimTest {

    private fun read(degraded: Boolean) = DocumentReadResult(
        facts = DocumentFacts(totalPages = 1),
        notes = listOf("تعذّر فكّ الصورة على هذا الجهاز."),
        label = "صورة",
        degraded = degraded
    )

    @Test
    fun `a decoded image is still claimed whole`() {
        assertEquals(Fidelity.WHOLE, read(false).claimFor(DocumentTypeRouter.Kind.IMAGE).fidelity)
    }

    @Test
    fun `a failed decode is claimed as text, not as the image it was named as`() {
        val claim = read(true).claimFor(DocumentTypeRouter.Kind.IMAGE)
        assertEquals(Fidelity.TEXT_ONLY, claim.fidelity)
        assertTrue(claim.note.isNotBlank())
    }

    @Test
    fun `a failed pdf read is not claimed whole either`() {
        assertEquals(Fidelity.TEXT_ONLY, read(true).claimFor(DocumentTypeRouter.Kind.PDF).fidelity)
    }

    @Test
    fun `an undegraded read keeps the format's own claim`() {
        assertEquals(Fidelity.TEXT_ONLY, read(false).claimFor(DocumentTypeRouter.Kind.WORD).fidelity)
        assertEquals(Fidelity.NONE, read(false).claimFor(DocumentTypeRouter.Kind.UNKNOWN).fidelity)
    }
}
