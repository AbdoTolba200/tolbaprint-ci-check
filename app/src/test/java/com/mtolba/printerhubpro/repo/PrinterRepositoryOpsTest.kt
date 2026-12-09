package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.data.PrinterPreset
import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Repository-level tests for the Wave-2 data-path ops (real Room DB + DataStore
 * under Robolectric; the Rust core is inactive here, so PrinterProfileEngine takes
 * its documented Java-fallback path). Test infrastructure follows the proven
 * ExportRedactionTest pattern: NATIVE SQLite mode because the repository drives
 * Room from several threads at once (async init jobs + the test's own suspend
 * calls), which the legacy shadow's per-thread connection tracking cannot handle.
 *
 *  - I-1: saveDiscoveredPrinter rejects a Notice row with a pseudo IP and preserves
 *    a real network printer (defensive gate inside the repository itself).
 *  - I-4: renamePrinter updates `name`, seeds a blank `customName`, and validates
 *    blank/over-long names.
 *  - U-1: printer preset save→apply roundtrip; a color preset on a mono printer
 *    comes back adjusted with the validator's Arabic reason.
 *  - I-5: discoveryHistory maps persisted discovery rows (newest first).
 *
 * The file-backed test database persists across test methods in the same sandbox,
 * so every scenario addresses its own rows by unique IP (like ExportRedactionTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class PrinterRepositoryOpsTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private fun newRepo(): PrinterRepository {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return PrinterRepository(context)
    }

    private suspend fun savedPrinterByIp(repo: PrinterRepository, ip: String): PrinterDevice {
        val saved = repo.printers.first().firstOrNull { it.ip == ip }
        assertNotNull("printer with ip $ip should have been persisted", saved)
        return saved!!
    }

    // ---- I-1: discovery save-path validation ----

    @Test
    fun `saveDiscoveredPrinter rejects notice row with pseudo ip and preserves real printer`() = runBlocking {
        val repo = newRepo()
        val notice = PrinterDevice(
            name = "LAN discovery notice",
            ip = "10.255.77.21",
            category = "Notice",
            connectionType = "LAN",
            connectionAddress = "scan failed: permission missing"
        )
        assertFalse(repo.saveDiscoveredPrinter(notice))
        assertTrue(repo.printers.first().none { it.ip == "10.255.77.21" })

        val real = PrinterDevice(
            name = "HP LaserJet Office",
            ip = "192.168.31.247",
            endpointHost = "192.168.31.247",
            endpointPort = 631,
            ippSupported = true
        )
        assertTrue(repo.saveDiscoveredPrinter(real))
        val savedReal = savedPrinterByIp(repo, "192.168.31.247")
        assertEquals("HP LaserJet Office", savedReal.name)
        repo.deletePrinter(savedReal.id)
    }

    // ---- I-4: rename ----

    @Test
    fun `renamePrinter updates name seeds blank customName and validates input`() = runBlocking {
        val repo = newRepo()
        val printer = PrinterDevice(name = "Old Name", ip = "192.168.44.10")
        assertTrue(repo.saveDiscoveredPrinter(printer))
        val saved = savedPrinterByIp(repo, "192.168.44.10")
        assertTrue("test precondition: customName starts blank", saved.customName.isBlank())

        val renamed = repo.renamePrinter(saved.id, "  طابعة المكتب  ")
        assertEquals("طابعة المكتب", renamed.name)
        // Blank customName is seeded so dedup/merges keep the user's name.
        assertEquals("طابعة المكتب", renamed.customName)

        // Second rename: customName no longer blank, so only `name` moves.
        val renamedAgain = repo.renamePrinter(saved.id, "Second Name")
        assertEquals("Second Name", renamedAgain.name)
        assertEquals("طابعة المكتب", renamedAgain.customName)

        // Validation: blank and over-long names are rejected; unknown id fails loudly.
        assertTrue(runCatching { repo.renamePrinter(saved.id, "   ") }.isFailure)
        assertTrue(runCatching { repo.renamePrinter(saved.id, "x".repeat(81)) }.isFailure)
        assertTrue(runCatching { repo.renamePrinter("no-such-id", "anything") }.isFailure)

        repo.deletePrinter(saved.id)
    }

    // ---- U-1: preset save → apply roundtrip with validation adjustment ----

    @Test
    fun `printer preset save then apply adjusts color preset on mono printer`() = runBlocking {
        val repo = newRepo()
        // capabilityTruth=AVAILABLE + a capabilitiesSync stamp = trusted capability
        // snapshot, so savePrinter keeps the reported option strings (an unconfirmed
        // printer has its snapshot wiped, and the validator then honestly finds no
        // evidence to adjust against).
        val monoPrinter = PrinterDevice(
            name = "Mono Laser",
            ip = "192.168.77.5",
            endpointHost = "192.168.77.5",
            capabilityTruth = CapabilityAvailability.AVAILABLE.name,
            lastCapabilitiesSync = 1L,
            supportedPaperSources = "AUTO,TRAY1",
            supportedPaperSizes = "A4,LETTER",
            supportedColorModes = "MONO",
            supportedDuplexModes = "SIMPLEX"
        )
        assertTrue(repo.saveDiscoveredPrinter(monoPrinter))
        val savedMono = savedPrinterByIp(repo, "192.168.77.5")

        val preset = PrinterPreset(
            name = "ملون سريع",
            paperSource = PaperSource.AUTO.name,
            paperSize = PaperSize.A4.name,
            colorMode = ColorMode.COLOR.name,
            duplexMode = DuplexMode.SIMPLEX.name,
            quality = PrintQuality.NORMAL.name,
            copies = 2
        )
        val presets = repo.savePrinterPreset(savedMono.id, preset)
        assertEquals(listOf("ملون سريع"), presets.map { it.name })

        val application = repo.applyPrinterPreset(savedMono.id, "ملون سريع")
        assertTrue(application.ok)
        assertTrue(application.adjusted)
        assertTrue(application.adjustments.any { it.startsWith("colorMode:") })
        // 50.85: the reason is a key now, not a sentence. The sentence that used to be here said the
        // printer is mono and the colour was turned to black and white; the key says the same thing in
        // the form the screen words, and the adjustment beside it carries the values (COLOR -> MONO).
        assertTrue(application.reasons.contains("PRESET_ADJUSTED_TO_MONO"))
        assertTrue(application.adjustments.any { it.startsWith("colorMode:") && it.contains("MONO") })
        assertEquals(ColorMode.MONO.name, application.resolved?.colorMode?.name)
        assertEquals(PaperSize.A4.name, application.resolved?.paperSize?.name)
        assertEquals(PaperSource.AUTO.name, application.resolved?.paperSource?.name)
        assertEquals(DuplexMode.SIMPLEX.name, application.resolved?.duplexMode?.name)

        // Upsert by name: saving again with the same name replaces, not duplicates.
        val replaced = repo.savePrinterPreset(savedMono.id, preset.copy(copies = 5))
        assertEquals(listOf("ملون سريع"), replaced.map { it.name })

        val remaining = repo.deletePrinterPreset(savedMono.id, "ملون سريع")
        assertTrue(remaining.isEmpty())

        val missing = repo.applyPrinterPreset(savedMono.id, "ملون سريع")
        assertFalse(missing.ok)
        assertEquals("PRESET_NOT_FOUND", missing.error)

        val unknownPrinter = repo.applyPrinterPreset("no-such-printer", "any")
        assertFalse(unknownPrinter.ok)
        assertEquals("PRINTER_NOT_FOUND", unknownPrinter.error)

        repo.deletePrinter(savedMono.id)
    }

    // ---- I-5: discovery history mapping ----

    @Test
    fun `discoveryHistory maps persisted rows newest first`() = runBlocking {
        val repo = newRepo()
        val first = PrinterDevice(name = "History Printer A", ip = "192.168.99.11", endpointHost = "192.168.99.11")
        val second = PrinterDevice(name = "History Printer B", ip = "192.168.99.12", endpointHost = "192.168.99.12")
        assertTrue(repo.saveDiscoveredPrinter(first))
        // Distinct discoveredAt timestamps so the newest-first assertion is deterministic.
        Thread.sleep(5)
        assertTrue(repo.saveDiscoveredPrinter(second))

        val history = repo.discoveryHistory(limit = 50)
        val relevant = history.filter { it["ip"] in setOf("192.168.99.11", "192.168.99.12") }
        assertEquals(2, relevant.size)
        relevant.forEach { record ->
            assertEquals(true, record["wasNew"]) // rows exist only for genuinely-new discoveries
            assertNotNull(record["id"])
            assertNotNull(record["discoveredAt"])
        }
        assertEquals(
            setOf("History Printer A", "History Printer B"),
            relevant.map { it["name"] }.toSet()
        )
        // Newest first: the second save appears before the first's row.
        val indexA = history.indexOfFirst { it["ip"] == "192.168.99.11" }
        val indexB = history.indexOfFirst { it["ip"] == "192.168.99.12" }
        assertTrue(indexB < indexA)

        // Bounded limit is honored.
        assertEquals(1, repo.discoveryHistory(limit = 1).size)

        repo.deletePrinter(savedPrinterByIp(repo, "192.168.99.11").id)
        repo.deletePrinter(savedPrinterByIp(repo, "192.168.99.12").id)
    }

    // ---- §46: an empty protocol list is "unknown", never RAW ----
    // PrinterDevice.supportedProtocolsOrdered() is empty when no flag, endpoint or service type
    // names a protocol. The old code turned that silence into RAW (port 9100) and tried it.
    // COMPILE-RED before the fix: fallbackSequence is private; the fix makes it internal.

    @Test
    fun `fallbackSequence returns empty when the printer reports no protocol`() {
        val repo = newRepo()
        val silent = PrinterDevice(name = "Silent", ip = "192.168.98.1")
        assertTrue(repo.fallbackSequence(silent, PrinterProtocol.AUTO, true, "").isEmpty())
        assertTrue(repo.fallbackSequence(silent, PrinterProtocol.RAW, true, "").isEmpty())
        // allowFallback=false used to take ordered.first(); it must not invent one either.
        assertTrue(repo.fallbackSequence(silent, PrinterProtocol.AUTO, false, "").isEmpty())
    }

    @Test
    fun `fallbackSequence still lists only protocols the printer reported`() {
        val repo = newRepo()
        val lpdOnly = PrinterDevice(name = "LPD", ip = "192.168.98.2", lpdSupported = true)
        assertEquals(listOf(PrinterProtocol.LPD), repo.fallbackSequence(lpdOnly, PrinterProtocol.AUTO, true, ""))
        val raw = PrinterDevice(name = "RAW", ip = "192.168.98.3", rawSupported = true)
        assertEquals(listOf(PrinterProtocol.RAW), repo.fallbackSequence(raw, PrinterProtocol.AUTO, true, ""))
    }

    // ---- §46: the profile engine adds no capability sets of its own ----
    // Characterization test, GREEN before and after the dead-field deletion: apply() on a printer
    // that reported nothing leaves every supported* list blank (unknown), not a vendor default.

    @Test
    fun `profile engine leaves unreported capability lists blank`() {
        val bare = PrinterDevice(name = "Bare", ip = "192.168.98.9")
        val profiled = com.mtolba.printerhubpro.repo.PrinterProfileEngine.apply(bare)
        assertEquals("", profiled.supportedPaperSources)
        assertEquals("", profiled.supportedPaperSizes)
        assertEquals("", profiled.supportedQualities)
        assertEquals("", profiled.supportedColorModes)
        assertEquals("", profiled.supportedDuplexModes)
        assertEquals("", profiled.supportedResolutions)
        assertEquals("", profiled.supportedMediaTypes)
    }
}
