package com.mtolba.printerhubpro.testpage

import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pure-logic tests for the branded test-page data mapping (no PDF rendering —
 * that needs on-device instrumentation). Covers:
 *  - ink sentinel mapping (-1/-2/-3 never become 0/100),
 *  - grayscale decision derived ONLY from the color capability evidence,
 *  - the five REAL variant section subsets,
 *  - aspect-ratio math for image embedding,
 *  - honest "Not reported" rendering for absent values,
 *  - tray paper level only when reported.
 * Robolectric is required only because org.json is an android.jar stub on the JVM.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TestPageDataBuilderTest {

    private fun printer(
        supportedColorModes: String = "AUTO,MONO,COLOR",
        inkLevelsJson: String = "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}",
        trayStatusJson: String = "[]",
        serialHint: String = "",
        modelHint: String = "LaserJet Pro 400",
        brandHint: String = "HP"
    ) = PrinterDevice(
        name = "Office Printer",
        ip = "192.168.1.50",
        serialHint = serialHint,
        modelHint = modelHint,
        brandHint = brandHint,
        supportedColorModes = supportedColorModes,
        inkLevelsJson = inkLevelsJson,
        trayStatusJson = trayStatusJson
    )

    private fun build(
        variant: TestPageVariant = TestPageVariant.FULL,
        printer: PrinterDevice = printer()
    ) = TestPageDataBuilder.build(
        variant = variant,
        printer = printer,
        image = TestPageImageData.NONE,
        appVersion = "1.2.3",
        generatedAtMs = 1_700_000_000_000L
    )

    // ---- sentinel mapping ----

    @Test
    fun inkSentinelsNeverBecomePercentages() {
        val p = printer(inkLevelsJson = "{\"K\":42,\"C\":-1,\"M\":-2,\"Y\":-3}")
        val consumables = build(printer = p).consumables
        assertEquals(4, consumables.size)

        val black = consumables.first { it.key == "K" }
        assertEquals(42, black.levelPercent)
        assertEquals("OK", black.status)

        val cyan = consumables.first { it.key == "C" }
        assertNull("NOT_REPORTED sentinel must not surface a percentage", cyan.levelPercent)
        assertEquals("NOT_REPORTED", cyan.status)

        val magenta = consumables.first { it.key == "M" }
        assertNull(magenta.levelPercent)
        assertEquals("UNKNOWN", magenta.status)

        val yellow = consumables.first { it.key == "Y" }
        assertNull(yellow.levelPercent)
        assertEquals("UNSUPPORTED", yellow.status)
    }

    @Test
    fun zeroAndFifteenMapToRealLevels() {
        val p = printer(inkLevelsJson = "{\"K\":0,\"C\":15,\"M\":16,\"Y\":100}")
        val consumables = build(printer = p).consumables
        assertEquals(0, consumables.first { it.key == "K" }.levelPercent)
        assertEquals("EMPTY", consumables.first { it.key == "K" }.status)
        assertEquals("LOW", consumables.first { it.key == "C" }.status)
        assertEquals("OK", consumables.first { it.key == "M" }.status)
        assertEquals(100, consumables.first { it.key == "Y" }.levelPercent)
    }

    @Test
    fun blankInkJsonMeansNoFabricatedChannels() {
        val p = printer(inkLevelsJson = "")
        assertTrue(build(printer = p).consumables.isEmpty())
    }

    // ---- grayscale decision ----

    @Test
    fun grayscaleDecisionComesFromColorCapability() {
        assertTrue(TestPageDataBuilder.colorSupportConfirmed(printer(supportedColorModes = "AUTO,MONO,COLOR")))
        assertFalse(TestPageDataBuilder.colorSupportConfirmed(printer(supportedColorModes = "MONO")))
        assertFalse("blank evidence must not confirm color", TestPageDataBuilder.colorSupportConfirmed(printer(supportedColorModes = "")))
    }

    @Test
    fun monoVariantForcesGrayscaleEvenOnColorPrinter() {
        val full = build(variant = TestPageVariant.FULL, printer = printer(supportedColorModes = "COLOR"))
        assertTrue(full.isColorRender)
        val mono = build(variant = TestPageVariant.MONO, printer = printer(supportedColorModes = "COLOR"))
        assertFalse("explicit MONO variant renders grayscale", mono.isColorRender)
    }

    @Test
    fun unconfirmedColorSupportRendersGrayscaleWithLimitation() {
        val data = build(printer = printer(supportedColorModes = ""))
        assertFalse(data.isColorRender)
        assertFalse(data.colorSupportConfirmed)
        assertTrue(
            "unconfirmed color must surface as an UNVERIFIED limitation, not a result",
            data.diagnostics.unverifiedRows.any { it.key == "limitColor" }
        )
        assertTrue(data.diagnostics.verifiedRows.none { it.key == "limitColor" })
    }

    // ---- variant section subsets (5 REAL variants) ----

    @Test
    fun fullVariantIncludesEverySectionAndAllVisuals() {
        val data = build(variant = TestPageVariant.FULL)
        assertTrue(data.includeCapabilities)
        assertTrue(data.includeConsumables)
        assertTrue(data.includeTrays)
        assertTrue(data.includeDiagnostics)
        val v = data.visuals
        assertTrue(v.cmykCalibration && v.cmyGradients && v.grayscaleRamp && v.textClarity)
        assertTrue(v.thinLineLadder && v.geometryShapes && v.marginMarks && v.orientationArrows)
    }

    @Test
    fun shortVariantIsIdentityPlusDiagnosticsPlusQuickVisuals() {
        val data = build(variant = TestPageVariant.SHORT)
        assertFalse(data.includeCapabilities)
        assertFalse(data.includeConsumables)
        assertFalse(data.includeTrays)
        assertTrue(data.includeDiagnostics)
        assertTrue(data.visuals.grayscaleRamp)
        assertTrue(data.visuals.textClarity)
        assertTrue(data.visuals.marginMarks)
        assertFalse(data.visuals.cmykCalibration)
        assertFalse(data.visuals.thinLineLadder)
    }

    @Test
    fun colorVariantFocusesOnColorElements() {
        val data = build(variant = TestPageVariant.COLOR)
        assertTrue(data.includeCapabilities)
        assertTrue(data.includeConsumables)
        assertTrue(data.visuals.cmykCalibration)
        assertTrue(data.visuals.cmyGradients)
        assertFalse(data.visuals.grayscaleRamp)
        assertFalse(data.includeTrays)
    }

    @Test
    fun monoVariantFocusesOnMonoElements() {
        val data = build(variant = TestPageVariant.MONO)
        assertTrue(data.visuals.grayscaleRamp)
        assertTrue(data.visuals.thinLineLadder)
        assertTrue(data.visuals.geometryShapes)
        assertFalse(data.visuals.cmykCalibration)
        assertFalse(data.visuals.cmyGradients)
    }

    @Test
    fun connectivityVariantKeepsDiagnosticsAndDropsSupplies() {
        val data = build(variant = TestPageVariant.CONNECTIVITY)
        assertTrue(data.includeDiagnostics)
        assertFalse(data.includeCapabilities)
        assertFalse(data.includeConsumables)
        assertFalse(data.includeTrays)
        assertTrue(data.visuals.marginMarks)
    }

    @Test
    fun identityIsAlwaysPresentForEveryVariant() {
        TestPageVariant.entries.forEach { variant ->
            assertTrue(build(variant = variant).identity.isNotEmpty())
        }
    }

    // ---- tolerant variant parse ----

    @Test
    fun variantParseIsTolerantAndNeverFake() {
        assertEquals(TestPageVariant.SHORT, TestPageVariant.parse("short"))
        assertEquals(TestPageVariant.CONNECTIVITY, TestPageVariant.parse("Connectivity"))
        assertEquals(TestPageVariant.FULL, TestPageVariant.parse(null))
        assertEquals(TestPageVariant.FULL, TestPageVariant.parse("nonsense"))
        assertEquals(TestPageVariant.FULL, TestPageVariant.parse(""))
    }

    // ---- honest identity rendering ----

    @Test
    fun absentIdentityFieldsRenderNotReported() {
        val data = build(printer = printer(serialHint = ""))
        val serial = data.identity.first { it.key == "serial" }
        assertEquals(TestPageTruth.NOT_REPORTED_AR, serial.valueAr)
        assertEquals(TestPageTruth.NOT_REPORTED_EN, serial.valueEn)
        assertFalse(serial.isReported)
    }

    @Test
    fun presentIdentityFieldsCarryRealValues() {
        val data = build(printer = printer(serialHint = "CNB1X23456"))
        val serial = data.identity.first { it.key == "serial" }
        assertEquals("CNB1X23456", serial.valueEn)
        assertTrue(serial.isReported)
    }

    @Test
    fun firmwareWithoutEvidenceIsNotReported() {
        val data = build(printer = printer())
        assertEquals(TestPageTruth.NOT_REPORTED_EN, data.identity.first { it.key == "firmware" }.valueEn)
    }

    // ---- trays ----

    @Test
    fun trayPaperLevelOnlyWhenReported() {
        val trays = TestPageDataBuilder.parseTrays(
            printer(
                trayStatusJson =
                    "[{\"source\":\"Tray 1\",\"state\":\"Ready\",\"levelPercent\":67}," +
                    "{\"source\":\"MP Tray\",\"state\":\"Unknown\",\"levelPercent\":-1}]"
            )
        )
        assertEquals(2, trays.size)
        assertEquals(67, trays[0].paperLevelPercent)
        assertNull("sentinel paper level must NOT become a percentage", trays[1].paperLevelPercent)
    }

    @Test
    fun blankTrayJsonMeansEmptyTrayList() {
        assertTrue(TestPageDataBuilder.parseTrays(printer(trayStatusJson = "")).isEmpty())
        assertTrue(TestPageDataBuilder.parseTrays(printer(trayStatusJson = "[]")).isEmpty())
    }

    // ---- aspect-ratio math ----

    @Test
    fun wideImageFitsBoxWidthAndCentersVertically() {
        val fit = TestPageLayoutMath.fitCentered(400, 200, 0f, 0f, 200f, 200f)
        assertEquals(200f, fit.width, 0.01f)
        assertEquals(100f, fit.height, 0.01f)
        assertEquals(0f, fit.x, 0.01f)
        assertEquals(50f, fit.y, 0.01f)
    }

    @Test
    fun tallImageFitsBoxHeightAndCentersHorizontally() {
        val fit = TestPageLayoutMath.fitCentered(100, 300, 0f, 0f, 300f, 100f)
        assertEquals(33.33f, fit.width, 0.05f)
        assertEquals(100f, fit.height, 0.01f)
        assertEquals((300f - 33.33f) / 2f, fit.x, 0.05f)
        assertEquals(0f, fit.y, 0.01f)
    }

    @Test
    fun invalidImageDimensionsProduceEmptyPlacement() {
        val fit = TestPageLayoutMath.fitCentered(0, 0, 0f, 0f, 200f, 200f)
        assertTrue(fit.isEmpty)
    }

    // ---- no fabricated data anywhere ----

    @Test
    fun unprobedConsumablesTruthStaysUnverified() {
        // Default printer: consumablesTruth = NOT_REPORTED → limitation row present.
        val data = build(printer = printer())
        assertTrue(data.diagnostics.unverifiedRows.any { it.key == "limitConsumables" })
    }

    @Test
    fun verifiedDiagnosticsCarryRealConnectionState() {
        val data = build(printer = printer().copy(onlineTruth = "ONLINE"))
        val connTest = data.diagnostics.verifiedRows.first { it.key == "connTest" }
        assertEquals("Responding", connTest.valueEn)
    }
}
