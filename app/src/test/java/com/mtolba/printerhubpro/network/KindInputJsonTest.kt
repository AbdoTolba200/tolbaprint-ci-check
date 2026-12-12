package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.PrinterDevice
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 51.2b: the test the rule is reached through, not a hand-made object beside it.
 *
 * The Rust host table pins what the engine decides once it is given these facts. This pins the
 * facts themselves: that the production builder puts the probe's connect states into the input the
 * engine parses, and that the mDNS print-service fact goes out as JSON null (unknown) rather than
 * as false, which would claim a search ran and heard nothing.
 */
class KindInputJsonTest {

    private val device = PrinterDevice(
        id = "test-id",
        name = "Test device",
        ip = "192.168.1.50"
    )

    @Test
    fun theProbeStatesReachTheEngineInputWithTheirPorts() {
        val json = JSONObject(
            PrinterNetworkTools.kindInputJson(
                device,
                mapOf(631 to "refused", 9100 to "refused", 9101 to "timedOut")
            )
        )
        val states = json.getJSONArray("printPortStates")
        assertEquals(3, states.length())
        val byPort = (0 until states.length()).associate { index ->
            val entry = states.getJSONObject(index)
            entry.getInt("port") to entry.getString("state")
        }
        assertEquals("refused", byPort[631])
        assertEquals("refused", byPort[9100])
        assertEquals("timedOut", byPort[9101])
        // Unknown, never false: a search that did not run cannot say a host announced nothing.
        assertTrue(json.isNull("printServiceAnnounced"))
    }

    @Test
    fun aCallerWithNoScanSendsNoStatesAndStillUnknown() {
        val json = JSONObject(PrinterNetworkTools.kindInputJson(device))
        assertEquals(0, json.getJSONArray("printPortStates").length())
        assertTrue(json.isNull("printServiceAnnounced"))
    }
}
