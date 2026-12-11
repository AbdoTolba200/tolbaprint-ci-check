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

    // 32.5, the case that matters most: a plan carrying only a warning still goes. A wrong refusal costs
    // a print the person asked for, which is worse than the mismatch the gate exists to catch.
    @Test fun aPlanCarryingOnlyAWarningStillGoes() {
        val result = DocumentPlanReview.build(
            PrintSettings(printerName = "Office", colour = PrintColour.MONO),
            PrinterCaps(),
            DocumentFacts(totalPages = 4, colourPages = 2)
        )
        assertEquals(true, result["compatible"])
        assertNull(result["refusal"])
        assertFalse(
            "51.69: the review carries no sentence of its own",
            result.containsKey("refusalMessage")
        )
        // The warning is still shown on the sheet: it is information, not a verdict.
        val finding = (result["findings"] as List<*>).single() as Map<*, *>
        assertEquals("COLOUR_CONTENT_TO_MONO", finding["code"])
        assertEquals(false, finding["blocking"])
    }

    // 32.5: the refusal names every blocking finding and never a warning, and the same plan refuses the
    // same way on every run, because the order comes from the check rather than from a set or a map.
    @Test fun aBlockingPlanIsRefusedWithEveryBlockingFindingAndNoWarning() {
        val settings = PrintSettings(printerName = "Office", colour = PrintColour.MONO, duplex = true, copies = 1)
        val caps = PrinterCaps(duplex = false)
        val facts = DocumentFacts(totalPages = 4, colourPages = 2)
        val first = DocumentPlanReview.build(settings, caps, facts)
        val second = DocumentPlanReview.build(settings, caps, facts)
        assertEquals(false, first["compatible"])
        // 32.5: the wire carries a reason key and a flat param map, so the message layer reads machine values
        // instead of splitting a sentence. One blocking finding here, and the warning is not in the map.
        val refusal = first["refusal"] as Map<*, *>
        assertEquals(SubmitRefusalVocabulary.REASON, refusal["reason"])
        val codes = SubmitRefusalVocabulary.codesIn(stringParams(refusal["params"]))
        assertEquals("every blocking finding is named", listOf("DUPLEX_UNSUPPORTED"), codes)
        assertEquals("1", stringParams(refusal["params"])["findingCount"])
        assertFalse(
            "a warning must not read as a reason to refuse",
            codes.contains("COLOUR_CONTENT_TO_MONO")
        )
        // 51.69: the map is the whole of what the host hands over now. The sentence left it, because Dart
        // words the reason key and the codes it names from this map, and a second Arabic sentence beside a
        // machine key is a copy that can only drift.
        assertFalse("the review carries no sentence of its own", first.containsKey("refusalMessage"))
        assertEquals("the same plan refuses with the same map", refusal, second["refusal"])
    }

    // 32.5 / 51.69: the invariant that can break - the refusal exists exactly when the plan is refused, and
    // it always names at least one finding. A refusal that names nothing is a dead button with no reason on
    // it, and the sentence that used to carry that reason now comes from the screen's own table.
    @Test fun theRefusalExistsExactlyWhenThePlanIsRefusedAndAlwaysNamesAFinding() {
        val refused = DocumentPlanReview.build(
            PrintSettings(printerName = "Office", colour = PrintColour.MONO, duplex = true, copies = 1),
            PrinterCaps(duplex = false),
            DocumentFacts(totalPages = 4, colourPages = 2)
        )
        val map = refused["refusal"] as Map<*, *>
        val count = stringParams(map["params"])["findingCount"]?.toIntOrNull() ?: 0
        assertTrue("a refusal must name findings", count > 0)
        assertEquals("the refusal carries its reason key", SubmitRefusalVocabulary.REASON, map["reason"])
        assertFalse("and no sentence beside it", refused.containsKey("refusalMessage"))

        val allowed = DocumentPlanReview.build(
            PrintSettings(printerName = "Office", colour = PrintColour.MONO),
            PrinterCaps(),
            DocumentFacts(totalPages = 4, colourPages = 2)
        )
        assertNull("no refusal, no map", allowed["refusal"])
        assertFalse("no map, no sentence", allowed.containsKey("refusalMessage"))
    }

    private fun stringParams(value: Any?): Map<String, String> =
        (value as Map<*, *>).entries.mapNotNull { (k, v) -> (k as? String)?.let { it to (v as? String ?: "") } }.toMap()

    @Test fun removalGuardTheHostAndConfirmScreenCallTheReviewAndSubmitRefusesBlockingFindings() {
        val root = if (File("src/main").isDirectory) File("..") else File(".")
        val host = File(root, "app/src/main/java/com/mtolba/printerhubpro/FlutterFrontendActivity.kt").readText()
        assertTrue(host.contains("\"getDocumentPlanReview\" ->"))
        assertTrue(host.contains("DocumentPlanReview.build(settings, caps, facts)"))
        val submit = host.substringAfter("private suspend fun submitPrintPlan(")
        assertTrue(submit.indexOf("documentPlanReview(") < submit.indexOf("buildCanonicalPrintPlan("))
        assertTrue(submit.contains("PRINT_SETTINGS_INCOMPATIBLE"))
        // 32.5: the send answers with the refusal the review already decided, and it is read before the
        // plan is built. The message is that refusal, not every finding joined together - a warning in
        // that string read as the reason a job was stopped.
        assertTrue(submit.contains("review[\"refusal\"]"))
        assertTrue(submit.indexOf("review[\"refusal\"]") < submit.indexOf("buildCanonicalPrintPlan("))
        // 32.5: the map decides, so a cast to String here would read a refusal as absent and send the job.
        assertTrue(submit.contains("review[\"refusal\"] as? Map<*, *>"))
        assertFalse(submit.contains("review[\"refusal\"] as? String"))
        // 51.69: the review no longer carries a sentence, so the host's own fallback is what keeps its message
        // from going bare - the reason key plus every code it names. Dart words that key from its own table;
        // the message stays as the record of what the host refused.
        assertTrue(submit.contains("SubmitRefusalVocabulary.codesIn(refusalParams)"))
        assertTrue(submit.contains("refusalCodes.joinToString"))
        assertTrue(submit.contains("refusalReason"))
        assertFalse(submit.contains("(review[\"findings\"] as? List<*>)?.joinToString"))
        val screen = File(root, "flutter_ui/lib/src/screens/print_confirm_screen.dart").readText()
        assertTrue(screen.contains("widget.bridge.documentPlanReview()"))
        assertTrue(screen.contains("documentPlan.review"))
    }
}
