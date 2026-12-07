package com.mtolba.printerhubpro.acceptance

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rows 2.5 and 2.6, source level only.
 *
 * 2.5: the 21 JNI exports the Rust README lists each exist as a symbol in native/printer_core/src/lib.rs.
 * A SYMBOL IS NOT A BEHAVIOUR. Rust behaviour is unverified by this test: no export is called, the
 * library is not loaded. At head lib.rs holds 24 exports, so the README's "21" is out of date by
 * IppLastTlsFingerprint, IppSetCredentials and IppSetTlsPin; the test asserts the 21 are a subset.
 * Missing from Rust as far as the README shows: protocol selection and job-status polling beyond IPP
 * Get-Job-Attributes, and the 12.x diagnostics (Kotlin's PrinterTestRunner does them).
 *
 * 2.6: the six kinds that have their own Room table are asserted by table name. The rest are a
 * documented gap list, asserted as the model sees them today:
 *  - Printer Capabilities: a column (capabilitiesJson) on printers, not its own store.
 *  - Tray Information: a column (trayStatusJson) on printers.
 *  - Print Presets: PrinterPresetStore, not Room.
 *  - Application Preferences and AI Settings: AppSettings via SettingsStore.
 *  - Printer Profiles: NO entity and NO store found. The spec asks for an independent profile per
 *    device. This is a real gap and the test records it as one (it fails if a profile entity appears
 *    without the gap list being updated, which is the intended prompt).
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row2_5_2_6ArchitectureTest {
    private val repoRoot: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .first { File(it, "settings.gradle").exists() || File(it, "settings.gradle.kts").exists() }
    private val models = File(repoRoot, "app/src/main/java/com/mtolba/printerhubpro/model/Models.kt").readText()

    private val readmeExports = listOf(
        "NormalizeIdentity", "ConfidenceScore", "DetectVendor", "DetectModelFamily", "AnalyzeIdentity",
        "ClassifyEndpoint", "IppGetPrinterAttributes", "IppGetJobAttributes", "IppCancelJob", "IppPrintJob",
        "SnmpProbe", "PjlProbe", "MergeCapabilityStatus", "TcpProbe", "TcpSend", "LpdSend",
        "AdaptiveProbe", "AdaptiveProbeMany", "StartDiscovery", "ProbeHost", "QueryCapabilities"
    )

    @Test fun `row 2-5 the 21 documented exports exist as symbols in lib rs`() {
        val lib = File(repoRoot, "native/printer_core/src/lib.rs").readText()
        assertEquals(21, readmeExports.size)
        val missing = readmeExports.filter { !lib.contains("RustNetBridge_native$it") }
        assertTrue("exports missing from lib.rs: $missing", missing.isEmpty())
    }

    @Test fun `row 2-6 six kinds have their own table`() {
        listOf("printers", "print_jobs", "job_events", "supplies_history", "diagnostics_history", "discovery_history")
            .forEach { assertTrue("no table $it", models.contains("tableName = \"$it\"")) }
    }

    @Test fun `row 2-6 the kinds without their own table are recorded as columns or other stores`() {
        assertTrue(models.contains("capabilitiesJson"))
        assertTrue(models.contains("trayStatusJson"))
        assertTrue(models.contains("aiProviderId"))
    }

    @Test fun `row 2-6 printer profiles have no entity yet - documented gap`() {
        val entityTables = Regex("""tableName\s*=\s*"([a-z_]+)"""").findAll(models).map { it.groupValues[1] }.toList()
        assertTrue("a profile table appeared; update the gap list: $entityTables", entityTables.none { "profile" in it })
    }
}
