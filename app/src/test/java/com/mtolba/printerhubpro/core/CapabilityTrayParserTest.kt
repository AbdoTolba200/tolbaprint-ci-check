package com.mtolba.printerhubpro.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §6.13: the tray list the capability query produces must keep the device's own words, and must
 * never turn a silent tray into an empty one.
 */
class CapabilityTrayParserTest {

    @Test
    fun readsTheTraysTheDeviceNamed() {
        val json = JSONObject(
            """
            {"inputTrays":[
              {"id":"tray-1","name":"Tray 1","kind":"tray-1","source":"media-source-supported","paperState":"available","capacity":250,"currentLevel":180},
              {"id":"tray-2","name":"Manual Feed","kind":"manual","source":"media-source-supported","paperState":"unknown"}
            ]}
            """.trimIndent()
        )
        val trays = CapabilityTrayParser.inputTrays(json)
        assertEquals(2, trays.size)
        assertEquals("Tray 1", trays[0].name)
        assertEquals("tray-1", trays[0].kind)
        assertEquals("media-source-supported", trays[0].source)
        assertEquals(250, trays[0].capacity)
        assertEquals(180, trays[0].currentLevel)
        assertTrue(trays[0].hasLevel)
        assertEquals("manual", trays[1].kind)
        assertEquals("unknown", trays[1].paperState)
        assertNull(trays[1].capacity)
        assertFalse(trays[1].hasLevel)
    }

    @Test
    fun aSilentTrayIsUnknownNotEmpty() {
        val json = JSONObject("""{"inputTrays":[{"id":"tray-1","name":"Tray 1"}]}""")
        val tray = CapabilityTrayParser.inputTrays(json).single()
        assertEquals("unknown", tray.paperState)
        assertEquals("unknown", tray.kind)
        assertEquals("", tray.source)
        assertFalse(tray.hasLevel)
    }

    @Test
    fun readsTheSnakeCaseSpellingToo() {
        val json = JSONObject(
            """{"inputTrays":[{"id":"tray-1","name":"Tray 1","paper_state":"empty","current_level":0}]}"""
        )
        val tray = CapabilityTrayParser.inputTrays(json).single()
        assertEquals("empty", tray.paperState)
        assertEquals(0, tray.currentLevel)
        assertTrue(tray.hasLevel)
    }

    @Test
    fun outputTraysAreLabelledOutput() {
        val json = JSONObject("""{"outputTrays":[{"id":"out-1","name":"Output","capacity":100}]}""")
        val tray = CapabilityTrayParser.outputTrays(json).single()
        assertEquals("Output", tray.name)
        assertEquals("output", tray.kind)
        assertEquals(100, tray.capacity)
    }

    @Test
    fun aMissingOrBrokenListIsEmptyNotWrong() {
        assertTrue(CapabilityTrayParser.inputTrays(null).isEmpty())
        assertTrue(CapabilityTrayParser.inputTrays(JSONObject("{}")).isEmpty())
        assertTrue(CapabilityTrayParser.inputTrays(JSONObject("""{"inputTrays":"nonsense"}""")).isEmpty())
        // A row with neither id nor name says nothing that can be shown.
        assertTrue(CapabilityTrayParser.inputTrays(JSONObject("""{"inputTrays":[{"capacity":250}]}""")).isEmpty())
    }

    @Test
    fun aRowWithoutAnIdKeepsItsPositionAsItsId() {
        val json = JSONObject("""{"inputTrays":[{"name":"Tray 1"}]}""")
        assertEquals("tray-1", CapabilityTrayParser.inputTrays(json).single().id)
    }

    @Test
    fun aZeroCapacityIsNotACapacity() {
        val json = JSONObject("""{"inputTrays":[{"id":"tray-1","name":"Tray 1","capacity":0}]}""")
        assertNull(CapabilityTrayParser.inputTrays(json).single().capacity)
    }
}
