package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Area E batch E12, spec rows 31.7, 31.8, 31.9. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 * Runs under Robolectric because the mapping round-trips through org.json.
 *
 * 31.7: every colour channel keeps its own level and status; no channel is invented.
 * 31.8: drum, fuser, waste toner and maintenance kit are their own supplies, never colours.
 * 31.9: what is stored is the printer's reported level, labelled as telemetry.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TruthfulStateEngineSupplyRowsTest {

    private fun supply(name: String, percent: Int) =
        RustNetBridge.MergedConsumable(name = name, state = "OK", levelPercent = percent, sourceProtocol = "SNMP")

    private fun v2(json: String): JSONObject = JSONObject(json).getJSONObject("v2")

    private fun channel(json: String, code: String): JSONObject? {
        val arr = v2(json).getJSONArray("channels")
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).getString("channel") == code) return arr.getJSONObject(i)
        return null
    }

    private fun other(json: String, name: String): JSONObject? {
        val arr = v2(json).getJSONArray("consumables")
        for (i in 0 until arr.length()) if (arr.getJSONObject(i).getString("name") == name) return arr.getJSONObject(i)
        return null
    }

    @Test
    fun `31_7 each colour keeps its own level and status`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(
            listOf(supply("Black Toner", 80), supply("Cyan Toner", 15), supply("Magenta Toner", 16), supply("Yellow Toner", 0))
        )
        val root = JSONObject(json)
        assertEquals(80, root.getInt("K"))
        assertEquals(15, root.getInt("C"))
        assertEquals(16, root.getInt("M"))
        assertEquals(0, root.getInt("Y"))
        assertEquals("OK", channel(json, "K")!!.getString("status"))
        assertEquals("LOW", channel(json, "C")!!.getString("status"))
        assertEquals("OK", channel(json, "M")!!.getString("status"))
        assertEquals("EMPTY", channel(json, "Y")!!.getString("status"))
    }

    @Test
    fun `31_7 a channel the printer did not report is not invented`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(listOf(supply("Black Toner", 50)))
        val root = JSONObject(json)
        assertEquals(50, root.getInt("K"))
        assertEquals(-1, root.getInt("C"))
        assertEquals(-1, root.getInt("M"))
        assertEquals(-1, root.getInt("Y"))
        assertEquals(null, channel(json, "C"))
    }

    @Test
    fun `31_7 a tri-colour cartridge is not shown as the black level`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(
            listOf(supply("Tri-color Ink", 40), supply("Black Ink", 70))
        )
        val root = JSONObject(json)
        assertEquals("black is the black cartridge only", 70, root.getInt("K"))
        assertEquals(70, channel(json, "K")!!.getInt("level"))
        assertTrue("the tri-colour cartridge keeps its own entry", other(json, "tri-color ink") != null)
        assertEquals(40, other(json, "tri-color ink")!!.getInt("level"))
    }

    @Test
    fun `31_7 a tri-colour cartridge alone leaves black unreported`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(listOf(supply("Tri-color Ink", 40)))
        assertEquals(-1, JSONObject(json).getInt("K"))
        assertEquals(null, channel(json, "K"))
    }

    @Test
    fun `31_8 drum fuser waste and maintenance are their own supplies`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(
            listOf(
                supply("Black Toner", 60),
                supply("Waste Toner Box", 90),
                supply("Drum Unit", 55),
                supply("Fuser Kit", 30),
                supply("Maintenance Kit", 10)
            )
        )
        assertEquals("waste", other(json, "waste toner box")!!.getString("type"))
        assertEquals("drum", other(json, "drum unit")!!.getString("type"))
        assertEquals("fuser", other(json, "fuser kit")!!.getString("type"))
        assertEquals("maintenance", other(json, "maintenance kit")!!.getString("type"))
        assertEquals("LOW", other(json, "maintenance kit")!!.getString("status"))
        assertEquals("waste toner must not become the black level", 60, JSONObject(json).getInt("K"))
    }

    @Test
    fun `31_8 a printer that reports no such unit shows none`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(listOf(supply("Black Toner", 60)))
        assertEquals(0, v2(json).getJSONArray("consumables").length())
    }

    @Test
    fun `31_9 stored levels are labelled printer telemetry and carry no estimate`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(
            listOf(supply("Black Toner", 60), supply("Drum Unit", 55))
        )
        val channels = v2(json).getJSONArray("channels")
        val supplies = v2(json).getJSONArray("consumables")
        for (i in 0 until channels.length()) {
            val entry = channels.getJSONObject(i)
            assertEquals("PRINTER_TELEMETRY", entry.getString("source"))
            assertFalse(entry.has("estimate") || entry.has("pagesRemaining") || entry.has("forecast"))
        }
        for (i in 0 until supplies.length()) {
            val entry = supplies.getJSONObject(i)
            assertEquals("PRINTER_TELEMETRY", entry.getString("source"))
            assertFalse(entry.has("estimate") || entry.has("pagesRemaining") || entry.has("forecast"))
        }
    }

    @Test
    fun `31_7 sentinel levels are never turned into zero or full`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(
            listOf(supply("Black Toner", 50), supply("Cyan Toner", -2), supply("Magenta Toner", -3), supply("Yellow Toner", -1))
        )
        assertEquals("UNKNOWN", channel(json, "C")!!.getString("status"))
        assertEquals("UNSUPPORTED", channel(json, "M")!!.getString("status"))
        assertEquals("NOT_REPORTED", channel(json, "Y")!!.getString("status"))
        assertEquals(-1, JSONObject(json).getInt("C"))
    }

    @Test
    fun `31_7 the word cartridge alone does not make a supply tri-colour`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(listOf(supply("Black Ink Cartridge", 65)))
        assertEquals(65, JSONObject(json).getInt("K"))
    }
}
