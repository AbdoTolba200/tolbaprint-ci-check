package com.mtolba.printerhubpro.repo

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * One identity for a submitted job.
 *
 * Gate run 48239775713 printed the document (Print-Job accepted id=100, successful-ok) and the app's own
 * record never said so: the IPP tracking record was keyed by the transport's submission id while the job
 * row was keyed by a fresh JOB_TRACE id, so the poll found no tracking record for the row, asked the
 * device nothing, and the journal stayed ACCEPTED for 150 polls. These tests pin the one rule that keeps
 * the journal entry, the job row and the tracking record on the same string, so a second id cannot come
 * back by accident.
 */
class IppJobIdentityTest {

    private val journalKey = "PREPARED_FILES|printer-1|IPP|AUTO|1|PORTRAIT|UNKNOWN|UNKNOWN|AUTO|AUTO|All||Auto|hash"
    private val transportId = "FLUTTER_1796797146786_0d8f4fe6"

    @Test
    fun theJournalKeyIsTheIdentityWhenTheSendWasJournaled() {
        assertEquals(journalKey, IppJobIdentity.keyOf(journalKey, transportId))
    }

    @Test
    fun aSendWithNoJournalKeyFallsBackToTheTransportId() {
        assertEquals(transportId, IppJobIdentity.keyOf("", transportId))
        assertEquals(transportId, IppJobIdentity.keyOf("   ", transportId))
    }

    @Test
    fun surroundingSpaceIsNotPartOfTheIdentity() {
        assertEquals(journalKey, IppJobIdentity.keyOf("  $journalKey  ", transportId))
    }

    @Test
    fun theTrackingRecordAndTheJobRowGetTheSameKeyFromTheSameInputs() {
        // The two ends of the bug: the tracking record is written with (submissionKey, submissionId) and
        // the job row's traceId is built from the same pair. One function means they cannot disagree.
        val trackingKey = IppJobIdentity.keyOf(journalKey, transportId)
        val rowTraceId = IppJobIdentity.keyOf(journalKey, transportId)
        assertEquals(journalKey, trackingKey)
        assertEquals(trackingKey, rowTraceId)
    }

    @Test
    fun anUnjournaledRowStillHasOneIdentity() {
        val trackingKey = IppJobIdentity.keyOf("", transportId)
        val rowTraceId = IppJobIdentity.keyOf("", transportId)
        assertEquals(transportId, trackingKey)
        assertEquals(trackingKey, rowTraceId)
    }
}
