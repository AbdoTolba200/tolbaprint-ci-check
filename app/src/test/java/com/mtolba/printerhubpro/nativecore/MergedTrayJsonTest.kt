package com.mtolba.printerhubpro.nativecore

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric supplies a real org.json in local JVM tests.
@RunWith(RobolectricTestRunner::class)
class MergedTrayJsonTest {

    @Test
    fun parsesOutputBinsAndNormalisesState() {
        val arr = JSONArray(
            """[{"name":"Top bin","state":"full","freePercent":0,"sourceProtocol":"SNMP"},
                {"name":"","state":"READY","freePercent":50,"sourceProtocol":"SNMP"}]"""
        )
        val bins = parseMergedOutputTrays(arr)
        assertEquals(2, bins.size)
        assertEquals("FULL", bins[0].state)
        assertEquals(0, bins[0].freePercent)
        assertEquals("Output", bins[1].name)
        assertEquals(50, bins[1].freePercent)
    }

    @Test
    fun missingFieldsAreNotReportedNotFull() {
        val bins = parseMergedOutputTrays(JSONArray("""[{"name":"Side"}]"""))
        assertEquals("NOT_REPORTED", bins[0].state)
        assertEquals(-1, bins[0].freePercent)
    }

    @Test
    fun nullAndNonObjectEntriesYieldEmptyOrSkipped() {
        assertTrue(parseMergedOutputTrays(null).isEmpty())
        assertTrue(parseMergedOutputTrays(JSONArray("""[1,"x",null]""")).isEmpty())
    }
}
