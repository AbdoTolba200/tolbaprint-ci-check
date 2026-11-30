package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * I-3 (spec §5.3): real SNMP per-consumable readings from a Rust merge result must
 * populate inkLevelsJson {"K","C","M","Y"} — matched by name keywords, waste/drum/
 * maintenance excluded, unmatched channels staying -1 — while a merge without real
 * consumable data must leave the printer's existing ink levels untouched.
 *
 * The fixture is a synthetic Rust merge payload with the same shape/keys
 * (camelCase `levelPercent`) the real Rust merge.rs output carries; its consumables
 * array is extracted exactly the way RustNetBridge.parseMergedCapabilityStatus does.
 * Runs under Robolectric because the mapping JSON round-trips through org.json
 * (stubbed "not mocked" on the bare JVM).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TruthfulStateEngineInkLevelsTest {

    private fun consumablesFromMergeJson(rawJson: String): List<RustNetBridge.MergedConsumable> {
        val obj = JSONObject(rawJson)
        val array = obj.optJSONArray("consumables") ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                add(
                    RustNetBridge.MergedConsumable(
                        name = item.optString("name"),
                        state = item.optString("state", "NOT_REPORTED"),
                        levelPercent = item.optInt("levelPercent", -1),
                        sourceProtocol = item.optString("sourceProtocol")
                    )
                )
            }
        }
    }

    @Test
    fun `real black and cyan readings populate K and C while waste toner is ignored`() {
        // levelPercent values mirror what merge.rs computes: round(level/max*100)
        // only when BOTH level and maxCapacity are real (3600/5000 -> 72,
        // 2400/5000 -> 48); the magenta entry carries the -1 the Rust merge emits
        // for RFC 3805 sentinels (-2/-3) or missing capacity.
        val mergeJson = """
            {
              "ok": true,
              "classification": "Confirmed",
              "traceRequestId": "TEST_MERGE_1",
              "onlineTruth": "ONLINE",
              "consumables": [
                {"name": "Black Toner", "state": "OK", "levelPercent": 72, "sourceProtocol": "SNMP"},
                {"name": "Cyan Toner Cartridge", "state": "OK", "levelPercent": 48, "sourceProtocol": "SNMP"},
                {"name": "Magenta Toner", "state": "NOT_REPORTED", "levelPercent": -1, "sourceProtocol": "SNMP"},
                {"name": "Waste Toner", "state": "OK", "levelPercent": 33, "sourceProtocol": "SNMP"},
                {"name": "Drum Unit", "state": "OK", "levelPercent": 90, "sourceProtocol": "SNMP"},
                {"name": "Maintenance Box", "state": "OK", "levelPercent": 80, "sourceProtocol": "SNMP"}
              ]
            }
        """.trimIndent()

        val inkJson = TruthfulStateEngine.inkLevelsJsonFromConsumables(
            consumablesFromMergeJson(mergeJson)
        )
        assertTrue(inkJson.isNotBlank())
        val ink = JSONObject(inkJson)
        assertEquals(72, ink.optInt("K"))
        assertEquals(48, ink.optInt("C"))
        assertEquals(-1, ink.optInt("M"))
        assertEquals(-1, ink.optInt("Y"))
    }

    @Test
    fun `generic toner or ink names map to the black channel`() {
        val consumables = listOf(
            RustNetBridge.MergedConsumable(name = "Toner Cartridge", state = "OK", levelPercent = 55, sourceProtocol = "SNMP"),
            RustNetBridge.MergedConsumable(name = "Ink Tank", state = "OK", levelPercent = 61, sourceProtocol = "SNMP")
        )
        val ink = JSONObject(TruthfulStateEngine.inkLevelsJsonFromConsumables(consumables))
        assertEquals(55, ink.optInt("K")) // first real match wins
        assertEquals(-1, ink.optInt("C"))
        assertEquals(-1, ink.optInt("M"))
        assertEquals(-1, ink.optInt("Y"))
    }

    @Test
    fun `yellow and magenta channels map by color keyword`() {
        val consumables = listOf(
            RustNetBridge.MergedConsumable(name = "Yellow Ink", state = "OK", levelPercent = 10, sourceProtocol = "SNMP"),
            RustNetBridge.MergedConsumable(name = "Magenta Cartridge", state = "OK", levelPercent = 25, sourceProtocol = "SNMP")
        )
        val ink = JSONObject(TruthfulStateEngine.inkLevelsJsonFromConsumables(consumables))
        assertEquals(25, ink.optInt("M"))
        assertEquals(10, ink.optInt("Y"))
    }

    @Test
    fun `zero percent is a confirmed empty cartridge not a sentinel`() {
        val consumables = listOf(
            RustNetBridge.MergedConsumable(name = "Black Toner", state = "EMPTY", levelPercent = 0, sourceProtocol = "SNMP")
        )
        val ink = JSONObject(TruthfulStateEngine.inkLevelsJsonFromConsumables(consumables))
        assertEquals(0, ink.optInt("K"))
    }

    @Test
    fun `non cartridge consumable telemetry is retained under a stable key`() {
        val consumables = listOf(
            RustNetBridge.MergedConsumable(name = "Waste Toner", state = "OK", levelPercent = 33, sourceProtocol = "SNMP"),
            RustNetBridge.MergedConsumable(name = "Unknown Supply", state = "NOT_REPORTED", levelPercent = -1, sourceProtocol = "SNMP")
        )
        val json = JSONObject(TruthfulStateEngine.inkLevelsJsonFromConsumables(consumables))
        assertEquals(33, json.optInt("waste_toner"))
        assertEquals(false, json.has("unknown_supply"))
    }

    @Test
    fun `applySnapshot writes merge-derived ink levels and preserves existing ones when absent`() {
        val printer = PrinterDevice(
            name = "Office Laser",
            ip = "192.168.1.60",
            inkLevelsJson = "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}"
        )
        val withInk = TruthfulStateEngine.applySnapshot(
            printer,
            TruthfulStateEngine.CoreStatusSnapshot(
                onlineTruth = com.mtolba.printerhubpro.model.PrinterOnlineState.ONLINE,
                reachabilityTruth = com.mtolba.printerhubpro.model.ReachabilityTruth.REACHABLE,
                consumablesTruth = com.mtolba.printerhubpro.model.ConsumableState.OK,
                trayTruth = com.mtolba.printerhubpro.model.TrayTelemetryState.READY,
                paperTruth = PaperTelemetryState.READY,
                errorTruth = com.mtolba.printerhubpro.model.ErrorTelemetryState.NONE,
                capabilityTruth = com.mtolba.printerhubpro.model.CapabilityAvailability.AVAILABLE,
                capabilitiesJson = "{}",
                trayStatusJson = "[]",
                diagnosticsJson = "{}",
                recommendationLines = emptyList(),
                inkLevelsJson = "{\"K\":72,\"C\":48,\"M\":-1,\"Y\":-1}"
            )
        )
        assertEquals(72, JSONObject(withInk.inkLevelsJson).optInt("K"))

        // A merge without real consumable data (inkLevelsJson = "") must NOT wipe
        // previously reported levels.
        val withoutInk = TruthfulStateEngine.applySnapshot(
            withInk,
            TruthfulStateEngine.CoreStatusSnapshot(
                onlineTruth = com.mtolba.printerhubpro.model.PrinterOnlineState.ONLINE,
                reachabilityTruth = com.mtolba.printerhubpro.model.ReachabilityTruth.REACHABLE,
                consumablesTruth = com.mtolba.printerhubpro.model.ConsumableState.OK,
                trayTruth = com.mtolba.printerhubpro.model.TrayTelemetryState.READY,
                paperTruth = PaperTelemetryState.READY,
                errorTruth = com.mtolba.printerhubpro.model.ErrorTelemetryState.NONE,
                capabilityTruth = com.mtolba.printerhubpro.model.CapabilityAvailability.AVAILABLE,
                capabilitiesJson = "{}",
                trayStatusJson = "[]",
                diagnosticsJson = "{}",
                recommendationLines = emptyList(),
                inkLevelsJson = ""
            )
        )
        assertEquals(72, JSONObject(withoutInk.inkLevelsJson).optInt("K"))
    }
}
