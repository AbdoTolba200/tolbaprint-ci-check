package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 8.31/8.32: the claim follows the file, not only its kind, where the caller holds the file.
 *
 * FormatClaims.claimFor(kind) can only answer for a kind, so a .doc came back as TEXT_ONLY - the same
 * promise the verdict used to make for a file the send path refuses. The label is now decided where the
 * name and the first bytes are in hand (DocumentFactsReader.read) and carried on DocumentReadResult, so
 * the claim on a read says NONE for a legacy binary and names why. Callers that hold no file keep the
 * kind claim, which is what claimsAreHonest() checks.
 *
 * Written, not compiled, not run.
 */
class LegacyClaimTest {

    private val docLabel = "مستند Word قديم (DOC)"

    @Test
    fun `a claim with a legacy label is none and carries the verdict sentence`() {
        val claim = FormatClaims.claimFor(DocumentTypeRouter.Kind.WORD, docLabel)
        assertEquals(Fidelity.NONE, claim.fidelity)
        assertFalse(claim.printable)
        assertEquals(SourceFormatPolicy.legacyBinaryNote(docLabel), claim.note)
        assertTrue(claim.note.contains("لا يمكن قراءة"))
    }

    @Test
    fun `a claim without a label keeps the kind claim`() {
        val claim = FormatClaims.claimFor(DocumentTypeRouter.Kind.WORD)
        assertEquals(Fidelity.TEXT_ONLY, claim.fidelity)
        assertEquals(SourceFormatPolicy.noteFor(DocumentTypeRouter.Kind.WORD), claim.note)
    }

    @Test
    fun `a read result carries its label through to the claim`() {
        val legacy = DocumentReadResult(
            facts = DocumentFacts(totalPages = null),
            notes = emptyList(),
            legacyBinaryLabel = docLabel
        )
        assertEquals(Fidelity.NONE, legacy.claimFor(DocumentTypeRouter.Kind.WORD).fidelity)
        // A modern document has no label, so its claim is the one it always had.
        val modern = DocumentReadResult(facts = DocumentFacts(totalPages = null), notes = emptyList())
        assertEquals(Fidelity.TEXT_ONLY, modern.claimFor(DocumentTypeRouter.Kind.WORD).fidelity)
        assertEquals(SourceFormatPolicy.noteFor(DocumentTypeRouter.Kind.WORD), modern.claimFor(DocumentTypeRouter.Kind.WORD).note)
    }

    @Test
    fun `every format that is claimed whole still has nothing to apologise for`() {
        assertTrue(FormatClaims.claimsAreHonest())
    }
}
