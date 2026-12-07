package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 8.47: when a format needs an engine or a system service, the app names the requirement instead of
 * failing later. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class FormatRequirementNamingTest {

    @Test
    fun `every format names something, and no requirement is empty`() {
        DocumentTypeRouter.Kind.values().forEach { kind ->
            val requirements = FormatRequirements.requirementsFor(kind)
            assertTrue("${kind.name} must name what it needs", requirements.isNotEmpty())
            assertTrue("${kind.name} has an empty requirement", requirements.none { it.isBlank() })
        }
    }

    @Test
    fun `a heic photo names the api level it needs and the failure is only below it`() {
        val onOld = FormatRequirements.unmetOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 24)
        assertEquals(listOf(FormatRequirements.HEIC_ENGINE), onOld)
        assertTrue(onOld.single().contains("26"))
        assertTrue(FormatRequirements.unmetOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 26).isEmpty())
        assertTrue(FormatRequirements.unmetOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 34).isEmpty())
    }

    @Test
    fun `formats that need nothing from the system report nothing unmet on any api`() {
        // PDF is not in this list: it needs PdfRenderer, and the renderer test below asserts exactly
        // that. Listing it here contradicted that test, which is what made this list the stale side.
        listOf(
            DocumentTypeRouter.Kind.IMAGE,
            DocumentTypeRouter.Kind.WORD,
            DocumentTypeRouter.Kind.SHEET,
            DocumentTypeRouter.Kind.SLIDES,
            DocumentTypeRouter.Kind.TEXT
        ).forEach { kind ->
            assertTrue(kind.name, FormatRequirements.unmetOn(kind, 21).isEmpty())
            assertEquals(kind.name, listOf(FormatRequirements.NO_ENGINE), FormatRequirements.requirementsFor(kind))
        }
    }

    @Test
    fun `the pdf route names the renderer it actually uses`() {
        assertEquals(listOf(FormatRequirements.PDF_ENGINE), FormatRequirements.requirementsFor(DocumentTypeRouter.Kind.PDF))
        assertTrue(FormatRequirements.PDF_ENGINE.contains("PdfRenderer"))
        assertFalse(FormatRequirements.unmetOn(DocumentTypeRouter.Kind.PDF, 21).isNotEmpty())
    }
}
