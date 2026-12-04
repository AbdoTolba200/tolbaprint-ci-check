package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CapabilityRefreshTest {
    private fun printer(host: String = "", model: String = "", inferred: String = "", brand: String = "") =
        PrinterDevice(id = "p1", name = "n", ip = " 10.0.0.5 ", hostName = host, modelHint = model,
            modelHintInferred = inferred, brandHint = brand)

    @Test fun jsonHasIpHostnameModelAndNeverVendor() {
        val j = JSONObject(CapabilityRefresh.printerJson(printer("h.local", "M404", "GUESS", "HP")))
        assertEquals(setOf("ip", "hostname", "model"), j.keys().asSequence().toSet())
        assertFalse(j.has("vendor"))
        assertEquals("10.0.0.5", j.getString("ip"))
        assertEquals("M404", j.getString("model"))
        assertEquals("h.local", j.getString("hostname"))
    }

    @Test fun blankValuesAreLeftOutAndInferredModelIsNeverSent() {
        val j = JSONObject(CapabilityRefresh.printerJson(printer(inferred = "GUESS")))
        assertEquals(setOf("ip"), j.keys().asSequence().toSet())
    }

    @Test fun refreshQueriesThenAppliesTheReplyForThatPrinter() {
        var sent: String? = null
        var applied: Pair<String, String>? = null
        val o = runBlocking {
            CapabilityRefresh.refresh(printer(), { sent = it; """{"ok":true,"firmwareVersion":"2.4"}""" },
                { id, r -> applied = id to r; "2.4" })
        }
        assertEquals(CapabilityRefresh.printerJson(printer()), sent)
        assertEquals("p1" to """{"ok":true,"firmwareVersion":"2.4"}""", applied)
        assertEquals(CapabilityRefresh.Outcome(true, "2.4", null), o)
    }

    @Test fun errorReplyIsNotOkButStillPassedAndKeepsStoredVersion() {
        val o = runBlocking { CapabilityRefresh.refresh(printer(), { """{"ok":false,"error":"No capabilities discovered"}""" }, { _, _ -> "1.0" }) }
        assertFalse(o.replyOk); assertEquals("1.0", o.storedFirmwareVersion); assertEquals("No capabilities discovered", o.error)
    }

    @Test fun garbageReplyIsNotOkWithNoError() {
        val o = runBlocking { CapabilityRefresh.refresh(printer(), { "nope" }, { _, _ -> null }) }
        assertFalse(o.replyOk); assertNull(o.storedFirmwareVersion); assertNull(o.error)
    }
}
