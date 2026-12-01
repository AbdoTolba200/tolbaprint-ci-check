package com.mtolba.printerhubpro.brain.consent

import com.mtolba.printerhubpro.brain.cloud.CloudSchemas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudConsentBridgeTest {

    private class Store(var rec: ConsentRecord? = null) : CloudConsentStore {
        override fun record() = rec
        override fun grant(providerId: String, classes: Set<CloudDataClass>, nowMs: Long): Boolean {
            rec = ConsentRecord(ConsentPolicy.CURRENT_VERSION, nowMs, providerId, classes); return true
        }
        override fun revoke(): Boolean { rec = null; return true }
        override fun isCloudAllowed() = ConsentPolicy.isAllowed(rec, CloudSchemas.consentClasses)
        override fun consentVersion() = rec?.version ?: 0
    }

    private val cleared = mutableListOf<String>()
    private fun bridge(s: Store, saveOk: Boolean = true) = CloudConsentBridge(
        store = s,
        saveConsent = { id -> if (saveOk) s.grant(id, CloudSchemas.consentClasses, 5L) else false },
        clearKeyAndConsent = { id -> cleared += id; s.revoke() }
    )

    @Test fun status_noRecord() {
        assertEquals(
            mapOf("ok" to true, "accepted" to false, "acceptedVersion" to 0, "currentVersion" to 1, "providerId" to "", "needsReask" to false),
            bridge(Store()).status()
        )
    }

    @Test fun status_currentAndOldVersion() {
        val s = Store(ConsentRecord(1, 5L, "gemini", CloudSchemas.consentClasses))
        val ok = bridge(s).status()
        assertEquals(true, ok["accepted"]); assertEquals("gemini", ok["providerId"]); assertEquals(false, ok["needsReask"])
        s.rec = ConsentRecord(0, 5L, "gemini", CloudSchemas.consentClasses)
        val old = bridge(s).status()
        assertEquals(false, old["accepted"]); assertEquals(0, old["acceptedVersion"]); assertEquals(true, old["needsReask"])
        assertEquals(1, old["currentVersion"])
    }

    @Test fun status_missingClassNeedsReask() {
        val s = Store(ConsentRecord(1, 5L, "gemini", setOf(CloudDataClass.FAULT_CODE)))
        val r = bridge(s).status()
        assertEquals(false, r["accepted"]); assertEquals(true, r["needsReask"])
    }

    @Test fun grant_okStoresAndReports() {
        val s = Store()
        val r = bridge(s).grant(" gemini ", 1)
        assertEquals(mapOf("ok" to true, "accepted" to true, "acceptedVersion" to 1), r)
        assertEquals("gemini", s.rec?.providerId)
    }

    @Test fun grant_refusalsStoreNothing() {
        for ((p, v, msg) in listOf(
            Triple(null, 1, "choose a provider first"), Triple("  ", 1, "choose a provider first"),
            Triple("gemini", 0, "consent text changed"), Triple("gemini", 2, "consent text changed"),
            Triple("gemini", null, "consent text changed")
        )) {
            val s = Store()
            val r = bridge(s).grant(p, v)
            assertEquals(mapOf("ok" to false, "accepted" to false, "error" to msg), r)
            assertEquals(null, s.rec)
        }
        val s = Store()
        assertEquals("consent could not be saved", bridge(s, saveOk = false).grant("gemini", 1)["error"])
    }

    @Test fun revoke_clearsKeyForRecordedProviderAndConsent() {
        val s = Store(ConsentRecord(1, 5L, "gemini", CloudSchemas.consentClasses))
        val r = bridge(s).revoke("openai")
        assertEquals(mapOf("ok" to true, "accepted" to false), r)
        assertEquals(listOf("gemini"), cleared); assertEquals(null, s.rec)
    }

    @Test fun revoke_withoutRecordUsesSettingsProviderOrJustWorks() {
        cleared.clear()
        val r1 = bridge(Store()).revoke("openai"); assertTrue(r1["ok"] == true); assertEquals(listOf("openai"), cleared)
        cleared.clear()
        val r2 = bridge(Store()).revoke(null); assertTrue(r2["ok"] == true); assertTrue(cleared.isEmpty())
        val failing = CloudConsentBridge(Store(), { true }, { false })
        assertFalse(failing.revoke("x")["ok"] == true)
    }
}
