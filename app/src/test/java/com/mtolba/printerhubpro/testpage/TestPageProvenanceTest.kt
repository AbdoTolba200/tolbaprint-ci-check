package com.mtolba.printerhubpro.testpage

import com.mtolba.printerhubpro.model.PrinterDevice
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The line the owner added himself: every TestPage report says it was collected by the TolbaPrint app.
 *
 * Two things are asserted, and they are different:
 *  1. every variant actually carries the sentence, in both languages, built through the real builder;
 *  2. a variant cannot be produced WITHOUT it - [TestPageData.provenance] is derived from two constants and is
 *     not a constructor parameter, and the renderer draws that property rather than a literal. So the sentence
 *     is not something a caller can leave out, and a missing line fails here by name.
 *
 * The second half is a source-level check and says so: the app has no on-device rendering harness, so nothing
 * here proves the pixels. What it proves is that no variant and no caller can drop the line.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TestPageProvenanceTest {

    private fun printer() = PrinterDevice(
        name = "Office Printer",
        ip = "192.168.1.50",
        modelHint = "LaserJet Pro 400",
        brandHint = "HP",
        supportedColorModes = "AUTO,MONO,COLOR"
    )

    private fun build(variant: TestPageVariant) = TestPageDataBuilder.build(
        variant = variant,
        printer = printer(),
        image = TestPageImageData.NONE,
        appVersion = "1.2.3",
        generatedAtMs = 1_700_000_000_000L,
        jobHistory = null
    )

    private fun source(rel: String): String {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        repeat(5) {
            val candidate = File(dir, rel)
            if (candidate.isFile) return candidate.readText()
            dir = dir?.parentFile
        }
        error("$rel not found under ${System.getProperty("user.dir")}")
    }

    @Test
    fun `every report variant carries the provenance line in both languages`() {
        assertEquals(
            "a variant was added or removed; read this test before assuming the new one carries the line",
            5,
            TestPageVariant.entries.size
        )
        // entries, not a hand-written list: a new variant is covered the moment it exists.
        TestPageVariant.entries.forEach { variant ->
            val data = build(variant)
            assertTrue(
                "$variant does not carry the Arabic provenance line",
                data.provenance.contains(TestPageData.PROVENANCE_AR)
            )
            assertTrue(
                "$variant does not carry the English provenance line",
                data.provenance.contains(TestPageData.PROVENANCE_EN)
            )
        }
    }

    @Test
    fun `the line names this app and is not a bare attribution`() {
        val data = build(TestPageVariant.FULL)
        assertEquals(
            "the line is exactly the two halves, so a formatting change cannot quietly drop one",
            "${TestPageData.PROVENANCE_AR} · ${TestPageData.PROVENANCE_EN}",
            data.provenance
        )
        // The claim is about WHICH app collected the report, so the app's name appears in both halves.
        assertEquals("TolbaPrint", 2, Regex("TolbaPrint").findAll(data.provenance).count())
        assertTrue(data.provenance.contains("تطبيق TolbaPrint"))
        assertTrue(data.provenance.contains("the TolbaPrint app"))
        // No leftover template or doubled space from a formatting change.
        assertFalse(data.provenance.contains("\${"))
        assertFalse(data.provenance.contains("  "))
    }

    @Test
    fun `a variant cannot be produced without the line`() {
        // Structural: provenance is derived, so no caller can pass one, pass a different one, or omit it.
        val models = source("src/main/java/com/mtolba/printerhubpro/testpage/TestPageModels.kt")
        val ctor = models.substringAfter("data class TestPageData(").substringBefore(") {")
        assertFalse(
            "TestPageData gained a provenance parameter, so a caller can now supply a different sentence",
            ctor.contains("provenance")
        )
        assertTrue(
            "TestPageData.provenance is no longer derived from the constants",
            models.contains("val provenance: String get() = \"\$PROVENANCE_AR · \$PROVENANCE_EN\"")
        )
        // Structural: the renderer draws that property on every page rather than a sentence of its own, so a
        // page cannot be written without it.
        val renderer = source("src/main/java/com/mtolba/printerhubpro/testpage/TestPagePdfRenderer.kt")
        assertTrue(
            "the page footer no longer draws TestPageData.provenance",
            renderer.contains("\${data.provenance}")
        )
        assertFalse(
            "the renderer writes its own copy of the provenance sentence instead of drawing the property",
            renderer.contains("Collected by the TolbaPrint app")
        )
    }
}
