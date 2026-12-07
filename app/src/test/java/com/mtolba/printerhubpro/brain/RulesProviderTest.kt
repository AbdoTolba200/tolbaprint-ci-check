package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RulesProviderTest {
    private val rules = RulesProvider()

    private fun run(r: BrainRequest) = runBlocking { rules.decide(r) }

    @Test fun mostFrequentChoiceWinsFromHistory() {
        val color = BASE.copy(colorMode = ColorMode.COLOR)
        val h = listOf(
            past(at = 1, choice = color), past(at = 2, choice = BASE), past(at = 3, choice = color),
            past(at = 4, choice = color), past(at = 5, choice = BASE), past(at = 6, choice = color)
        )
        val out = run(suggest(history = h)) as BrainResult.Settings
        assertEquals(ColorMode.COLOR, out.suggestion.colorMode)
        assertEquals(ReasonKey.FROM_RECENT_PRINTS, out.meta.reason)
        assertTrue(out.meta.confidence > 0.6f)
    }

    @Test fun tieGoesToTheNewestPrint() {
        val duplex = BASE.copy(duplexMode = DuplexMode.DUPLEX_LONG)
        val h = listOf(past(at = 1, choice = BASE), past(at = 2, choice = BASE), past(at = 3, choice = duplex), past(at = 9, choice = duplex), past(at = 4, choice = BASE), past(at = 5, choice = duplex))
        val out = run(suggest(history = h)) as BrainResult.Settings
        assertEquals(DuplexMode.DUPLEX_LONG, out.suggestion.duplexMode)
    }

    @Test fun failedAndOtherKindAndTooFewPrintsAreIgnored() {
        val color = BASE.copy(colorMode = ColorMode.COLOR, quality = PrintQuality.HIGH)
        val h = listOf(
            past(at = 1, choice = color, ok = false), past(at = 2, choice = color, ok = false), past(at = 3, choice = color, ok = false),
            past(kind = DocKind.PHOTO, at = 4, choice = color), past(kind = DocKind.PHOTO, at = 5, choice = color),
            past(at = 6, choice = color), past(at = 7, choice = color)
        )
        val out = run(suggest(history = h)) as BrainResult.Settings
        // Only 2 successful text prints: below the minimum, so the per-kind default applies, not history.
        assertEquals(ReasonKey.DOC_TYPE_DEFAULT, out.meta.reason)
        assertEquals(ColorMode.MONO, out.suggestion.colorMode)
    }

    @Test fun otherPrintersHistoryIsUsedOnlyWhenThisPrinterHasTooFew() {
        val color = BASE.copy(colorMode = ColorMode.COLOR)
        val h = (1..4).map { past(printer = "other", at = it.toLong(), choice = color) }
        val out = run(suggest(history = h)) as BrainResult.Settings
        assertEquals(ColorMode.COLOR, out.suggestion.colorMode)
        val own = h + (10..12).map { past(printer = "p1", at = it.toLong(), choice = BASE) }
        val out2 = run(suggest(history = own)) as BrainResult.Settings
        assertEquals(ColorMode.MONO, out2.suggestion.colorMode)
    }

    @Test fun defaultsByKindAndLongDocumentsGetDuplex() {
        val photo = run(suggest(format = FileFormat.IMAGE)) as BrainResult.Settings
        assertEquals(ColorMode.COLOR, photo.suggestion.colorMode)
        assertEquals(PrintQuality.HIGH, photo.suggestion.quality)
        val long = run(suggest(format = FileFormat.PDF, pages = 12)) as BrainResult.Settings
        assertEquals(DuplexMode.DUPLEX_LONG, long.suggestion.duplexMode)
        val short = run(suggest(format = FileFormat.PDF, pages = 2)) as BrainResult.Settings
        assertEquals(DuplexMode.SIMPLEX, short.suggestion.duplexMode)
    }

    @Test fun unknownKindChangesNothingWithZeroConfidence() {
        val out = run(suggest(format = FileFormat.OTHER)) as BrainResult.Settings
        assertEquals(BASE, out.suggestion)
        assertEquals(0f, out.meta.confidence, 0f)
        assertEquals(ReasonKey.NO_CHANGE, out.meta.reason)
    }

    @Test fun everyFaultHasBetweenOneAndThreeActions() {
        FaultCode.values().forEach { f ->
            val out = run(BrainRequest.ExplainFault(f, facts())) as BrainResult.Fault
            assertTrue("$f", out.actions.size in 1..3)
            assertEquals(BrainSource.RULES, out.meta.source)
        }
    }

    @Test fun classifyByFormat() {
        fun k(f: FileFormat) = (run(BrainRequest.ClassifyDocument(DocFacts(f, 1, 1))) as BrainResult.Classification).kind
        assertEquals(DocKind.PHOTO, k(FileFormat.IMAGE))
        assertEquals(DocKind.SPREADSHEET, k(FileFormat.XLSX))
        assertEquals(DocKind.SLIDES, k(FileFormat.PPTX))
        assertEquals(DocKind.TEXT_DOCUMENT, k(FileFormat.PDF))
        assertEquals(DocKind.OTHER, k(FileFormat.OTHER))
    }

    @Test fun scanNameIsFileSafeAndPassesTheStructuralGate() {
        val req = BrainRequest.NameScan(DocKind.RECEIPT, 2026, 12, 1, 7)
        val out = run(req) as BrainResult.ScanName
        assertEquals("Scan_receipt_2026-12-01_007", out.name)
        assertEquals(out, StructuralGate.validate(req, out))
    }

    // ---- Spec 50.5: with no prior settings, safe settings derived from the printer's confirmed
    // capabilities. Each test below starts from an empty history, so only the default path is read.

    @Test fun row50_5_monoOnlyPrinterGetsNoColourDefaultForAPhoto() {
        val out = run(suggest(format = FileFormat.IMAGE, printer = facts(colors = "MONO"))) as BrainResult.Settings
        assertEquals(ColorMode.MONO, out.suggestion.colorMode)
        assertEquals(PrintQuality.HIGH, out.suggestion.quality)
        assertEquals(ReasonKey.PRINTER_LIMITS, out.meta.reason)
    }

    @Test fun row50_5_aPrinterThatReportedNoColourListStillGetsTheDocumentKindDefault() {
        val silent = facts(sizes = "", colors = "", duplex = "", sources = "")
        val out = run(suggest(format = FileFormat.IMAGE, printer = silent)) as BrainResult.Settings
        // Silence is not evidence of a mono printer: the photo default stands.
        assertEquals(ColorMode.COLOR, out.suggestion.colorMode)
    }

    @Test fun row50_5_thePaperSizeThePrinterListsIsKeptInsteadOfBeingForcedToA4() {
        val letter = BASE.copy(paperSize = PaperSize.LETTER)
        val out = run(suggest(printer = facts(sizes = "LETTER"), current = letter)) as BrainResult.Settings
        assertEquals(PaperSize.LETTER, out.suggestion.paperSize)
        assertEquals(ReasonKey.DOC_TYPE_DEFAULT, out.meta.reason)
    }

    @Test fun row50_5_aSizeThePrinterDoesNotListBecomesLetThePrinterDecideNotA4() {
        // The printer lists only LEGAL and the screen holds A4. No concrete size is invented: the print
        // flow's own "let the printer decide" value is used, and the reason says a capability decided.
        val out = run(suggest(printer = facts(sizes = "LEGAL"), current = BASE)) as BrainResult.Settings
        assertEquals(PaperSize.UNKNOWN, out.suggestion.paperSize)
        assertEquals(ReasonKey.PRINTER_LIMITS, out.meta.reason)
    }

    @Test fun row50_5_thePrintersOwnReportedDefaultSizeIsUsedWhenTheChosenOneIsNotListed() {
        val printer = facts(sizes = "LETTER").copy(
            defaultPaperSize = "na_letter_8.50x11.00in",
            defaultPaperSizeSource = DefaultPaperSizeSource.PRINTER_SAID
        )
        val out = run(suggest(printer = printer, current = BASE)) as BrainResult.Settings
        assertEquals(PaperSize.LETTER, out.suggestion.paperSize)
    }

    @Test fun row50_5_aPrinterThatReportedNothingKeepsThePaperSourceOnTheScreen() {
        val silent = facts(sizes = "", colors = "", duplex = "", sources = "").copy(supportedQualities = "")
        val screen = BASE.copy(paperSource = PaperSource.TRAY1, paperSize = PaperSize.LETTER)
        val out = run(suggest(printer = silent, current = screen)) as BrainResult.Settings
        // A silent printer gets no claim: the tray stays the tray, the size stays the size, not AUTO and A4.
        assertEquals(PaperSource.TRAY1, out.suggestion.paperSource)
        assertEquals(PaperSize.LETTER, out.suggestion.paperSize)
        assertEquals(ReasonKey.DOC_TYPE_DEFAULT, out.meta.reason)
    }

    @Test fun row50_5_twoSidedDefaultDropsToSimplexOnAPrinterWithoutTwoSided() {
        val out = run(suggest(format = FileFormat.PDF, pages = 12, printer = facts(duplex = "SIMPLEX"))) as BrainResult.Settings
        assertEquals(DuplexMode.SIMPLEX, out.suggestion.duplexMode)
        assertEquals(ReasonKey.PRINTER_LIMITS, out.meta.reason)
    }

    @Test fun row50_5_aQualityThePrinterDoesNotListFallsBackToTheQualityOnTheScreen() {
        val printer = facts().copy(supportedQualities = "DRAFT")
        val screen = BASE.copy(quality = PrintQuality.DRAFT)
        val out = run(suggest(format = FileFormat.IMAGE, printer = printer, current = screen)) as BrainResult.Settings
        // The photo default is HIGH, which this printer does not list, so the screen value stands.
        assertEquals(PrintQuality.DRAFT, out.suggestion.quality)
        assertEquals(ReasonKey.PRINTER_LIMITS, out.meta.reason)
    }
}
