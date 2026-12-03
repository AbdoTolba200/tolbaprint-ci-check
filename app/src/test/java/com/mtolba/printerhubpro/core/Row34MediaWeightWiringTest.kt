package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class Row34MediaWeightWiringTest {
    private val tray = RustNetBridge.MergedTray("tray-1", "READY", 50, "IPP")

    @Test fun Row34MediaWeightReachesTheMatchingTrayAsMediaWeightGsm() {
        val json = buildTrayStatusJson(listOf(tray), emptyList(), listOf(RustNetBridge.MediaColReadyEntry("Tray-1", 80)))
        assertEquals(80, JSONArray(json).getJSONObject(0).getInt("mediaWeightGsm"))
    }

    @Test fun Row34MediaWeightIsAbsentWhenNotReportedOrNoSourceMatches() {
        val none = JSONArray(buildTrayStatusJson(listOf(tray), emptyList(), listOf(RustNetBridge.MediaColReadyEntry("tray-1", null)))).getJSONObject(0)
        val other = JSONArray(buildTrayStatusJson(listOf(tray), emptyList(), listOf(RustNetBridge.MediaColReadyEntry("tray-2", 80)))).getJSONObject(0)
        assertFalse(none.has("mediaWeightGsm"))
        assertFalse(other.has("mediaWeightGsm"))
    }

    @Test fun Row34MediaColReadyParseDropsBlankSourcesAndNonPositiveWeights() {
        val arr = JSONArray()
            .put(JSONObject().put("mediaSource", "tray-1").put("mediaWeightGsm", 90))
            .put(JSONObject().put("mediaSource", "tray-2"))
            .put(JSONObject().put("mediaSource", "").put("mediaWeightGsm", 70))
            .put(JSONObject().put("mediaSource", "tray-3").put("mediaWeightGsm", 0))
        val got = RustNetBridge.parseMediaColReady(arr)
        assertEquals(listOf(90, null, null), got.map { it.mediaWeightGsm })
    }
}
