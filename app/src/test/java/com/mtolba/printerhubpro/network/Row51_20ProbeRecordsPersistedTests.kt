package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Spec 51.18-51.20 wiring: the readers go through the guard and their result and duration are written into
 * the stored evidence. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row51_20ProbeRecordsPersistedTests {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    @Test fun pjlRequestBytesAreWhatTheGuardAllows() {
        assertEquals(ProbeVerdict.Allowed, DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, PjlIdentityReader.requestBytes())))
    }

    @Test fun recordedPjlReadOnClosedPortIsRecordedWithResultAndDuration() {
        var clock = 0L
        val runner = ProbeRunner({ clock += 7; clock })
        // 127.0.0.1:1 refuses at once; the read returns "" and the attempt is still recorded.
        assertEquals("", PjlIdentityReader.readInfoIdRecorded(runner, "127.0.0.1", 1, 300))
        assertEquals(1, runner.records.size)
        val r = runner.records.single()
        assertEquals(ProbeKind.PJL_READ, r.kind)
        // 51.40: this used to expect "NO_MODEL", which recorded a refused connection as a device that
        // answered and named nothing. The expectation was asserting the defect; the record now says what
        // happened, and the attempt is still recorded exactly once.
        assertEquals("UNREACHABLE", r.result)
        assertEquals(7L, r.durationMs)
        assertEquals(1, r.attempt)
    }

    /**
     * 51.40 for the certificate read: the TLS twin of recordedPjlReadOnClosedPortIsRecordedWithResultAndDuration
     * above, and it exists because the TLS read was the one that still wrote NO_IDENTITY for a refused port. A
     * device that answered and named nothing is a different record from a port nobody was listening on, and the
     * record is the only place that distinction survives: nothing here is shown to the user, because a closed 443
     * is the normal state of most hosts on a /24.
     */
    @Test fun recordedTlsReadOnRefusedPortIsRecordedUnreachableLikeThePjlOne() {
        val runner = ProbeRunner({ 0L })
        TlsIdentityReader.readRecorded(runner, "127.0.0.1", 1, 300)
        assertEquals(listOf(ProbeKind.TLS_CERT_READ), runner.records.map { it.kind })
        val record = runner.records.single()
        assertEquals("UNREACHABLE", record.result)
        assertTrue(
            "a refused port must not be written down as a device that named nothing: " + record.result,
            record.result != "NO_IDENTITY"
        )
        assertEquals(1, record.attempt)
    }

    @Test fun recordsAreWrittenIntoTheStoredEvidenceJson() {
        val records = listOf(
            ProbeRecord("10.0.0.5", ProbeKind.PJL_READ, 1, "OK", 42),
            ProbeRecord("10.0.0.5", ProbeKind.HTTP_READ, 0, "REFUSED_HTTP_METHOD_NOT_READ", 0)
        )
        val out = DiscoveryFingerprint.withProbeRecords("{\"confidence\":10}", records)
        assertEquals(
            "{\"confidence\":10,\"probes\":[" +
                "{\"kind\":\"PJL_READ\",\"attempt\":1,\"result\":\"OK\",\"durationMs\":42}," +
                "{\"kind\":\"HTTP_READ\",\"attempt\":0,\"result\":\"REFUSED_HTTP_METHOD_NOT_READ\",\"durationMs\":0}]}",
            out
        )
    }

    @Test fun noProbeMeansJsonUnchangedAndNeverAddedTwice() {
        assertEquals("{\"a\":1}", DiscoveryFingerprint.withProbeRecords("{\"a\":1}", emptyList()))
        val once = DiscoveryFingerprint.withProbeRecords("{\"a\":1}", listOf(ProbeRecord("h", ProbeKind.PJL_READ, 1, "OK", 1)))
        assertTrue(once.contains("\"probes\":"))
        assertEquals(once, DiscoveryFingerprint.withProbeRecords(once, listOf(ProbeRecord("h", ProbeKind.PJL_READ, 1, "OK", 1))))
        assertFalse(DiscoveryFingerprint.withProbeRecords("not json", listOf(ProbeRecord("h", ProbeKind.PJL_READ, 1, "OK", 1))).contains("probes"))
    }
}
