package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The vocabulary a refused send carries: one reason key, and every blocking finding named with its own values.
 *
 * The first test is the one that keeps the table honest - a code PrintCompatibility can produce with no entry
 * here is a finding the message layer would have to guess at, and the test fails by code name rather than by
 * count.
 */
class RowSubmitRefusalVocabularyTest {

    private val settings = PrintSettings(
        printerName = "P",
        trayName = "Tray 9",
        mediaSize = "A4",
        mediaType = "عادي",
        colour = PrintColour.COLOUR,
        quality = PrintQuality.NORMAL,
        duplex = true,
        finishing = "staple",
        copies = 5
    )

    private val caps = PrinterCaps(
        mediaSizes = listOf("A5", "Letter"),
        colour = false,
        duplex = false,
        finishings = emptySet(),
        trays = listOf("Tray 1", "Tray 2"),
        maxCopies = 2
    )

    private val facts = DocumentFacts(totalPages = 3, pageSizes = listOf("A5"), colourPages = 2)

    /** Every code the checker can produce has an entry, so no finding is ever a code the message layer cannot name. */
    @Test
    fun everyCodePrintCompatibilityCanProduceHasAnEntry() {
        val all = PrintCompatibility.check(settings, caps, facts).map { it.code } +
            PrintCompatibility.check(
                settings.copy(colour = PrintColour.MONO),
                PrinterCaps(),
                facts
            ).map { it.code }
        assertTrue("the case list triggers most of them", all.size >= 6)
        val missing = all.filterNot { it in SubmitRefusalVocabulary.PARAMS.keys }
        assertEquals("codes with no vocabulary entry", emptyList<String>(), missing)
    }

    /** The blocking set in the table is exactly the blocking codes the checker can produce. */
    @Test
    fun theBlockingSetMatchesWhatTheCheckerCanRefuseOn() {
        val produced = PrintCompatibility.check(settings, caps, facts).filter { it.blocking }.map { it.code }.toSet()
        assertEquals(SubmitRefusalVocabulary.BLOCKING, produced)
    }

    /** Every documented value for a code is present, and nothing else is. */
    @Test
    fun aSizeRefusalCarriesTheRequestedSizeAndTheOnesThePrinterListed() {
        val findings = PrintCompatibility.check(settings, caps, facts)
        val params = SubmitRefusalVocabulary.params(findings, settings, caps, facts)
        val sizeIndex = SubmitRefusalVocabulary.codesIn(params).indexOf("MEDIA_SIZE_UNSUPPORTED")
        assertTrue("the size refusal is named", sizeIndex >= 0)
        val values = SubmitRefusalVocabulary.valuesIn(params, sizeIndex)
        assertEquals(setOf("mediaSize", "supportedMediaSizes"), values.keys)
        assertEquals("A4", values["mediaSize"])
        assertEquals("A5,Letter", values["supportedMediaSizes"])
    }

    /** A printer that listed no sizes carries no list - absence, never an empty placeholder. */
    @Test
    fun aPrinterThatListedNoSizesCarriesNoListAtAll() {
        val noList = caps.copy(mediaSizes = emptyList())
        val findings = PrintCompatibility.check(settings, noList, facts)
        val params = SubmitRefusalVocabulary.params(findings, settings, noList, facts)
        val index = SubmitRefusalVocabulary.codesIn(params).indexOf("MEDIA_SIZE_UNSUPPORTED")
        val values = SubmitRefusalVocabulary.valuesIn(params, index)
        assertEquals(setOf("mediaSize"), values.keys)
        assertFalse(values.containsKey("supportedMediaSizes"))
    }

    /** A copies refusal carries both numbers as machine values, so the message layer never parses prose. */
    @Test
    fun aCopiesRefusalCarriesBothNumbers() {
        val findings = PrintCompatibility.check(settings, caps, facts)
        val params = SubmitRefusalVocabulary.params(findings, settings, caps, facts)
        val index = SubmitRefusalVocabulary.codesIn(params).indexOf("COPIES_ABOVE_LIMIT")
        val values = SubmitRefusalVocabulary.valuesIn(params, index)
        assertEquals("2", values["max"])
        assertEquals("5", values["requested"])
    }

    /** Every blocking finding is named, not just the first, and each keeps its own values. */
    @Test
    fun everyBlockingFindingIsNamedAndEachKeepsItsOwnValues() {
        val findings = PrintCompatibility.check(settings, caps, facts)
        val params = SubmitRefusalVocabulary.params(findings, settings, caps, facts)
        val codes = SubmitRefusalVocabulary.codesIn(params)
        assertEquals(findings.count { it.blocking }.toString(), params["findingCount"])
        assertTrue("more than one blocking finding", codes.size > 1)
        assertEquals(findings.filter { it.blocking }.map { it.code }, codes)
        assertEquals("A4", SubmitRefusalVocabulary.valuesIn(params, codes.indexOf("MEDIA_SIZE_UNSUPPORTED"))["mediaSize"])
        assertEquals("Tray 9", SubmitRefusalVocabulary.valuesIn(params, codes.indexOf("TRAY_UNKNOWN"))["tray"])
    }

    /** A capability refusal carries nothing, because the code is the whole finding. */
    @Test
    fun aCapabilityRefusalCarriesNoValues() {
        val findings = PrintCompatibility.check(settings, caps, facts)
        val params = SubmitRefusalVocabulary.params(findings, settings, caps, facts)
        val index = SubmitRefusalVocabulary.codesIn(params).indexOf("DUPLEX_UNSUPPORTED")
        assertTrue(index >= 0)
        assertEquals(emptyMap<String, String>(), SubmitRefusalVocabulary.valuesIn(params, index))
    }

    /** A warning is not a refusal: nothing blocking means no refusal at all. */
    @Test
    fun warningsAloneProduceNoRefusal() {
        val mono = settings.copy(colour = PrintColour.MONO)
        assertNull(SubmitRefusalVocabulary.refusal(mono, PrinterCaps(), facts))
        val refusal = SubmitRefusalVocabulary.refusal(settings, caps, facts)
        assertEquals(SubmitRefusalVocabulary.REASON, refusal?.get("reason"))
        assertTrue(refusal?.get("params") is Map<*, *>)
    }

    /** The reason key obeys the grammar every other key in this lane obeys. */
    @Test
    fun theReasonKeyObeysTheKeyGrammar() {
        val key = SubmitRefusalVocabulary.REASON
        assertTrue("uppercase A-Z, 0-9 and single underscores", Regex("^[A-Z0-9]+(_[A-Z0-9]+)*$").matches(key))
        assertFalse("no double underscore", key.contains("__"))
        assertFalse("no colon", key.contains(":"))
        assertFalse("no space", key.contains(" "))
    }
}
