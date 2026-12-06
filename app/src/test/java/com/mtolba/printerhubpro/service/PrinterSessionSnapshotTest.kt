package com.mtolba.printerhubpro.service

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM regression tests for the system PrintService DESTINATION mapping
 * (PrintServiceMapping.toSessionSnapshot + friends — pure data, no framework classes).
 *
 * Honesty contract under test:
 *  1. The REAL printer name is preserved (custom name > discovered name > ip) and is
 *     never replaced by the app name.
 *  2. Availability status is truthful: verified-online => IDLE/BUSY, everything else
 *     (offline, unreachable, never verified, stale lastSeen) => UNAVAILABLE.
 *  3. Capability claims exist only for data actually present in the snapshot strings;
 *     nothing is invented to satisfy the framework, so a printer that reported no media
 *     size is left out of the system dialog rather than given a made-up A4.
 */
class PrinterSessionSnapshotTest {

    private val now = 1_735_000_000_000L
    private val fresh = now - 30_000L // 30 s ago

    private fun onlinePrinter(
        id: String = "p1",
        name: String = "HP LaserJet Pro",
        ip: String = "192.168.1.50",
        lastSeen: Long = fresh,
        reachabilityTruth: String = "REACHABLE",
        onlineTruth: String = "ONLINE",
        lastPingOk: Boolean = true,
        customName: String = "",
        supportedPaperSizes: String = "A4,LETTER",
        supportedColorModes: String = "MONO",
        supportedDuplexModes: String = "SIMPLEX",
        supportedResolutions: String = "600,1200",
        defaultPaperSize: String = "A4",
        defaultColorMode: String = "MONO",
        ignored: Boolean = false,
        modelHint: String = ""
    ): PrinterDevice = PrinterDevice(
        id = id,
        name = name,
        ip = ip,
        customName = customName,
        ignored = ignored,
        modelHint = modelHint,
        reachabilityTruth = reachabilityTruth,
        onlineTruth = onlineTruth,
        lastPingOk = lastPingOk,
        lastSeen = lastSeen,
        supportedPaperSizes = supportedPaperSizes,
        supportedColorModes = supportedColorModes,
        supportedDuplexModes = supportedDuplexModes,
        supportedResolutions = supportedResolutions,
        defaultPaperSize = defaultPaperSize,
        defaultColorMode = defaultColorMode
    )

    // ---- 1. Real printer names ----

    @Test
    fun `discovered printer name is preserved as the display name`() {
        val snapshot = PrintServiceMapping.toSessionSnapshot(onlinePrinter(name = "Office HP M404"), now)
        assertEquals("Office HP M404", snapshot.displayName)
        assertEquals("Office HP M404", PrintServiceMapping.displayPrinterName("", "Office HP M404", "192.168.1.50"))
    }

    @Test
    fun `user custom name wins over the discovered name`() {
        val snapshot = PrintServiceMapping.toSessionSnapshot(
            onlinePrinter(name = "Office HP M404", customName = "المكتب"),
            now
        )
        assertEquals("المكتب", snapshot.displayName)
    }

    @Test
    fun `ip is the last-resort display name`() {
        assertEquals("10.0.0.9", PrintServiceMapping.displayPrinterName("", "", "10.0.0.9"))
        assertEquals("", PrintServiceMapping.displayPrinterName("", "", ""))
    }

    @Test
    fun `app name is never substituted for a printer name`() {
        // Even for awkward real names containing "TolbaPrint"-unfriendly characters, the
        // framework must see the printer's own name, not the service/app label.
        val weird = onlinePrinter(name = "/* inkjet !! ??", customName = "")
        assertEquals("/* inkjet !! ??", PrintServiceMapping.toSessionSnapshot(weird, now).displayName)
        val blank = onlinePrinter(name = "", ip = "", customName = "")
        assertTrue("A printer with no name and no ip must not be included",
            !PrintServiceMapping.includePrinterInSession(blank))
    }

    // ---- 2. Destination inclusion (offline printers are exposed, honestly greyed) ----

    @Test
    fun `offline saved printers are still included as destinations`() {
        val offline = onlinePrinter(reachabilityTruth = "UNKNOWN", onlineTruth = "UNKNOWN", lastPingOk = false)
        assertTrue(PrintServiceMapping.includePrinterInSession(offline))
        assertEquals("UNAVAILABLE", PrintServiceMapping.toSessionSnapshot(offline, now).statusToken)
    }

    @Test
    fun `ignored printers are never included`() {
        assertFalse(PrintServiceMapping.includePrinterInSession(onlinePrinter(ignored = true)))
    }

    @Test
    fun `unreachable printers stay included but unavailable`() {
        val unreachable = onlinePrinter(reachabilityTruth = "UNREACHABLE", onlineTruth = "OFFLINE", lastPingOk = false)
        assertEquals("UNAVAILABLE", PrintServiceMapping.toSessionSnapshot(unreachable, now).statusToken)
    }

    // ---- 3. Truthful status mapping (with lastSeen freshness) ----

    @Test
    fun `verified online printer is idle`() {
        assertEquals(
            "IDLE",
            PrintServiceMapping.toSessionSnapshot(
                onlinePrinter(reachabilityTruth = "REACHABLE", onlineTruth = "ONLINE"), now
            ).statusToken
        )
    }

    @Test
    fun `busy printer is busy`() {
        assertEquals("BUSY", PrintServiceMapping.toSessionSnapshot(
            onlinePrinter(onlineTruth = "BUSY"), now
        ).statusToken)
    }

    @Test
    fun `successful last ping alone counts as available`() {
        val pinged = onlinePrinter(
            reachabilityTruth = "UNKNOWN",
            onlineTruth = "UNKNOWN",
            lastPingOk = true
        )
        assertEquals("IDLE", PrintServiceMapping.toSessionSnapshot(pinged, now).statusToken)
    }

    @Test
    fun `stale lastSeen downgrades even a reachable printer to unavailable`() {
        val stale = onlinePrinter(
            reachabilityTruth = "REACHABLE",
            onlineTruth = "ONLINE",
            lastPingOk = true,
            lastSeen = now - PrintServiceMapping.STALE_LAST_SEEN_MS - 1
        )
        assertEquals("UNAVAILABLE", PrintServiceMapping.toSessionSnapshot(stale, now).statusToken)
    }

    @Test
    fun `freshness window boundary is inclusive`() {
        // Exactly at the threshold: still valid. One millisecond past: stale.
        val atThreshold = now - PrintServiceMapping.STALE_LAST_SEEN_MS
        assertEquals("IDLE", PrintServiceMapping.sessionPrinterStatusToken("REACHABLE", "ONLINE", true, atThreshold, now))
        assertEquals(
            "UNAVAILABLE",
            PrintServiceMapping.sessionPrinterStatusToken("REACHABLE", "ONLINE", true, atThreshold - 1, now)
        )
    }

    @Test
    fun `future lastSeen (clock skew) is not treated as stale`() {
        assertEquals("IDLE", PrintServiceMapping.sessionPrinterStatusToken("REACHABLE", "ONLINE", true, now + 60_000, now))
    }

    @Test
    fun `never verified printer is unavailable even when fresh`() {
        val ghost = onlinePrinter(reachabilityTruth = "UNKNOWN", onlineTruth = "UNKNOWN", lastPingOk = false)
        assertEquals("UNAVAILABLE", PrintServiceMapping.toSessionSnapshot(ghost, now).statusToken)
    }

    @Test
    fun `unavailable description tells the user to refresh in TolbaPrint`() {
        val ghost = onlinePrinter(reachabilityTruth = "UNKNOWN", onlineTruth = "UNKNOWN", lastPingOk = false)
        val description = PrintServiceMapping.toSessionSnapshot(ghost, now).description
        assertTrue("Must contain the Arabic offline note", description.contains("غير متاحة الآن"))
    }

    // ---- 4. Capability claims only for present data ----

    @Test
    fun `color is claimed only when the snapshot lists COLOR`() {
        val mono = PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedColorModes = "MONO"), now)
        assertFalse(mono.colorSupported)
        assertFalse(mono.defaultColorIsColor)

        val color = PrintServiceMapping.toSessionSnapshot(
            onlinePrinter(supportedColorModes = "MONO,COLOR", defaultColorMode = "COLOR"), now
        )
        assertTrue(color.colorSupported)
        assertTrue(color.defaultColorIsColor)

        val autoOnly = PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedColorModes = "AUTO"), now)
        assertFalse("AUTO is not proof of color", autoOnly.colorSupported)

        val empty = PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedColorModes = ""), now)
        assertFalse(empty.colorSupported)
    }

    @Test
    fun `duplex is claimed only for explicit snapshot tokens`() {
        val none = PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedDuplexModes = "SIMPLEX"), now)
        assertFalse(none.duplexLong)
        assertFalse(none.duplexShort)

        val both = PrintServiceMapping.toSessionSnapshot(
            onlinePrinter(supportedDuplexModes = "SIMPLEX,DUPLEX_LONG,DUPLEX_SHORT"), now
        )
        assertTrue(both.duplexLong)
        assertTrue(both.duplexShort)

        val autoOnly = PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedDuplexModes = "AUTO"), now)
        assertFalse(autoOnly.duplexLong)
        assertFalse(autoOnly.duplexShort)
    }

    @Test
    fun `media sizes come from the snapshot and are never invented`() {
        val parsed = PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedPaperSizes = "A4,LEGAL"), now)
        assertEquals(listOf("A4", "LEGAL"), parsed.mediaSizeTokens)
        assertEquals("A4", parsed.defaultMediaToken)

        // Nothing reported: nothing is invented, so the token list and the default both stay empty.
        val empty = PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedPaperSizes = ""), now)
        assertTrue("An unreported media size stays unreported", empty.mediaSizeTokens.isEmpty())
        assertEquals("", empty.defaultMediaToken)

        // Unparsable tokens are dropped, not replaced by a made-up A4+Letter minimum.
        val junk = PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedPaperSizes = "FOO,BAZ"), now)
        assertTrue("Junk is not a paper size", junk.mediaSizeTokens.isEmpty())
    }

    @Test
    fun `a printer that reported no media size is not offered to the system dialog`() {
        assertTrue(PrintServiceMapping.includePrinterInSession(onlinePrinter()))
        assertFalse(
            "The framework needs one media size and none is invented, so this printer is left out of the dialog",
            PrintServiceMapping.includePrinterInSession(onlinePrinter(supportedPaperSizes = ""))
        )
    }

    @Test
    fun `default media prefers the persisted default when advertised`() {
        val snapshot = PrintServiceMapping.toSessionSnapshot(
            onlinePrinter(supportedPaperSizes = "A4,LETTER,LEGAL", defaultPaperSize = "LEGAL"), now
        )
        assertEquals("LEGAL", snapshot.defaultMediaToken)
    }

    @Test
    fun `resolution is the reported maximum and nothing when the printer reported none`() {
        // 6.3: this test used to be named "...with the neutral 300 dpi floor" and asserted 300 for
        // every printer that reported nothing. That floor was the bug: a printer reporting 150 was
        // advertised to the system dialog as 300, and a printer reporting nothing was advertised at
        // 300 anyway. The snapshot now carries what the printer said, or null.
        assertEquals(1200, PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedResolutions = "600,1200"), now).resolutionDpi ?: -1)
        assertNull(PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedResolutions = ""), now).resolutionDpi)
        assertNull(PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedResolutions = "junk"), now).resolutionDpi)
        assertEquals(600, PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedResolutions = "150,600"), now).resolutionDpi ?: -1)
        assertNull(PrintServiceMapping.toSessionSnapshot(onlinePrinter(supportedResolutions = "0,-5"), now).resolutionDpi)
    }

    @Test
    fun `description keeps ip and model hint for an available printer`() {
        val description = PrintServiceMapping.toSessionSnapshot(
            onlinePrinter(ip = "192.168.1.50", modelHint = "M404dn"), now
        ).description
        assertEquals("192.168.1.50 | M404dn", description)
    }

    @Test
    fun `degraded performance note appears in the description`() {
        val description = PrintServiceMapping.toSessionSnapshot(
            onlinePrinter(modelHint = "", onlineTruth = "DEGRADED"), now
        ).description
        assertTrue(description.contains("أداء الطابعة منخفض"))
    }

    @Test
    fun `snapshot ids are stable so the framework can track printers`() {
        val a = PrintServiceMapping.toSessionSnapshot(onlinePrinter(id = "stable-id"), now)
        val b = PrintServiceMapping.toSessionSnapshot(
            onlinePrinter(id = "stable-id", onlineTruth = "BUSY"),
            now
        )
        assertEquals(a.printerId, b.printerId)
        assertTrue("Same printer with a changed status must be detected as an update", a != b)
    }
}
