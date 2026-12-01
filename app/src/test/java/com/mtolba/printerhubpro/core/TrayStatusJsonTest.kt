package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.nativecore.MergedOutputTray
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrayStatusJsonTest {
    private fun tray(name: String = "", type: String = "") =
        RustNetBridge.MergedTray("Tray 1", "READY", 50, "SNMP", mediaName = name, mediaType = type)

    @Test fun inputEntryHasNoKindAndOptionalFieldsOnlyWhenPresent() {
        val arr = JSONArray(buildTrayStatusJson(listOf(tray("A4", "photo"), tray()), emptyList()))
        val first = arr.getJSONObject(0)
        assertFalse(first.has("kind"))
        assertEquals("A4", first.getString("mediaName"))
        assertEquals("photo", first.getString("mediaType"))
        val second = arr.getJSONObject(1)
        assertFalse(second.has("mediaName")); assertFalse(second.has("mediaType"))
    }

    @Test fun outputBinsAreAppendedWithKindOutput() {
        val arr = JSONArray(
            buildTrayStatusJson(
                listOf(tray("A4")),
                listOf(MergedOutputTray("Top bin", "FULL", 0, "SNMP"), MergedOutputTray("Rear", "NOT_REPORTED", -1, "SNMP"))
            )
        )
        assertEquals(3, arr.length())
        val bin = arr.getJSONObject(1)
        assertEquals("output", bin.getString("kind"))
        assertEquals("Top bin", bin.getString("name"))
        assertEquals("FULL", bin.getString("state"))
        assertEquals(0, bin.getInt("freePercent"))
        assertEquals("SNMP", bin.getString("sourceProtocol"))
        assertEquals(-1, arr.getJSONObject(2).getInt("freePercent"))
    }

    @Test fun emptyInputsGiveEmptyArray() {
        assertTrue(JSONArray(buildTrayStatusJson(emptyList(), emptyList())).length() == 0)
    }
}
