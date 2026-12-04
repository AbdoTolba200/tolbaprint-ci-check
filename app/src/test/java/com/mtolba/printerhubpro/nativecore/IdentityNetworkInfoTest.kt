package com.mtolba.printerhubpro.nativecore

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IdentityNetworkInfoTest {
    @Test fun allThirteenIdentityFieldsParsedWithTypes() {
        val d = RustNetBridge.parseDeviceIdentity(JSONObject(
            """{"manufacturer":"HP","model":"M404","serialNumber":"S1","firmwareVersion":"1.2","deviceDescription":"d",
               "deviceType":"printer","printerTechnology":"laser","color":false,"multifunction":true,
               "macAddress":"aa:bb","ipAddress":"10.0.0.2","hostname":"h","connectionType":"ipp"}"""))!!
        assertEquals(RustNetBridge.DeviceIdentity("HP", "M404", "S1", "1.2", "d", "printer", "laser", false, true,
            "aa:bb", "10.0.0.2", "h", "ipp"), d)
    }

    @Test fun unknownFieldsStayNullNotFalseOrEmpty() {
        val d = RustNetBridge.parseDeviceIdentity(JSONObject("""{"manufacturer":"HP","model":null,"serialNumber":" ","color":null}"""))!!
        assertEquals(RustNetBridge.DeviceIdentity(manufacturer = "HP"), d)
        assertNull(d.color); assertNull(d.multifunction)
    }

    @Test fun aStringWhereABooleanIsExpectedIsNullNotGuessed() {
        assertNull(RustNetBridge.parseDeviceIdentity(JSONObject("""{"color":"yes"}"""))!!.color)
    }

    @Test fun absentDeviceIdentityIsNullNotEmpty() = assertNull(RustNetBridge.parseDeviceIdentity(null))

    @Test fun modelBasisOnlyThreeValues() {
        assertEquals("deviceId", RustNetBridge.parseModelBasis("deviceId"))
        assertEquals("nameOnly", RustNetBridge.parseModelBasis("nameOnly"))
        assertEquals("unknown", RustNetBridge.parseModelBasis("unknown"))
        assertEquals("unknown", RustNetBridge.parseModelBasis(null))
        assertEquals("unknown", RustNetBridge.parseModelBasis("guess"))
    }

    @Test fun identityAnalysisDefaultsMeanUnknown() {
        val a = RustNetBridge.IdentityAnalysis("n", "v", "m", 1, backend = RustNetBridge.Backend.JAVA_FALLBACK)
        assertNull(a.deviceIdentity); assertNull(a.unknownIdentityFields); assertEquals("unknown", a.modelBasis)
    }

    @Test fun pjlConfigIsFwverLineOrBlank() {
        assertEquals("FWVER=1.2.3", RustNetBridge.pjlConfigFor(" 1.2.3 "))
        assertEquals("", RustNetBridge.pjlConfigFor(null))
        assertEquals("", RustNetBridge.pjlConfigFor("  "))
        assertEquals("", RustNetBridge.pjlConfigFor("1.0\nOTHER=x"))
    }

    @Test fun networkFactsJsonLeavesOutUnknownNeverZero() {
        assertEquals("{}", RustNetBridge.networkFactsJson(RustNetBridge.NetworkFacts()))
        val j = JSONObject(RustNetBridge.networkFactsJson(RustNetBridge.NetworkFacts(
            supportedProtocols = listOf("IPP"), openPorts = listOf(631), responseTimeMs = 40, lastSeenMs = 1700000000000L,
            lastSuccessfulCommunicationMs = 1700000001000L, signalDbm = -60)))
        assertEquals(setOf("supportedProtocols", "openPorts", "responseTimeMs", "lastSeenMs", "lastSuccessfulCommunicationMs", "signalDbm"), j.keys().asSequence().toSet())
        assertEquals(-60, j.getInt("signalDbm"))
    }

    @Test fun networkInfoFullReply() {
        val n = RustNetBridge.parseNetworkInfo(
            """{"supportedProtocols":["IPP","LPD"],"openPorts":[631,9100],"responseTimeMs":42,"lastSeen":"2026-12-04T10:00:00Z","lastSuccessfulCommunication":"2026-12-04T09:59:00Z","signalDbm":-61}"""
        )!!
        assertEquals(RustNetBridge.NetworkInfo(listOf("IPP", "LPD"), listOf(631, 9100), 42L,
            "2026-12-04T10:00:00Z", "2026-12-04T09:59:00Z", -61), n)
    }

    @Test fun unknownIsNullNeverZeroOrEmpty() {
        val empty = RustNetBridge.NetworkInfo(null, null, null, null, null, null)
        assertEquals(empty, RustNetBridge.parseNetworkInfo("""{"supportedProtocols":null,"responseTimeMs":null,"signalDbm":null,"lastSeen":null}"""))
        assertEquals(empty, RustNetBridge.parseNetworkInfo("{}"))
    }

    @Test fun unreadableReplyIsNull() = assertNull(RustNetBridge.parseNetworkInfo("garbage"))
}
