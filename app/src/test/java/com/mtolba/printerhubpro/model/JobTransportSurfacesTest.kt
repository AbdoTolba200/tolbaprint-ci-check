package com.mtolba.printerhubpro.model

import com.mtolba.printerhubpro.ai.toAttemptSnapshot
import com.mtolba.printerhubpro.ai.toJson
import com.mtolba.printerhubpro.core.web.toWebJson
import com.mtolba.printerhubpro.printing.JobCentre
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 34.1: the surfaces outside the app UI that read a job's protocol. A job carried over a cable must not tell a
 * browser, an export file or the on-device model that it went over IPP, and each of these is a statement to
 * something other than a human reading a label.
 */
class JobTransportSurfacesTest {

    private fun job(protocolUsed: String, transport: String?) = PrintJob(
        printerName = "test printer",
        printerIp = "192.168.1.50",
        documentName = "doc",
        protocolUsed = protocolUsed,
        transport = transport
    )

    @Test
    fun webJobJsonCarriesTheTransportAndNoProtocolForACableJob() {
        val cable = job("IPP", "USB").toWebJson()
        assertEquals("a cable job has no network protocol", "", cable.getString("protocol"))
        assertEquals("USB", cable.getString("transport"))

        val bluetooth = job("IPP", "BLUETOOTH").toWebJson()
        assertEquals("", bluetooth.getString("protocol"))
        assertEquals("BLUETOOTH", bluetooth.getString("transport"))

        val network = job("IPP", "NETWORK").toWebJson()
        assertEquals("IPP", network.getString("protocol"))
        assertEquals("NETWORK", network.getString("transport"))

        val legacy = job("IPP", null).toWebJson()
        assertEquals("a row with no recorded transport keeps its stored protocol", "IPP", legacy.getString("protocol"))
        assertEquals("and reports no transport rather than inventing one", "", legacy.getString("transport"))
    }

    @Test
    fun modelSnapshotCarriesTheTransportAndDropsTheProtocolForACableJob() {
        val cable = job("IPP", "USB").toAttemptSnapshot()
        assertEquals("", cable.protocol)
        assertEquals("USB", cable.transport)
        val cableJson = cable.toJson()
        assertFalse("the model must not be handed a protocol field for a job that never spoke one", cableJson.has("protocol"))
        assertEquals("USB", cableJson.getString("transport"))

        val network = job("LPD", "NETWORK").toAttemptSnapshot()
        assertEquals("LPD", network.protocol)
        assertEquals("NETWORK", network.transport)
        val networkJson = network.toJson()
        assertEquals("LPD", networkJson.getString("protocol"))
        assertEquals("NETWORK", networkJson.getString("transport"))

        val legacy = job("IPP", null).toAttemptSnapshot()
        assertEquals("a pre-v22 row keeps its stored protocol in the snapshot", "IPP", legacy.protocol)
        assertFalse("no recorded transport means no transport field, not an empty one", legacy.toJson().has("transport"))
    }

    @Test
    fun exportCarriesTheTransportAndTheNetworkProtocolOnly() {
        val csv = JobCentre.csv(listOf(job("IPP", "USB"), job("RAW", "NETWORK")))
        val lines = csv.split("\n")
        val header = lines[0].split(",")
        val protocolIdx = header.indexOf("protocol")
        val transportIdx = header.indexOf("transport")
        assertTrue("the export must have a transport column", transportIdx >= 0)
        assertEquals("transport sits next to protocol", protocolIdx + 1, transportIdx)

        val cableRow = lines[1].split(",")
        assertEquals("a cable job exports no protocol", "\"\"", cableRow[protocolIdx])
        assertEquals("\"USB\"", cableRow[transportIdx])
        val networkRow = lines[2].split(",")
        assertEquals("\"RAW\"", networkRow[protocolIdx])
        assertEquals("\"NETWORK\"", networkRow[transportIdx])

        val root = JSONObject(JobCentre.json(listOf(job("IPP", "USB"), job("IPP", null))))
        val jobs = root.getJSONArray("jobs")
        assertEquals("", jobs.getJSONObject(0).getString("protocol"))
        assertEquals("USB", jobs.getJSONObject(0).getString("transport"))
        assertEquals("a legacy row exports its stored protocol", "IPP", jobs.getJSONObject(1).getString("protocol"))
        assertTrue("a legacy row exports a null transport, not an empty string", jobs.getJSONObject(1).isNull("transport"))
    }

    @Test
    fun searchFindsACableJobByItsTransport() {
        assertTrue(JobCentre.matches(job("IPP", "USB"), "usb"))
        assertTrue(JobCentre.matches(job("IPP", "BLUETOOTH"), "bluetooth"))
        assertFalse(JobCentre.matches(job("IPP", "NETWORK"), "usb"))
    }
}
