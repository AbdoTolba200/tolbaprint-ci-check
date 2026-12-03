package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.3: an evidence entry kept in the printer profile keeps the time it was first read, so a
 * later scan does not present a known fact as a brand new one. Everything else about the entry
 * comes from the fresh scan.
 *
 * The JSON below is written out by hand in the shape the profile stores, so the expected times
 * are literals and not values the code under test produced.
 */
class EvidenceCarryForwardTest {

    private fun verdictJson(time: Long, claim: String = "advertised _ipp._tcp.") =
        "{\"confidence\":70,\"band\":\"PRINTER_CANDIDATE\",\"label\":\"x\",\"evidence\":[" +
            "{\"layer\":\"MDNS\",\"specRow\":\"51.10\",\"source\":\"mDNS\",\"claim\":\"$claim\"," +
            "\"weight\":8,\"observedAtMs\":$time}],\"contradictions\":[]}"

    @Test
    fun anEarlierReadTimeIsCarriedForward() {
        val merged = DiscoveryFingerprint.carryForwardJson(verdictJson(1_000L), verdictJson(5_000L))
        assertTrue("the first read must survive: $merged", merged.contains("\"observedAtMs\":1000"))
        assertFalse("the fresh read must not be presented as new: $merged", merged.contains("\"observedAtMs\":5000"))
    }

    @Test
    fun aClaimThatChangedKeepsItsNewTimeAndText() {
        val merged = DiscoveryFingerprint.carryForwardJson(
            verdictJson(1_000L, claim = "advertised _ipp._tcp."),
            verdictJson(5_000L, claim = "advertised _ipps._tcp.")
        )
        assertTrue("a different claim is a new fact: $merged", merged.contains("\"observedAtMs\":5000"))
        assertTrue(merged.contains("_ipps._tcp."))
    }

    @Test
    fun aFreshReadOlderThanTheStoredOneWins() {
        val merged = DiscoveryFingerprint.carryForwardJson(verdictJson(9_000L), verdictJson(5_000L))
        assertTrue(merged.contains("\"observedAtMs\":5000"))
    }

    @Test
    fun anEmptyPreviousProfileLeavesTheFreshScanAlone() {
        val fresh = verdictJson(5_000L)
        assertEquals(fresh, DiscoveryFingerprint.carryForwardJson("", fresh))
        assertEquals(fresh, DiscoveryFingerprint.carryForwardJson("{}", fresh))
    }

    @Test
    fun aMalformedPreviousProfileIsIgnoredRatherThanTrusted() {
        val fresh = verdictJson(5_000L)
        assertEquals(fresh, DiscoveryFingerprint.carryForwardJson("not json at all", fresh))
        assertEquals(fresh, DiscoveryFingerprint.carryForwardJson("{\"evidence\":[{\"layer\":", fresh))
    }

    @Test
    fun anEmptyFreshScanKeepsWhatIsAlreadyKnown() {
        val previous = verdictJson(1_000L)
        assertEquals(previous, DiscoveryFingerprint.carryForwardJson(previous, ""))
    }

    @Test
    fun twoEntriesInOneVerdictAreMatchedIndependently() {
        val previous = "{\"confidence\":70,\"band\":\"PRINTER_CANDIDATE\",\"label\":\"x\",\"evidence\":[" +
            "{\"layer\":\"MDNS\",\"specRow\":\"51.10\",\"source\":\"mDNS\",\"claim\":\"advertised _ipp._tcp.\",\"weight\":8,\"observedAtMs\":1000}," +
            "{\"layer\":\"TLS\",\"specRow\":\"51.8\",\"source\":\"cert\",\"claim\":\"certificate names HP\",\"weight\":9,\"observedAtMs\":2000}]," +
            "\"contradictions\":[]}"
        val fresh = "{\"confidence\":70,\"band\":\"PRINTER_CANDIDATE\",\"label\":\"x\",\"evidence\":[" +
            "{\"layer\":\"MDNS\",\"specRow\":\"51.10\",\"source\":\"mDNS\",\"claim\":\"advertised _ipp._tcp.\",\"weight\":8,\"observedAtMs\":5000}," +
            "{\"layer\":\"TLS\",\"specRow\":\"51.8\",\"source\":\"cert\",\"claim\":\"certificate names HP\",\"weight\":9,\"observedAtMs\":6000}," +
            "{\"layer\":\"SNMP\",\"specRow\":\"51.9\",\"source\":\"snmp\",\"claim\":\"sysDescr answered\",\"weight\":9,\"observedAtMs\":7000}]," +
            "\"contradictions\":[]}"
        val merged = DiscoveryFingerprint.carryForwardJson(previous, fresh)
        assertTrue(merged.contains("\"observedAtMs\":1000"))
        assertTrue(merged.contains("\"observedAtMs\":2000"))
        assertTrue("a fact seen for the first time keeps its own time", merged.contains("\"observedAtMs\":7000"))
    }
}
