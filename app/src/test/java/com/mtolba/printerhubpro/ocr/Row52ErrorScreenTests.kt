package com.mtolba.printerhubpro.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

private fun clear(text: String, conf: Float = 0.9f) = OcrRead(text, conf, cropped = true)

class Row52_2PhotographErrorScreenTest {
    @Ignore("needs a device camera and a printer screen in view; the capture itself is not in this patch")
    @Test
    fun cameraCapturesPrinterScreen() {}

    @Test
    fun aReadWithoutTheCropIsNotInterpreted() {
        val out = ErrorScreenReader.interpret(OcrRead("13.20 Paper jam", 0.95f, cropped = false), "HP")
        assertEquals(ErrorScreenOutcome.NeedsCrop, out)
    }
}

class Row52_3CropBeforeOcrTest {
    @Test
    fun cropConvertsFractionsToPixels() {
        val px = ScreenCrop.toPixels(1000, 2000, NormRect(0.1f, 0.25f, 0.6f, 0.5f))!!
        assertEquals(PixelRect(100, 500, 600, 1000), px)
    }

    @Test
    fun noCropTinyCropOrInvalidCropGivesNull() {
        assertNull(ScreenCrop.toPixels(1000, 1000, null))
        assertNull(ScreenCrop.toPixels(1000, 1000, NormRect(0.1f, 0.1f, 0.12f, 0.12f)))
        assertNull(ScreenCrop.toPixels(1000, 1000, NormRect(0.6f, 0.1f, 0.2f, 0.5f)))
        assertNull(ScreenCrop.toPixels(1000, 1000, NormRect(0f, 0f, 1.2f, 0.5f)))
    }
}

class Row52_4VendorErrorCodeTableTest {
    @Test
    fun matchesOnlyWithinTheGivenVendor() {
        assertTrue(ErrorScreenReader.interpret(clear("13.20.00 Paper jam in tray 2"), "HP") is ErrorScreenOutcome.Match)
        assertTrue(ErrorScreenReader.interpret(clear("13.20.00 Paper jam in tray 2"), "Canon") is ErrorScreenOutcome.NoMatch)
    }

    @Test
    fun unknownVendorNeverMatches() {
        assertTrue(ErrorScreenReader.interpret(clear("13.20.00 Paper jam"), null) is ErrorScreenOutcome.NoMatch)
    }

    @Test
    fun arabicIndicDigitsAreReadAsDigits() {
        assertTrue(ErrorScreenReader.interpret(clear("١٣.٢٠.٠٠ jam"), "HP") is ErrorScreenOutcome.Match)
    }
}

/**
 * Row 52.4: match the extracted text against the vendor error-code table, then show an Arabic
 * explanation and one practical next step. This is the explanation and next step half of 52.4; the
 * vendor table half is Row52_4VendorErrorCodeTableTest. Filed before as 52.5, which is the link to the
 * automatic diagnosis.
 */
class Row52_4ExplanationAndNextStepTest {
    @Test
    fun matchCarriesRawTextExplanationAndOneStep() {
        val m = ErrorScreenReader.interpret(clear("13.20.00 Paper jam"), "HP") as ErrorScreenOutcome.Match
        assertEquals("13.20.00 Paper jam", m.rawText)
        assertTrue(m.explanationAr.isNotBlank())
        assertTrue(m.nextStepAr.isNotBlank())
    }
}

/**
 * Row 52.5: link the message to the automatic diagnosis result when there is one (paper jam, low
 * consumable, connection error). Filed before as 52.6, which is showing the extracted text.
 */
class Row52_5DiagnosticLinkTest {
    @Test
    fun linksWhenTheAutomaticDiagnosticReportsTheSameKind() {
        val m = ErrorScreenReader.interpret(clear("13.20.00 Paper jam"), "HP", activeDiagnostics = setOf("PAPER_JAM")) as ErrorScreenOutcome.Match
        assertEquals("PAPER_JAM", m.linkedDiagnostic)
    }

    @Test
    fun noLinkWhenThereIsNoMatchingDiagnostic() {
        val m = ErrorScreenReader.interpret(clear("13.20.00 Paper jam"), "HP", activeDiagnostics = setOf("LOW_INK")) as ErrorScreenOutcome.Match
        assertNull(m.linkedDiagnostic)
    }
}

class Row52_7UnknownMessageTest {
    @Test
    fun unmatchedMessageShowsTextOnlyWithNoExplanation() {
        val out = ErrorScreenReader.interpret(clear("Zzq 77 strange fault"), "HP")
        assertEquals(ErrorScreenOutcome.NoMatch("Zzq 77 strange fault"), out)
    }
}

class Row52_8UnclearPhotoTest {
    @Test
    fun lowConfidenceAsksForClearerPhotoEvenWhenTextWouldMatch() {
        assertEquals(ErrorScreenOutcome.NotClear("LOW_CONFIDENCE"), ErrorScreenReader.interpret(clear("13.20.00 Paper jam", 0.3f), "HP"))
    }

    @Test
    fun unknownConfidenceOrNoTextIsNotClear() {
        assertEquals(ErrorScreenOutcome.NotClear("CONFIDENCE_UNKNOWN"), ErrorScreenReader.interpret(OcrRead("13.20 jam", null, true), "HP"))
        assertEquals(ErrorScreenOutcome.NotClear("TOO_LITTLE_TEXT"), ErrorScreenReader.interpret(clear(" - "), "HP"))
    }
}

/**
 * Row 52.6: show the extracted text as it is, beside the interpretation, so the user can check the
 * reading. Filed before as 52.9, which is the acceptance sentence (Row52_9ErrorScreenAcceptanceTest).
 */
class Row52_6RawTextShownTest {
    @Test
    fun rawTextIsKeptApartFromTheExplanationAndOnlyWhitespaceIsNormalised() {
        val m = ErrorScreenReader.interpret(clear("  13.20.00 \n Paper   jam "), "HP") as ErrorScreenOutcome.Match
        assertEquals("13.20.00 Paper jam", m.rawText)
    }
}
