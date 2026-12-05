package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The exact bytes evidenceJson writes. Stored profiles hold this text and it is read back with
 * regexes, so key order, spacing and escaping are the format. Every expected string below was
 * written by hand from the encoder's template and the evidence rules, not copied from a run.
 * A port of the encoder must reproduce these strings character for character.
 */
class EvidenceJsonGoldenTest {

    private val at = 1_764_000_000_000L
    private val tab = "\t"

    @Test
    fun confirmedPrinterFromIppAndSnmp() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.21",
                observedAtMs = at,
                openPorts = listOf(631),
                respondingPorts = listOf(631),
                ippAttributesAnswered = true,
                snmpSysDescr = "HP LaserJet M404dn",
                snmpPrinterName = "HP LaserJet M404dn"
            )
        )
        val expected = """{"confidence":100,"band":"CONFIRMED_PRINTER","label":"طابعة مؤكدة","evidence":[""" +
            """{"layer":"PROTOCOL","specRow":"51.5","source":"TCP connect on 631","claim":"Print-range ports accept a connection and answered","weight":30,"observedAtMs":1764000000000},""" +
            """{"layer":"PROTOCOL","specRow":"51.5","source":"IPP Get-Printer-Attributes (read-only)","claim":"Device answered IPP printer attributes","weight":55,"observedAtMs":1764000000000},""" +
            """{"layer":"SNMP","specRow":"51.9","source":"SNMP sysDescr/hrDeviceDescr/prtGeneralPrinterName","claim":"Device reports printer identity: HP LaserJet M404dn","weight":30,"observedAtMs":1764000000000}""" +
            """],"contradictions":[]}"""
        assertEquals(expected, DiscoveryFingerprint.evidenceJson(verdict))
    }

    @Test
    fun silentDeviceHasNoEvidenceAndTheUnknownLabel() {
        val verdict = DiscoveryFingerprint.evaluate(FingerprintSignals(ip = "192.168.1.32", observedAtMs = at))
        val json = DiscoveryFingerprint.evidenceJson(verdict)
        assertEquals(
            """{"confidence":0,"band":"UNKNOWN_DEVICE","label":"جهاز غير معروف","evidence":[],"contradictions":[]}""",
            json
        )
        // The Arabic is written as plain UTF-8, never as \u escapes.
        val label = "جهاز غير معروف".toByteArray(Charsets.UTF_8)
        assertTrue(String(json.toByteArray(Charsets.UTF_8), Charsets.UTF_8).contains(String(label, Charsets.UTF_8)))
        assertEquals(false, json.contains("\\u"))
    }

    @Test
    fun aContradictionReadsAsNotAPrinterWithItsQuotesEscaped() {
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.1",
                observedAtMs = at,
                macVendor = "HP",
                macAddress = "3C:52:82:AA:BB:CC",
                openPorts = listOf(80),
                respondingPorts = listOf(80),
                httpTitle = "Router Admin Console"
            )
        )
        val expected = """{"confidence":0,"band":"UNKNOWN_DEVICE","label":"ليس طابعة","evidence":[""" +
            """{"layer":"MAC_OUI","specRow":"51.4","source":"MAC OUI 3C:52:82:AA:BB:CC","claim":"Vendor HP owns this MAC prefix (printer vendor)","weight":30,"observedAtMs":1764000000000}""" +
            """],"contradictions":["Contradiction: the identity text says \"router\", and nothing on the printer side answered"]}"""
        assertEquals(expected, DiscoveryFingerprint.evidenceJson(verdict))
    }

    @Test
    fun quoteBackslashTabNewlineAndArabicInsideValues() {
        // Written text: quote -> \" , backslash -> \\ , newline -> one space, tab -> kept as a raw tab,
        // Arabic -> raw UTF-8. Claim text is cut to 60 characters before it is written.
        val verdict = DiscoveryFingerprint.evaluate(
            FingerprintSignals(
                ip = "192.168.1.70",
                observedAtMs = at,
                openPorts = listOf(80),
                respondingPorts = listOf(80),
                httpTitle = "HP \"LaserJet\" \\ test${tab}Tab\nNL العربية",
                manualModel = "طابعة HP"
            )
        )
        val expected = """{"confidence":28,"band":"UNKNOWN_DEVICE","label":"جهاز غير معروف","evidence":[""" +
            """{"layer":"HTTP","specRow":"51.7","source":"HTTP page title","claim":"Title \"HP \"LaserJet\" \\ test""" + tab +
            """Tab NL العربية\" names a printer family","weight":18,"observedAtMs":1764000000000},""" +
            """{"layer":"USER_CORRECTION","specRow":"51.24","source":"طراز أدخله المستخدم","claim":"المستخدم ذكر أن الطراز: طابعة HP","weight":10,"observedAtMs":1764000000000}""" +
            """],"contradictions":[]}"""
        val json = DiscoveryFingerprint.evidenceJson(verdict)
        assertEquals(expected, json)
        // And the reader gets the same evidence back. The newline became a space on the way in, which is
        // the encoder's rule; nothing else may change.
        val back = DiscoveryFingerprint.storedVerdict(json)
        assertNotNull(back)
        assertEquals(verdict.evidence.map { it.claim.replace("\n", " ") }, back!!.evidence.map { it.claim })
        assertEquals(verdict.evidence.map { it.source }, back.evidence.map { it.source })
        assertEquals(verdict.evidence.map { it.weight }, back.evidence.map { it.weight })
        assertEquals(verdict.confidence, back.confidence)
        assertEquals(verdict.band, back.band)
    }
}
