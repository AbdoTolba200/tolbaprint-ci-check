package com.mtolba.printerhubpro.testpage

/**
 * Pure data-model layer for the "TolbaPrint Intelligent Printer Test &
 * Diagnostic Report" (branded test page). NO android.* imports here so the
 * section-content builders are unit-testable on the JVM; the Android PDF
 * renderer (TestPagePdfRenderer) only consumes this data.
 *
 * Truth rules (mirror RELIABILITY_REPORT / Bridge Contract V2 §6):
 *  - Real values only. Absent values render as [NOT_REPORTED_AR]/[NOT_REPORTED_EN]
 *    ("Not reported"), unknown as [UNKNOWN_AR]/[UNKNOWN_EN] — never fabricated.
 *  - Ink sentinels -1/-2/-3 never become 0 or 100.
 *  - The five variants are REAL section subsets of one renderer — each variant
 *    is fully implemented, not a stub.
 */
object TestPageTruth {
    const val NOT_REPORTED_AR = "لم تُبلَّغ"
    const val NOT_REPORTED_EN = "Not reported"
    const val UNKNOWN_AR = "غير معروف"
    const val UNKNOWN_EN = "Unknown"

    const val REPRESENTATIVE_AR = "صورة تمثيلية"
    const val REPRESENTATIVE_EN = "Representative image"

    /** Short bilingual tags naming WHO produced a value on the report. */
    const val SOURCE_PRINTER_AR = "الطابعة"
    const val SOURCE_PRINTER_EN = "Printer"
    const val SOURCE_APP_AR = "التطبيق"
    const val SOURCE_APP_EN = "App"
}

/**
 * Who produced a value shown on the report. Every data row carries one so the
 * reader can tell printer-reported facts from the app's own probing, records
 * and catalog inference. Absent values ("Not reported"/"Unknown") carry NONE —
 * there is no value to attribute.
 */
enum class TestPageSource {
    /** The printer reported this in its own responses (SNMP/IPP/web telemetry). */
    PRINTER,

    /** The app produced this: its probes, its job log, or its catalog inference. */
    APP,

    /** No source tag — used for "Not reported"/"Unknown" placeholders. */
    NONE
}

/** The five real report variants — section subsets of the same renderer. */
enum class TestPageVariant {
    SHORT,
    FULL,
    COLOR,
    MONO,
    CONNECTIVITY;

    companion object {
        /** Tolerant parse; unknown/blank names fall back to FULL (never a fake variant). */
        fun parse(raw: String?): TestPageVariant {
            val token = raw?.trim()?.uppercase(java.util.Locale.US).orEmpty()
            return entries.firstOrNull { it.name == token } ?: FULL
        }
    }
}

/** One honest label/value row of a data section. */
data class TestPageRow(
    val key: String,
    val labelAr: String,
    val labelEn: String,
    val valueAr: String,
    val valueEn: String,
    /** Who produced [valueAr]/[valueEn]; NONE for Not-reported placeholders. */
    val source: TestPageSource = TestPageSource.NONE
) {
    val isReported: Boolean get() = valueAr != TestPageTruth.NOT_REPORTED_AR && valueAr != TestPageTruth.UNKNOWN_AR
}

/** A consumable channel rendered with its REAL reported level (or none). */
data class TestPageConsumable(
    val key: String,
    val nameAr: String,
    val nameEn: String,
    /** null ⇒ NOT reported — the renderer prints "Not reported", never 0%. */
    val levelPercent: Int?,
    val status: String
)

/** One tray entry — paper level only when the printer reported it. */
data class TestPageTray(
    val name: String,
    val state: String,
    val paperLevelPercent: Int?
)

/** Diagnostics split into verified results vs unverified limitations (never mixed). */
data class TestPageDiagnostics(
    val verifiedRows: List<TestPageRow>,
    val unverifiedRows: List<TestPageRow>
)

/**
 * Visual test elements requested for this report. Each value maps to a REAL
 * functional element the renderer draws — quality-judging, not decoration:
 * cmykCalibration, cmyGradients, grayscaleRamp, textClarity (AR+EN multi-size),
 * thinLineLadder, geometryShapes, marginMarks, orientationArrows.
 */
data class TestPageVisualPlan(
    val cmykCalibration: Boolean,
    val cmyGradients: Boolean,
    val grayscaleRamp: Boolean,
    val textClarity: Boolean,
    val thinLineLadder: Boolean,
    val geometryShapes: Boolean,
    val marginMarks: Boolean,
    val orientationArrows: Boolean
)

/** The resolved printer image for the report header block. */
data class TestPageImageData(
    val localPath: String?,
    val source: String,
    val isRepresentative: Boolean
) {
    companion object {
        val NONE = TestPageImageData(localPath = null, source = "none", isRepresentative = false)
    }
}

/**
 * The full report content for ONE variant. [variantSections] selects which
 * sections the renderer draws; every section is fully built (identity is
 * always present) so subsets stay honest — a section that is drawn is real.
 */
data class TestPageData(
    val variant: TestPageVariant,
    val printerName: String,
    val isColorRender: Boolean,
    val colorSupportConfirmed: Boolean,
    val image: TestPageImageData,
    val appVersion: String,
    val generatedAtMs: Long,
    val identity: List<TestPageRow>,
    val capabilities: List<TestPageRow>,
    val consumables: List<TestPageConsumable>,
    val consumableComponents: List<TestPageRow>,
    val trays: List<TestPageTray>,
    val diagnostics: TestPageDiagnostics,
    /**
     * The app's OWN job log for this printer (never printer-reported). Empty
     * when no jobs are recorded OR when the caller did not load the log —
     * [jobHistoryLoaded] tells those two apart so the report stays honest.
     */
    val jobHistory: List<TestPageRow>,
    val jobHistoryLoaded: Boolean,
    val visuals: TestPageVisualPlan,
    val variantLabelAr: String,
    val variantLabelEn: String
) {
    /**
     * Provenance, on every page of every variant: this report was collected by this app and by nothing else.
     *
     * Deliberately DERIVED and not a constructor parameter, so no caller can supply a different sentence and no
     * variant can be built without one. The renderer draws this property; the two constants are the sentence.
     */
    val provenance: String get() = "$PROVENANCE_AR · $PROVENANCE_EN"

    /** Section subsets per variant (identity is always included). */
    val includeCapabilities: Boolean
        get() = variant in setOf(TestPageVariant.FULL, TestPageVariant.COLOR, TestPageVariant.MONO)
    val includeConsumables: Boolean
        get() = variant in setOf(TestPageVariant.FULL, TestPageVariant.COLOR, TestPageVariant.MONO)
    val includeTrays: Boolean get() = variant == TestPageVariant.FULL
    val includeDiagnostics: Boolean
        get() = variant in setOf(TestPageVariant.FULL, TestPageVariant.SHORT, TestPageVariant.CONNECTIVITY)
    val includeJobHistory: Boolean
        get() = variant in setOf(TestPageVariant.FULL, TestPageVariant.SHORT)
    val includeImage: Boolean get() = image.localPath != null

    companion object {
        /** Arabic half of the provenance line. The copy is the app's own, written by the owner. */
        const val PROVENANCE_AR = "جُمع هذا التقرير بواسطة تطبيق TolbaPrint"

        /** English half of the provenance line. */
        const val PROVENANCE_EN = "Collected by the TolbaPrint app"
    }
}

/**
 * Pure aspect-ratio math for image placement (JVM-testable). Computes the
 * largest rect that fits [boxW]×[boxH] while preserving the image's aspect
 * ratio, centered in the box. Invalid inputs (non-positive) produce an empty
 * placement rather than throwing.
 */
data class FittedRect(val x: Float, val y: Float, val width: Float, val height: Float) {
    val isEmpty: Boolean get() = width <= 0f || height <= 0f
}

object TestPageLayoutMath {
    fun fitCentered(
        imageWidth: Int,
        imageHeight: Int,
        boxX: Float,
        boxY: Float,
        boxWidth: Float,
        boxHeight: Float
    ): FittedRect {
        if (imageWidth <= 0 || imageHeight <= 0 || boxWidth <= 0f || boxHeight <= 0f) {
            return FittedRect(boxX, boxY, 0f, 0f)
        }
        val imageAspect = imageWidth.toFloat() / imageHeight.toFloat()
        val boxAspect = boxWidth / boxHeight
        val (w, h) = if (imageAspect >= boxAspect) {
            boxWidth to boxWidth / imageAspect
        } else {
            boxHeight * imageAspect to boxHeight
        }
        val x = boxX + (boxWidth - w) / 2f
        val y = boxY + (boxHeight - h) / 2f
        return FittedRect(x, y, w, h)
    }
}
