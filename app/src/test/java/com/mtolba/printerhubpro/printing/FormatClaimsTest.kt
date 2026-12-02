package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §8.46. The claim for each format is written out here by hand from what the app really prints:
 * a PDF or a photo comes out looking like itself, a .docx comes out as text, and an unnamed file is
 * not claimed at all.
 */
class FormatClaimsTest {

    @Test
    fun `a PDF is claimed whole with nothing to apologise for`() {
        val claim = FormatClaims.claimFor(DocumentTypeRouter.Kind.PDF)
        assertEquals(Fidelity.WHOLE, claim.fidelity)
        assertEquals("", claim.note)
        assertTrue(claim.printable)
    }

    @Test
    fun `a photo is claimed whole`() {
        assertEquals(Fidelity.WHOLE, FormatClaims.claimFor(DocumentTypeRouter.Kind.IMAGE).fidelity)
    }

    @Test
    fun `a Word document is claimed as text only and says what it loses`() {
        val claim = FormatClaims.claimFor(DocumentTypeRouter.Kind.WORD)
        assertEquals(Fidelity.TEXT_ONLY, claim.fidelity)
        assertTrue(claim.note.isNotEmpty())
    }

    @Test
    fun `an unnamed file is not claimed at all`() {
        val claim = FormatClaims.claimFor(DocumentTypeRouter.Kind.UNKNOWN)
        assertEquals(Fidelity.NONE, claim.fidelity)
        assertFalse(claim.printable)
    }

    @Test
    fun `a media file is not claimed as printable content`() {
        assertEquals(Fidelity.NONE, FormatClaims.claimFor(DocumentTypeRouter.Kind.MEDIA).fidelity)
    }

    @Test
    fun `every office and text format is claimed as text only`() {
        val textOnly = listOf(
            DocumentTypeRouter.Kind.WORD,
            DocumentTypeRouter.Kind.SHEET,
            DocumentTypeRouter.Kind.SLIDES,
            DocumentTypeRouter.Kind.OPEN_DOCUMENT,
            DocumentTypeRouter.Kind.RTF,
            DocumentTypeRouter.Kind.HTML,
            DocumentTypeRouter.Kind.TEXT,
            DocumentTypeRouter.Kind.EPUB,
            DocumentTypeRouter.Kind.ARCHIVE,
            DocumentTypeRouter.Kind.SVG_IMAGE,
            DocumentTypeRouter.Kind.TIFF_IMAGE,
            DocumentTypeRouter.Kind.HEIC_IMAGE
        )
        textOnly.forEach { kind ->
            assertEquals(kind.name, Fidelity.TEXT_ONLY, FormatClaims.claimFor(kind).fidelity)
        }
    }

    @Test
    fun `no format is claimed whole while carrying a limitation`() {
        assertTrue(FormatClaims.claimsAreHonest())
    }
}
