package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Row 8.47: every format names what it needs, and only a real unmet need is reported. */
class Row8_47AllKindsRequirementsTest {
    @Test
    fun everyKindStatesItsRequirementsInWords() {
        DocumentTypeRouter.Kind.values().forEach { kind ->
            val reqs = FormatRequirements.requirementsFor(kind)
            assertTrue(kind.name, reqs.isNotEmpty() && reqs.all { it.isNotBlank() })
        }
    }

    @Test
    fun onlyHeicHasAnUnmetRequirementAndOnlyBelowApi26() {
        DocumentTypeRouter.Kind.values().forEach { kind ->
            val low = FormatRequirements.unmetOn(kind, 21)
            if (kind == DocumentTypeRouter.Kind.HEIC_IMAGE) assertEquals(listOf(FormatRequirements.HEIC_ENGINE), low)
            else assertTrue(kind.name, low.isEmpty())
            assertTrue(FormatRequirements.unmetOn(kind, 26).isEmpty())
        }
    }

    @Test
    fun officeFormatsSayNoExternalEngineIsUsed() {
        assertEquals(listOf(FormatRequirements.NO_ENGINE), FormatRequirements.requirementsFor(DocumentTypeRouter.Kind.SHEET))
    }
}
