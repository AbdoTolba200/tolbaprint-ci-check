package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Spec 8.21: Fit and Fill are both modes the user can pick when the printer reports them.
 *
 * The transport has always known how to send print-scaling=fill (TransportOwnership maps "fill" to "fill"), but the
 * capability reader dropped the keyword. So a printer that reported only fill offered no scaling picker at all, and
 * one that reported fit and fill offered only fit. These tests hold the reader to the transport's vocabulary.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class ScalingVocabularyTest {

    private fun json(vararg keywords: String): String =
        "{\"ippScalingKeywordsReported\":[" + keywords.joinToString(",") { "\"" + it + "\"" } + "]}"

    @Test
    fun `fill is a mode the engine can name`() {
        assertEquals(listOf("fill"), IppLayoutCapabilities.mapScalings(listOf("fill")))
    }

    @Test
    fun `every keyword the printer reported that the engine can name survives`() {
        assertEquals(
            listOf("fit", "fill", "actual"),
            IppLayoutCapabilities.mapScalings(listOf("fit", "auto-fit", "fill", "none", "auto"))
        )
    }

    @Test
    fun `a printer that reports only fill offers fill instead of no picker`() {
        assertEquals(setOf("fill"), IppLayoutCapabilities.storedScalings(json("fill")))
        assertEquals(OptionAvailability.LIMITED, resolveScalingSupport(json("fill"), isIpp = true))
    }

    @Test
    fun `fit and fill together offer both`() {
        assertEquals(setOf("fit", "fill"), IppLayoutCapabilities.storedScalings(json("fill", "fit")))
        assertEquals(OptionAvailability.LIMITED, resolveScalingSupport(json("fill", "fit"), isIpp = true))
    }

    @Test
    fun `actual alone is a printer that cannot scale, not a choice`() {
        assertEquals(setOf("actual"), IppLayoutCapabilities.storedScalings(json("none")))
        assertEquals(OptionAvailability.UNSUPPORTED, resolveScalingSupport(json("none"), isIpp = true))
    }

    @Test
    fun `auto alone is still not evidence of any mode`() {
        assertNull(IppLayoutCapabilities.mapScalings(listOf("auto")))
        assertEquals(OptionAvailability.UNKNOWN, resolveScalingSupport(json("auto"), isIpp = true))
    }

    @Test
    fun `no evidence stays unknown, and a non-IPP path is never asked`() {
        assertNull(IppLayoutCapabilities.storedScalings("{}"))
        assertEquals(OptionAvailability.UNKNOWN, resolveScalingSupport("{}", isIpp = true))
        assertEquals(OptionAvailability.UNKNOWN, resolveScalingSupport(json("fit"), isIpp = false))
    }
}
