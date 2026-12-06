package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.*
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class DocumentPlanReviewTest {
    // 32.3: the sheet gained the margins and scaling rows, so it is twelve rather than ten.
    @Test fun previewCarriesEveryPlanRowAndUnsupportedDuplexHasAnActionableFix() {
        val result = DocumentPlanReview.build(
            PrintSettings(printerName = "Office", mediaSize = "A4", duplex = true, copies = 2),
            PrinterCaps(duplex = false), DocumentFacts(totalPages = 3)
        )
        assertEquals(12, (result["lines"] as List<*>).size)
        assertEquals(6, result["impressions"])
        assertEquals(false, result["compatible"])
        val finding = (result["findings"] as List<*>).single() as Map<*, *>
        assertEquals("DUPLEX_UNSUPPORTED", finding["code"])
        assertTrue((finding["fix"] as String).isNotBlank())
    }

    @Test fun unknownCapabilitiesDoNotInventAnIncompatibility() {
        val result = DocumentPlanReview.build(
            PrintSettings(duplex = true), PrinterCaps(), DocumentFacts()
        )
        assertEquals(true, result["compatible"])
        assertTrue((result["findings"] as List<*>).isEmpty())
        assertTrue((result["missing"] as List<*>).isNotEmpty())
    }

    @Test fun removalGuardTheHostAndConfirmScreenCallTheReviewAndSubmitRefusesBlockingFindings() {
        val root = if (File("src/main").isDirectory) File("..") else File(".")
        val host = File(root, "app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
        assertTrue(host.contains("\"getDocumentPlanReview\" ->"))
        assertTrue(host.contains("DocumentPlanReview.build(settings, caps, facts)"))
        val submit = host.substringAfter("private suspend fun submitPrintPlan(")
        assertTrue(submit.indexOf("documentPlanReview(") < submit.indexOf("buildCanonicalPrintPlan("))
        assertTrue(submit.contains("PRINT_SETTINGS_INCOMPATIBLE"))
        val screen = File(root, "flutter_ui/lib/src/screens/print_confirm_screen.dart").readText()
        assertTrue(screen.contains("widget.bridge.documentPlanReview()"))
        assertTrue(screen.contains("documentPlan.review"))
    }
}
