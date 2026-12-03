package com.mtolba.printerhubpro.document

import com.mtolba.printerhubpro.camera.DiscoveredScanner
import com.mtolba.printerhubpro.camera.ScanSource
import com.mtolba.printerhubpro.camera.ScanSources
import com.mtolba.printerhubpro.printing.DocumentFacts
import com.mtolba.printerhubpro.printing.DocumentPlanEstimator
import com.mtolba.printerhubpro.printing.DocumentTypeRouter
import com.mtolba.printerhubpro.printing.Fidelity
import com.mtolba.printerhubpro.printing.FormatClaims
import com.mtolba.printerhubpro.printing.FormatRequirements
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun bytes(vararg i: Int) = ByteArray(i.size) { i[it].toByte() }

class Row8_1RealFileSupportTest {
    @Test
    fun onlyPdfAndImagesAreClaimedWhole() {
        assertEquals(Fidelity.WHOLE, FormatClaims.claimFor(DocumentTypeRouter.Kind.PDF).fidelity)
        assertEquals(Fidelity.WHOLE, FormatClaims.claimFor(DocumentTypeRouter.Kind.IMAGE).fidelity)
        for (k in listOf(DocumentTypeRouter.Kind.WORD, DocumentTypeRouter.Kind.SHEET, DocumentTypeRouter.Kind.SLIDES)) {
            assertEquals(Fidelity.TEXT_ONLY, FormatClaims.claimFor(k).fidelity)
        }
        assertEquals(Fidelity.NONE, FormatClaims.claimFor(DocumentTypeRouter.Kind.UNKNOWN).fidelity)
    }
}

class Row8_14JpegTest {
    @Test
    fun jpegIsRecognisedFromItsBytes() {
        assertEquals(SniffedImage.JPEG, ImageFormatSniffer.sniff(bytes(0xFF, 0xD8, 0xFF, 0xE0, 0, 0x10)))
    }

    @Test
    fun aPngIsNotAJpegWhateverItIsCalled() {
        assertEquals(SniffedImage.PNG, ImageFormatSniffer.sniff(bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A)))
        assertNull(ImageFormatSniffer.sniff(bytes(0xFF, 0xD8)))
        assertNull(ImageFormatSniffer.sniff(ByteArray(0)))
    }
}

class Row8_41EncodingTest {
    @Test
    fun bomsAreRecognisedAndSkipped() {
        assertEquals(EncodingResult.Detected("UTF-8", "BOM", 3), TextEncodingDetector.detect(bytes(0xEF, 0xBB, 0xBF, 0x41)))
        assertEquals(EncodingResult.Detected("UTF-16LE", "BOM", 2), TextEncodingDetector.detect(bytes(0xFF, 0xFE, 0x41, 0x00)))
        assertEquals(EncodingResult.Detected("UTF-16BE", "BOM", 2), TextEncodingDetector.detect(bytes(0xFE, 0xFF, 0x00, 0x41)))
    }

    @Test
    fun validArabicUtf8IsDetectedEvenWhenTheHeadCutsACharacter() {
        val full = "مرحبا بالعالم".toByteArray(Charsets.UTF_8)
        assertEquals("UTF-8", (TextEncodingDetector.detect(full) as EncodingResult.Detected).charset)
        assertEquals("UTF-8", (TextEncodingDetector.detect(full.copyOf(full.size - 1)) as EncodingResult.Detected).charset)
    }

    @Test
    fun legacyArabicBytesAreNotGuessedAtButOffered() {
        val win1256 = "مرحبا".toByteArray(charset("windows-1256"))
        val r = TextEncodingDetector.detect(win1256)
        assertTrue(r is EncodingResult.Unknown)
        assertEquals(TextEncodingDetector.LEGACY_CANDIDATES, (r as EncodingResult.Unknown).candidates)
        assertEquals("مرحبا", TextEncodingDetector.decode(win1256, "windows-1256"))
    }

    @Test
    fun decodeRefusesBytesInvalidForTheChosenCharset() {
        assertNull(TextEncodingDetector.decode(bytes(0xFF, 0xFF, 0xFF), "UTF-8"))
        assertNull(TextEncodingDetector.decode(bytes(0x41), "no-such-charset"))
    }
}

class Row8_46NoClaimFromReadableTextTest {
    @Test
    fun readingTextOutOfWordIsClaimedAsTextOnly() {
        val c = FormatClaims.claimFor(DocumentTypeRouter.Kind.WORD)
        assertEquals(Fidelity.TEXT_ONLY, c.fidelity)
        assertTrue(c.note.isNotEmpty())
        assertTrue(FormatClaims.claimsAreHonest())
    }
}

class Row8_47RequirementsNamedTest {
    @Test
    fun heicRequirementIsNamedAndUnmetBelowApi26() {
        assertTrue(FormatRequirements.requirementsFor(DocumentTypeRouter.Kind.HEIC_IMAGE).isNotEmpty())
        assertFalse(FormatRequirements.unmetOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 25).isEmpty())
        assertTrue(FormatRequirements.unmetOn(DocumentTypeRouter.Kind.HEIC_IMAGE, 26).isEmpty())
    }
}

class Row8_52PerDocumentOrWholeJobOptionsTest {
    private val job = ResolvedOptions(2, false, "mono", "A4", 1)

    @Test
    fun jobValuesApplyUnlessADocumentOverridesOnlyThatField() {
        val p = JobOptionPlan(job)
        p.override(1, DocOptions(duplex = true, copies = 5))
        assertEquals(job, p.effective(0))
        assertEquals(ResolvedOptions(5, true, "mono", "A4", 1), p.effective(1))
        p.clearOverride(1)
        assertEquals(job, p.effective(1))
    }

    @Test
    fun invalidOrDanglingOverridesAreReported() {
        val p = JobOptionPlan(job, mapOf(3 to DocOptions(copies = 0)))
        assertEquals(listOf("OVERRIDE_FOR_MISSING_DOCUMENT_3"), p.validate(2))
        val q = JobOptionPlan(job)
        q.override(0, DocOptions(copies = 0))
        assertEquals(listOf("COPIES_INVALID_0"), q.validate(2))
    }
}

class Row9_1PreviewSelectionGateTest {
    @Test
    fun rangesParseAndThePlanGetsExactlyTheSelectedPages() {
        val sel = PageSelection.parse("1-3, 5", 10)
        assertEquals(PageSelection.Pages(listOf(1, 2, 3, 5)), sel)
        val s = PrintSelectionGate.summarize(sel, 10, copies = 2, duplex = false)
        assertEquals(listOf(1, 2, 3, 5), s.planPages)
        assertEquals(4, s.selectedCount)
        assertEquals(8, s.estimate!!.impressions)
        assertEquals(8, s.estimate!!.sheets)
        assertTrue(s.canSend)
    }

    @Test
    fun invalidSelectionBlocksSending() {
        for (bad in listOf("0", "5-2", "11", "a", "1,,2", "1-2-3")) {
            val s = PrintSelectionGate.summarize(PageSelection.parse(bad, 10), 10, 1, false)
            assertFalse(bad, s.canSend)
            assertTrue(s.planPages.isEmpty())
        }
        assertEquals(PageSelection.Invalid("PAGE_COUNT_UNKNOWN"), PageSelection.parse("all", 0))
    }

    @Test
    fun emptyTextMeansAllPages() {
        assertEquals(PageSelection.Pages((1..3).toList()), PageSelection.parse("", 3))
    }
}

class Row38_7DocumentAnalysisTest {
    @Test
    fun multiPageMixedSizesColourBlankCopiesAndDuplexAreAllReported() {
        val e = DocumentPlanEstimator.estimate(
            DocumentFacts(totalPages = 7, copies = 3, duplex = true, pageSizes = listOf("A4", "A5"), colourPages = 2, blankPages = 1)
        )
        assertEquals(21, e.impressions)
        assertEquals(12, e.sheets)
        val codes = e.warnings.map { it.code }
        assertTrue(codes.containsAll(listOf("MIXED_PAGE_SIZES", "COLOUR_CONTENT", "BLANK_PAGES", "DUPLEX_ASSUMPTION", "LAST_SHEET_SINGLE_SIDED")))
    }

    @Test
    fun aMonoDocumentWithNoBlankPagesRaisesNeitherWarning() {
        val codes = DocumentPlanEstimator.estimate(DocumentFacts(totalPages = 4, colourPages = 0, blankPages = 0)).warnings.map { it.code }
        assertFalse("COLOUR_CONTENT" in codes)
        assertFalse("BLANK_PAGES" in codes)
    }

    @Test
    fun unknownBlankCountSaysNothingAboutBlankPages() {
        val codes = DocumentPlanEstimator.estimate(DocumentFacts(totalPages = 4)).warnings.map { it.code }
        assertFalse("BLANK_PAGES" in codes)
    }
}

class Row16_3CameraScanSourceTest {
    @Test
    fun noScannerIsListedUnlessDiscoveredAndTheCameraIsNeverAScanner() {
        assertEquals(listOf<ScanSource>(ScanSource.Camera), ScanSources.list(emptyList(), true))
        assertTrue(ScanSources.list(emptyList(), false).isEmpty())
        val l = ScanSources.list(listOf(DiscoveredScanner("s1", "HP")), true)
        assertEquals(2, l.size)
        assertEquals(1, l.count { it is ScanSource.Network })
    }
}
