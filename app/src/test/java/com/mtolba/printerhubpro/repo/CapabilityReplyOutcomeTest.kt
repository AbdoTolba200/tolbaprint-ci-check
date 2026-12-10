package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.printing.CapabilityConfidence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 6.3: a capability query's per-source outcome has to survive the reply and the row, so that a
 * source that answered and a source that failed are different stored records rather than the same
 * silence. Both replies below are synthetic and built here, which is the only place the two cases can
 * be built side by side.
 */
class CapabilityReplyOutcomeTest {

    private val failed = """
        {
          "ok": true,
          "firmwareVersion": null,
          "protocolsUsed": [],
          "errors": ["IPP: connection refused"],
          "sources": [
            {"source": "IPP", "queried": true, "claims": 0, "note": "connection refused"},
            {"source": "PPD", "queried": false, "claims": 0, "note": "the printer advertised no PPD"}
          ]
        }
    """.trimIndent()

    private val answered = """
        {
          "ok": true,
          "firmwareVersion": null,
          "protocolsUsed": ["IPP"],
          "errors": [],
          "sources": [
            {"source": "IPP", "queried": true, "claims": 12, "note": ""},
            {"source": "PPD", "queried": false, "claims": 0, "note": "the printer advertised no PPD"}
          ]
        }
    """.trimIndent()

    private val storedBefore = """{"sourceProtocols":["IPP"],"confidence":0.9}"""

    @Test
    fun a_failed_source_and_an_answering_source_store_different_records() {
        val failedRecord = CapabilityReplyOutcome.merge(storedBefore, failed)!!
        val answeredRecord = CapabilityReplyOutcome.merge(storedBefore, answered)!!

        assertNotEquals(failedRecord, answeredRecord)

        // Each record says what its own source produced, and the reader sees the difference.
        val failedSeen = CapabilityConfidence.sourcesIn(failedRecord)
        val answeredSeen = CapabilityConfidence.sourcesIn(answeredRecord)
        assertEquals("connection refused", failedSeen.first { it.source == "IPP" }.note)
        assertEquals(0, failedSeen.first { it.source == "IPP" }.claims)
        assertEquals(12, answeredSeen.first { it.source == "IPP" }.claims)
        assertTrue(answeredSeen.first { it.source == "IPP" }.note.isEmpty())

        // The source that was never queried says so in both, and is not turned into a failure.
        assertFalse(failedSeen.first { it.source == "PPD" }.queried)
        assertFalse(answeredSeen.first { it.source == "PPD" }.queried)
    }

    @Test
    fun the_stored_record_keeps_what_the_row_already_had() {
        val record = CapabilityReplyOutcome.merge(storedBefore, answered)!!
        assertTrue(record.contains("sourceProtocols"))
        assertTrue(CapabilityConfidence.sourcesIn(record).isNotEmpty())
    }

    @Test
    fun a_reply_without_sources_writes_nothing() {
        assertNull(CapabilityReplyOutcome.merge(storedBefore, """{"ok":false,"error":"timed out"}"""))
        assertNull(CapabilityReplyOutcome.merge(storedBefore, "not json"))
    }
}
