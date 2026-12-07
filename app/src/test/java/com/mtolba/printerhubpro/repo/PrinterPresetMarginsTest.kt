package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.data.PrinterPreset
import com.mtolba.printerhubpro.model.PrinterDevice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Spec 7.4: applying a preset must not invent a margins value. A preset carries no margins
 * field, so the margins come from the printer's own stored default, the same way every other
 * blank preset field falls back. Setup follows PrinterRepositoryOpsTest (real Room + DataStore
 * under Robolectric, native SQLite mode, one unique IP per scenario).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PrinterPresetMarginsTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private fun newRepo(): PrinterRepository =
        PrinterRepository(InstrumentationRegistry.getInstrumentation().targetContext)

    private suspend fun savedByIp(repo: PrinterRepository, ip: String): PrinterDevice {
        val saved = repo.printers.first().firstOrNull { it.ip == ip }
        assertNotNull("printer with ip $ip should have been persisted", saved)
        return saved!!
    }

    @Test
    fun `applying a preset keeps the printer's own default margins and not a literal Normal`() = runBlocking {
        val repo = newRepo()
        val printer = PrinterDevice(
            name = "Photo Printer",
            ip = "192.168.78.5",
            endpointHost = "192.168.78.5",
            defaultMargins = "صورة"
        )
        assertTrue(repo.saveDiscoveredPrinter(printer))
        val saved = savedByIp(repo, "192.168.78.5")
        repo.savePrinterPreset(saved.id, PrinterPreset(name = "Draft", paperSize = "A4"))

        val application = repo.applyPrinterPreset(saved.id, "Draft")

        assertEquals("صورة", application.resolved?.margins)
        assertTrue("no adjustment is claimed for margins", application.adjustments.none { it.startsWith("margins") })
        repo.deletePrinter(saved.id)
    }

    @Test
    fun `a printer with no stored default margins gets none invented`() = runBlocking {
        val repo = newRepo()
        val printer = PrinterDevice(
            name = "Bare Printer",
            ip = "192.168.78.6",
            endpointHost = "192.168.78.6",
            defaultMargins = ""
        )
        assertTrue(repo.saveDiscoveredPrinter(printer))
        val saved = savedByIp(repo, "192.168.78.6")
        repo.savePrinterPreset(saved.id, PrinterPreset(name = "Draft", paperSize = "A4"))

        val application = repo.applyPrinterPreset(saved.id, "Draft")

        assertEquals("", application.resolved?.margins)
        repo.deletePrinter(saved.id)
    }
}
