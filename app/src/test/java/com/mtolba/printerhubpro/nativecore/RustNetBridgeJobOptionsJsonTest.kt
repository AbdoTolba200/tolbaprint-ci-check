package com.mtolba.printerhubpro.nativecore

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Wire names come from slice 4's reader of the job-options JSON: `idempotencyKey` and
 * `resendUncertain`, camelCase. Both are optional; absent means today's behaviour exactly.
 * COMPILE-RED before the fix: IppJobOptions has neither field and ippJobOptionsJson does not exist.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RustNetBridgeJobOptionsJsonTest {

    private fun json(options: RustNetBridge.IppJobOptions) =
        JSONObject(RustNetBridge.ippJobOptionsJson(options))

    @Test
    fun `a keyed job carries idempotencyKey verbatim`() {
        val key = "FILES|printer-1|IPP|AUTO|1|PORTRAIT|A4|NORMAL|AUTO|SIMPLEX|All|fit||abc123"
        assertEquals(key, json(RustNetBridge.IppJobOptions(idempotencyKey = key)).getString("idempotencyKey"))
    }

    @Test
    fun `an unkeyed job has no idempotencyKey and no resendUncertain`() {
        val o = json(RustNetBridge.IppJobOptions())
        assertFalse(o.has("idempotencyKey"))
        assertFalse(o.has("resendUncertain"))
    }

    @Test
    fun `resendUncertain is sent only when true`() {
        assertTrue(json(RustNetBridge.IppJobOptions(idempotencyKey = "k", resendUncertain = true)).getBoolean("resendUncertain"))
        assertFalse(json(RustNetBridge.IppJobOptions(idempotencyKey = "k", resendUncertain = false)).has("resendUncertain"))
    }

    @Test
    fun `existing fields are unchanged when a key is added`() {
        val o = json(RustNetBridge.IppJobOptions(media = "iso_a4_210x297mm", sides = "two-sided-long-edge", idempotencyKey = "k"))
        assertEquals("iso_a4_210x297mm", o.getString("media"))
        assertEquals("two-sided-long-edge", o.getString("sides"))
        assertFalse(o.has("jobPassword"))
    }
}
