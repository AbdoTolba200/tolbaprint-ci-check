package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 6.16 Manual Feed: one token, one source.
 *
 * The row's note on the page says the defect is a manual feed shown under another name, because
 * normalizePaperSource returned MP for manual, mp and bypass while Rust keeps manual a separate kind
 * (ipp_extractor.rs:273-274, its test at :1948). [PaperSourceCatalogTest] already proves the picker's
 * list offers a reported manual feed as itself. What is pinned here is the other half, the one that
 * list does not reach: every place that still reads [PaperSource] - the catalog's own keyword
 * mapping, the capability state's enum list, the preset validator, and the two normalisers in
 * PrinterRepository that decide the stored source list and the empty-tray warning.
 *
 * Each test names the sentence of the row it answers.
 */
class Row6_16ManualFeedIsItsOwnSourceTest {

    /**
     * The shape the flow actually reads: an array of media-source tokens under "trays". Not an array
     * of objects - parseCapabilityArray takes optString per element, so an object array yields no
     * token at all and a test built on one would pass for the wrong reason or fail for one.
     */
    private fun json(vararg trays: String): String =
        """{"trays":[${trays.joinToString(",") { "\"$it\"" }}]}"""

    private fun printer(capabilitiesJson: String) = PrinterDevice(
        id = "p1",
        name = "HP LaserJet Pro",
        ip = "192.168.1.50",
        supportedPaperSizes = "A4",
        capabilitiesJson = capabilitiesJson,
        capabilityTruth = "available"
    )

    // "التغذية اليدوية ... تُعرض باسم آخر" - the manual feed is shown under another name.
    @Test fun `a manual keyword never answers to the multipurpose source`() {
        assertTrue(PresetValidator.matchesPaperSource("manual", PaperSource.MANUAL))
        assertTrue(PresetValidator.matchesPaperSource("Manual Feed", PaperSource.MANUAL))
        assertFalse(
            "a manual token matching MP is exactly how a manual feed was shown as a multipurpose tray",
            PresetValidator.matchesPaperSource("manual", PaperSource.MP)
        )
    }

    // The folding that remains is Rust's own decision: bypass and multipurpose are one feed.
    @Test fun `bypass still answers to the multipurpose source`() {
        assertTrue(PresetValidator.matchesPaperSource("bypass", PaperSource.MP))
        assertTrue(PresetValidator.matchesPaperSource("multi-purpose", PaperSource.MP))
        assertFalse(PresetValidator.matchesPaperSource("bypass", PaperSource.MANUAL))
    }

    // "ولا خيار باسم التغذية اليدوية في القائمة" - no option named the manual feed.
    @Test fun `the enum can name a manual feed and no other value claims its keyword`() {
        assertEquals("manual", PaperSourceCatalog.wire(PaperSource.MANUAL))
        assertEquals("by-pass-tray", PaperSourceCatalog.wire(PaperSource.MP))
        assertEquals(PaperSource.MANUAL, PaperSourceCatalog.sourceFor("manual"))
        val others = PaperSource.entries.filter { it != PaperSource.MANUAL }
        assertTrue(
            "no source other than MANUAL may send the manual keyword",
            others.none { PaperSourceCatalog.wire(it) == "manual" }
        )
    }

    @Test fun `a stored preset naming the manual feed resolves to the manual keyword`() {
        assertEquals("manual", PaperSourceCatalog.resolve("MANUAL", "", "")?.wire)
        assertEquals("manual", PaperSourceCatalog.resolve("manual", "", "")?.wire)
    }

    @Test fun `the stored fallback list keeps the manual feed as its own choice`() {
        val choices = PaperSourceCatalog.choices("", "TRAY1,MANUAL")
        assertEquals(listOf("auto", "tray-1", "manual"), choices.map { it.kind })
        assertEquals("manual", choices.first { it.kind == "manual" }.wire)
    }

    // The capability state the flow and the rules provider read, which used to offer MP for manual.
    @Test fun `a printer that reported only a manual feed offers it and offers no multipurpose tray`() {
        val state = resolveCapabilityState(printer(json("manual")), PrinterProtocol.IPP, false)
        assertTrue("the manual feed must be in the state's sources", state.paperSources.contains(PaperSource.MANUAL))
        assertFalse(
            "a multipurpose tray the printer never reported must not appear",
            state.paperSources.contains(PaperSource.MP)
        )
    }

    @Test fun `a printer that reported a multipurpose tray still gets one`() {
        val state = resolveCapabilityState(printer(json("multipurpose")), PrinterProtocol.IPP, false)
        assertTrue(state.paperSources.contains(PaperSource.MP))
        assertFalse(state.paperSources.contains(PaperSource.MANUAL))
    }

    // The two normalisers in PrinterRepository are private and sit inside a class that needs Room
    // and a live printer, so they cannot be called from a unit test. What can be pinned is the one
    // line that would put the defect back: a manual token answered with the multipurpose source.
    @Test fun `no normaliser folds a manual token into the multipurpose source`() {
        val start = java.io.File("").absoluteFile
        val root = generateSequence(start) { it.parentFile }
            .firstOrNull { java.io.File(it, "settings.gradle").exists() }
            ?: start
        val file = listOf(
            java.io.File(root, "app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt"),
            java.io.File("src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt")
        ).firstOrNull { it.isFile }
        assertNotNull("the guard must find PrinterRepository.kt from ${java.io.File(".").absolutePath}", file)

        val offenders = file!!.readLines().withIndex()
            .filter { (_, line) -> line.contains("\"manual\"") && line.contains("PaperSource.MP") }
            .map { (index, line) -> "PrinterRepository.kt:${index + 1}: ${line.trim()}" }
        assertTrue(
            "a manual token answered with the multipurpose source shows a manual feed under another name:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty()
        )

        // And the two places that used to fold it now name the manual feed, so a later edit that
        // simply deletes those branches fails here rather than in a screenshot.
        val namingManual = file.readLines().count { it.contains("PaperSource.MANUAL") }
        assertTrue(
            "expected both normalisers to name PaperSource.MANUAL, found $namingManual",
            namingManual >= 2
        )
    }
}
