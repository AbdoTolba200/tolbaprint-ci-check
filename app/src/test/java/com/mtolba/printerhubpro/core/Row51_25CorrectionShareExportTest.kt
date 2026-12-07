package com.mtolba.printerhubpro.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 51.25 as far as it is built: a local, reviewable file with the network details removed. NOT built: any upload or
 * server. Every sensitive field is put in below and none may survive. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Row51_25CorrectionShareExportTest {
    private val ip = "192.168.1.77"; private val ip6 = "fe80::1c2b:3d4e:5f60:7182"; private val mac = "A4:5E:60:C1:22:9F"
    private val host = "OfficeLaserJet"; private val serial = "VNB3K12345"; private val ssid = "HomeWifi-5G"; private val place = "Cairo Maadi flat 4"

    private fun input() = mapOf(
        "manufacturer" to "HP", "model" to "LaserJet Pro M404", "kindLabel" to "طابعة", "protocols" to "ipp,raw",
        "ip" to ip, "ipv6" to ip6, "mac" to mac, "hostname" to host, "serial" to serial, "ssid" to ssid, "location" to place,
        "notes" to "in the kitchen"
    )

    @Test fun noSensitiveFieldSurvivesAnywhereInTheFile() {
        val text = CorrectionShareExport.build(input(), listOf(host, serial, ssid, place, ip, mac))
        for (secret in listOf(ip, ip6, mac, mac.lowercase(), host, serial, ssid, place, "kitchen", "192.168")) {
            assertFalse("leaked: $secret", text.contains(secret, ignoreCase = true))
        }
        val o = JSONObject(text)
        assertEquals("HP", o.getString("manufacturer")); assertEquals("LaserJet Pro M404", o.getString("model"))
        assertEquals("طابعة", o.getString("kindLabel")); assertEquals("ipp,raw", o.getString("protocols"))
        assertEquals(setOf("kind", "note", "manufacturer", "model", "kindLabel", "protocols"), o.keys().asSequence().toSet())
    }

    @Test fun networkDetailHiddenInsideAnAllowedFieldIsRemoved() {
        val f = input() + mapOf("model" to "M404 v6 fe80::1c2b:3d4e:5f60:7182 at 10.0.0.5 host OfficeLaserJet.local http://10.0.0.5/web aa-bb-cc-dd-ee-ff", "kindLabel" to "Home-Office")
        val text = CorrectionShareExport.build(f, listOf("Home-Office"))
        for (s in listOf("fe80", "10.0.0.5", "OfficeLaserJet", ".local", "http", "aa-bb-cc", "Home-Office")) assertFalse("leaked: $s", text.contains(s, ignoreCase = true))
        assertTrue(text.contains("M404"))
        assertFalse(JSONObject(text).has("kindLabel"))
    }

    @Test fun anUnlistedFieldIsDroppedEvenIfNobodyNamedItPrivate() {
        val text = CorrectionShareExport.build(mapOf("model" to "X1", "bssid" to "00:11:22:33:44:55", "gateway" to "192.168.0.1", "owner" to "Abdo"))
        assertEquals(setOf("kind", "note", "model"), JSONObject(text).keys().asSequence().toSet())
        assertFalse(text.contains("Abdo")); assertFalse(text.contains("00:11"))
    }

    @Test fun emptyOrNullValuesAreOmittedNotWrittenAsBlank() {
        val o = JSONObject(CorrectionShareExport.build(mapOf("model" to "  ", "manufacturer" to null, "kindLabel" to "x")))
        assertEquals(setOf("kind", "note", "kindLabel"), o.keys().asSequence().toSet())
    }

    @Test fun theReviewNoteSaysNothingWasSent() = assertTrue(JSONObject(CorrectionShareExport.build(emptyMap())).getString("note").contains("Nothing was sent"))
}
