package com.mtolba.printerhubpro.nativecore

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IppAccountingBridgeTest {
    @Test fun defaultsAreBlankAndOmittedFromJson() {
        val o = RustNetBridge.IppJobOptions()
        assertEquals("", o.jobAccountId)
        assertEquals("", o.jobAccountingUserId)
        val j = JSONObject(RustNetBridge.ippJobOptionsJson(o))
        assertFalse(j.has("jobAccountId"))
        assertFalse(j.has("jobAccountingUserId"))
    }

    @Test fun setValuesPassThroughExactlyLikeThePin() {
        val j = JSONObject(RustNetBridge.ippJobOptionsJson(
            RustNetBridge.IppJobOptions(jobPassword = "1234", jobAccountId = "ACC-9", jobAccountingUserId = "ali")
        ))
        assertEquals("ACC-9", j.getString("jobAccountId"))
        assertEquals("ali", j.getString("jobAccountingUserId"))
        assertEquals("1234", j.getString("jobPassword"))
    }

    @Test fun oneSetFieldSendsOnlyThatField() {
        val j = JSONObject(RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions(jobAccountId = "A")))
        assertTrue(j.has("jobAccountId"))
        assertFalse(j.has("jobAccountingUserId"))
    }

    @Test fun existingKeysUnchangedWhenAccountingUnset() {
        val before = JSONObject(RustNetBridge.ippJobOptionsJson(RustNetBridge.IppJobOptions(jobHoldUntil = "indefinite")))
        assertEquals(setOf("media", "mediaSource", "sides", "printColorMode", "printQuality", "printScaling",
            "pageRange", "marginsPreset", "orientation", "mediaType", "jobHoldUntil"), before.keys().asSequence().toSet())
    }

    @Test fun toStringNeverShowsAccountValues() {
        val s = RustNetBridge.IppJobOptions(jobAccountId = "SECRET-ACC", jobAccountingUserId = "SECRET-USER").toString()
        assertFalse(s.contains("SECRET-ACC"))
        assertFalse(s.contains("SECRET-USER"))
        assertTrue(s.contains("<redacted>"))
    }

    @Test fun parsesIgnoredAttributesNamesOnly() {
        val arr = JSONArray(listOf("job-account-id", " ", "job-account-id", "x-other"))
        assertEquals(listOf("job-account-id", "x-other"), RustNetBridge.parseIgnoredAttributes(arr))
        assertEquals(emptyList<String>(), RustNetBridge.parseIgnoredAttributes(null))
        assertEquals(emptyList<String>(), RustNetBridge.parseIgnoredAttributes(JSONArray("[1,null]")))
    }

    @Test fun accountingIgnoredOnlyWhenAnAccountAttributeIsListed() {
        fun r(vararg n: String) = RustNetBridge.IppOperationResult(
            ok = true, operation = "Print-Job", traceRequestId = "", classification = "", reason = "", scheme = "",
            host = "", port = 0, path = "", endpointUrl = "", printerUri = "", serviceType = "", protocolHint = "",
            httpStatus = 0, ippStatusCode = 0, ippStatusText = "", requestId = 0, tcpReachable = true,
            httpPostCount = 1, requestHasCopies = false, requestHasMediaSource = false, requestHasSides = false,
            requestHasPrintColorMode = false, requestHasPrintQuality = false, requestHasPrintScaling = false,
            requestHasPageRanges = false, requestedCopies = 1, copiesSupportedReported = false,
            copiesSupportedValues = "", attributes = emptyList(), jobId = 1, error = "",
            ignoredAttributes = n.toList()
        )
        assertTrue(r("job-account-id").accountingIgnored)
        assertTrue(r("job-accounting-user-id").accountingIgnored)
        assertFalse(r("media").accountingIgnored)
        assertFalse(r().accountingIgnored)
    }
}
