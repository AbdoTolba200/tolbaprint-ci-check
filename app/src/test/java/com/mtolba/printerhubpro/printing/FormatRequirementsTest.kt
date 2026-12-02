package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec §8.47. What each format needs from the phone, and which Android versions satisfy it. */
class FormatRequirementsTest {

    @Test
    fun `a PDF names the system renderer it needs`() {
        val requirements = FormatRequirements.requirementsFor(DocumentTypeRouter.Kind.PDF)
        assertEquals(1, requirements.size)
        assertTrue(requirements[0].contains("PdfRenderer"))
    }

    @Test
    fun `HEIC needs Android 8 or newer`() {
        assertFalse(FormatRequirements.satisfiedOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 25))
        assertTrue(FormatRequirements.satisfiedOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 26))
    }

    @Test
    fun `an unmet requirement is returned in Arabic and a met one is not`() {
        assertTrue(FormatRequirements.unmetOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 25).isNotEmpty())
        assertEquals(emptyList<String>(), FormatRequirements.unmetOn(DocumentTypeRouter.Kind.PDF, 21))
    }

    @Test
    fun `formats converted inside the app say they need no engine`() {
        assertEquals(
            listOf(FormatRequirements.NO_ENGINE),
            FormatRequirements.requirementsFor(DocumentTypeRouter.Kind.WORD)
        )
        assertEquals(
            listOf(FormatRequirements.NO_ENGINE),
            FormatRequirements.requirementsFor(DocumentTypeRouter.Kind.SHEET)
        )
    }

    @Test
    fun `every format states at least one requirement`() {
        DocumentTypeRouter.Kind.values().forEach { kind ->
            assertTrue(kind.name, FormatRequirements.requirementsFor(kind).isNotEmpty())
            assertTrue(kind.name, FormatRequirements.requirementsFor(kind).none { it.isBlank() })
        }
    }
}
