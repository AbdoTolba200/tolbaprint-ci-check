package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec §5.3 / PVI_DESIGN.md §3: inkLevelsJson v2 carries the full channel set
 * (photoBlack/gray/lightCyan/lightMagenta) with sentinels preserved, while the
 * legacy flat K/C/M/Y keys keep working for existing readers.
 */
@RunWith(RobolectricTestRunner::class)
class InkLevelsJsonV2Test {

    private fun consumable(name: String, level: Int) =
        RustNetBridge.MergedConsumable(name = name, state = "ok", levelPercent = level, sourceProtocol = "SNMP")

    @Test
    fun `named channels land in v2 alongside legacy keys`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(
            listOf(
                consumable("Black Toner", 80),
                consumable("Photo Black Ink", 55),
                consumable("Cyan Ink", 40),
                consumable("Light Cyan Ink", 30),
                consumable("Magenta Ink", 20),
                consumable("Light Magenta Ink", 10),
                consumable("Yellow Ink", 5),
                consumable("Gray Ink", 70)
            )
        )
        val root = JSONObject(json)
        // Legacy flat keys: real percents for the base four channels.
        assertEquals(80, root.getInt("K"))
        assertEquals(40, root.getInt("C"))
        assertEquals(20, root.getInt("M"))
        assertEquals(5, root.getInt("Y"))
        // v2 channels carry the full set keyed by colorChannel.
        val channels = root.getJSONObject("v2").getJSONArray("channels")
        val byColor = (0 until channels.length())
            .map { channels.getJSONObject(it) }
            .associateBy { it.getString("colorChannel") }
        assertEquals(80, byColor.getValue("black").getInt("level"))
        assertEquals(55, byColor.getValue("photoBlack").getInt("level"))
        assertEquals(30, byColor.getValue("lightCyan").getInt("level"))
        assertEquals(10, byColor.getValue("lightMagenta").getInt("level"))
        assertEquals(70, byColor.getValue("gray").getInt("level"))
        assertEquals("LOW", byColor.getValue("lightMagenta").getString("status"))
        assertEquals("EMPTY", JSONObject(
            TruthfulStateEngine.inkLevelsJsonFromConsumables(listOf(consumable("Black Ink", 0)))
        ).getJSONObject("v2").getJSONArray("channels").getJSONObject(0).getString("status"))
    }

    @Test
    fun `waste toner stays a supply and never maps to black`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(
            listOf(consumable("Waste Toner Box", 25))
        )
        val root = JSONObject(json)
        assertEquals(-1, root.getInt("K"))
        assertEquals(25, root.getInt("waste_toner_box"))
        val consumables = root.getJSONObject("v2").getJSONArray("consumables")
        assertEquals(1, consumables.length())
        assertEquals("waste", consumables.getJSONObject(0).getString("type"))
        assertEquals(0, root.getJSONObject("v2").getJSONArray("channels").length())
    }

    @Test
    fun `sentinels are preserved in v2 and never become 0 or 100`() {
        val json = TruthfulStateEngine.inkLevelsJsonFromConsumables(
            listOf(
                consumable("Cyan Ink", 60),
                consumable("Magenta Ink", -2)
            )
        )
        val root = JSONObject(json)
        // Legacy key keeps legacy semantics: no real value stays -1.
        assertEquals(-1, root.getInt("M"))
        val channels = root.getJSONObject("v2").getJSONArray("channels")
        val byColor = (0 until channels.length())
            .map { channels.getJSONObject(it) }
            .associateBy { it.getString("colorChannel") }
        assertEquals(-2, byColor.getValue("magenta").getInt("level"))
        assertEquals("UNKNOWN", byColor.getValue("magenta").getString("status"))
    }

    @Test
    fun `no real values returns empty so existing data is preserved`() {
        assertEquals("", TruthfulStateEngine.inkLevelsJsonFromConsumables(emptyList()))
        assertEquals(
            "",
            TruthfulStateEngine.inkLevelsJsonFromConsumables(listOf(consumable("Black Ink", -1)))
        )
    }
}
