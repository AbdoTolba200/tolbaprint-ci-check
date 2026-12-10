package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 50.19, the provenance half: "every phrase in the summary is traceable to an attribute whose source is
 * known and its verification time".
 *
 * The host used to answer that with two words chosen by whether a sync time was recorded: a live query, or
 * saved. That says when a value arrived, not where it came from, and it never separated the two live
 * sources: an IPP attribute query and a PPD fetched from the device have both been in the production path
 * for as long as the rule has existed, and under it both came out as the same word, so the label never said
 * which of them a value came from. The capability JSON records which sources contributed
 * (sourceProtocols, from the Rust provenance model, where PPD and IPP are separate sources with separate
 * authority), so the label names them.
 *
 * This is the case the row asks for: the same value arriving once from each source, and the provenance
 * reading differently.
 */
class Row50_19ProvenanceNamesItsSourceTest {

    private fun printer(json: String, syncedAt: Long = 1_700_000_000_000L) = PrinterDevice(
        id = "p-prov",
        name = "Office",
        ip = "10.0.0.1",
        ippSupported = true,
        supportedPaperSizes = "A4",
        supportedColorModes = "MONO,COLOR",
        capabilityTruth = "AVAILABLE",
        lastCapabilitiesSync = syncedAt,
        capabilitiesJson = json
    )

    /** The source the sizes attribute carries, which is the phrase the summary would use. */
    private fun sourceOf(json: String, syncedAt: Long = 1_700_000_000_000L): String =
        CapabilityConfidence.buildAttributes(CapabilityInputs.from(printer(json, syncedAt)))
            .first { it.key == "supportedPaperSizes" }
            .source

    @Test
    fun theSameValueFromIppAndFromPpdDoesNotReadTheSame() {
        val fromIpp = sourceOf("""{"sourceProtocols":["IPP"]}""")
        val fromPpd = sourceOf("""{"sourceProtocols":["PPD"]}""")

        assertEquals("استعلام مباشر (IPP)", fromIpp)
        assertEquals("استعلام مباشر (PPD)", fromPpd)
        assertNotEquals(
            "two different sources must not render as one provenance",
            fromIpp,
            fromPpd
        )
        assertTrue("the PPD read names PPD, not just 'live'", fromPpd.contains("PPD"))
        assertTrue("the IPP read names IPP", fromIpp.contains("IPP"))
    }

    @Test
    fun aSnapshotTwoSourcesContributedToNamesBoth() {
        val both = sourceOf("""{"sourceProtocols":["PPD","IPP"]}""")
        assertTrue("the PPD contribution is named", both.contains("PPD"))
        assertTrue("and the IPP one", both.contains("IPP"))
    }

    @Test
    fun aRowThatRecordedNoSourceKeepsTheOldWord() {
        assertEquals(
            "a row written before the field existed still says what it can",
            CapabilityConfidence.SOURCE_LIVE_QUERY,
            sourceOf("{}")
        )
        assertEquals(
            "and an unsynced row still reads as saved",
            CapabilityConfidence.SOURCE_SAVED,
            sourceOf("{}", syncedAt = 0L)
        )
    }

    @Test
    fun theVerificationTimeIsUnchangedAndStillComesFromTheSyncStamp() {
        val attribute = CapabilityConfidence.buildAttributes(
            CapabilityInputs.from(printer("""{"sourceProtocols":["PPD"]}"""))
        ).first { it.key == "supportedPaperSizes" }
        assertEquals(
            "the day a phrase was verified is the sync stamp, never invented",
            1_700_000_000_000L,
            attribute.lastVerifiedAt
        )
    }
}
