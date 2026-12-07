package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.printing.JobNeeds
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 29.11: the row-writing path is what fills the capability blob, not the caller of the JSON writer.
 *
 * Row29_11DecisionCapabilitiesTest hands the blob straight to PrintDecisionRecordRows.decisionJson, so it
 * proves the record's shape and nothing about the path that writes rows: a record written with a null blob
 * would pass all three of its tests. This goes through PrinterRepository.recordPrintDecision against a real
 * Room database, so it fails if that method stops passing the chosen printer's stored capabilities to
 * decisionJson.
 *
 * Mutation that turns the first test red: drop the second argument at recordPrintDecision, or replace the
 * printerDao read with null. Mutation that turns the second red: coerce the absent blob to "" so the record
 * claims the printer reports no capabilities instead of saying it does not know.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row29_11DecisionRecordCapabilitiesPathTest {

    private val blob = """{"ippBorderlessSupported":true,"ippNumberUp":[1,2,4],"source":"ipp-get-attributes"}"""

    private fun repo() = PrinterRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    /** Writes one decision for the only printer it is given, and reads the row back from the audit trail. */
    private suspend fun storedDecisionJson(repository: PrinterRepository, printerId: String): JSONObject {
        val record = repository.recordPrintDecision(JobNeeds(pages = 1), printerIds = listOf(printerId))
        assertEquals("the decision must choose the only printer it was given", printerId, record.printerId)
        val stored = repository.printDecisionHistory(limit = 200).firstOrNull { it.id == record.id }
        assertNotNull("the decision must be readable back from the audit trail", stored)
        return JSONObject(stored!!.decisionJson)
    }

    @Test
    fun `the written record carries the chosen printer's capability blob`() = runBlocking {
        val repository = repo()
        repository.upsertPrinterRaw(
            PrinterDevice(id = "p29-11-blob", name = "Front desk", ip = "192.168.1.51", capabilitiesJson = blob)
        )
        val json = storedDecisionJson(repository, "p29-11-blob")
        assertTrue("the record must carry a blob, not null", json.opt("capabilitiesAtDecision") is JSONObject)
        val carried = json.getJSONObject("capabilitiesAtDecision")
        assertEquals(setOf("ippBorderlessSupported", "ippNumberUp", "source"), carried.keySet())
        assertTrue(carried.getBoolean("ippBorderlessSupported"))
        assertEquals(3, carried.getJSONArray("ippNumberUp").length())
    }

    @Test
    fun `a chosen printer that stored no capabilities records unknown, not none`() = runBlocking {
        val repository = repo()
        repository.upsertPrinterRaw(
            PrinterDevice(id = "p29-11-blank", name = "Front desk", ip = "192.168.1.52")
        )
        val json = storedDecisionJson(repository, "p29-11-blank")
        assertTrue("the key is written even when there is nothing to write", json.has("capabilitiesAtDecision"))
        assertTrue("unknown capabilities are JSON null", json.isNull("capabilitiesAtDecision"))
    }
}
