package com.mtolba.printerhubpro.camera

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

private class FakeStore : DeviceModelStore {
    val links = mutableListOf<Triple<String, String, String?>>()
    override fun link(deviceId: String, modelId: String, imageId: String?) { links += Triple(deviceId, modelId, imageId) }
}

private fun cand(id: String, c: Float, exact: Boolean = true) = ModelCandidate(id, "name-$id", c, "img-$id", exact)

class Row52_10PhotographDeviceTest {
    @Ignore("needs a device camera and a real printer in view")
    @Test
    fun cameraCapturesDevice() {}
}

class Row52_11VisualMatchTest {
    @Ignore("52.11 is a visual match (the model from how the printer looks): there is no model image database and no on-device image matcher. Identification from the label text is a different route: flutter_ui/lib/src/models/label_model_matcher.dart, tested in flutter_ui/test/label_model_matcher_test.dart. It does not satisfy this row.")
    @Test
    fun visualMatchFindsTheModel() {}
}

/**
 * Row 52.11 (model from photo): photograph the device, then match it and show the best three candidates
 * with a confidence for each. These tests cover the top three and the confidence range. Filed before
 * as 52.12. 52.12 is the user's confirmation.
 */
class Row52_11TopThreeCandidatesTest {
    @Test
    fun onlyTheBestThreeInConfidenceOrder() {
        val s = ModelIdentificationSession("dev", listOf(cand("a", 0.2f), cand("b", 0.9f), cand("c", 0.5f), cand("d", 0.7f)))
        assertEquals(listOf("b", "d", "c"), s.candidates.map { it.modelId })
        assertEquals(0.9f, s.candidates[0].confidence)
    }

    @Test
    fun confidenceIsClampedToZeroOne() {
        val s = ModelIdentificationSession("dev", listOf(cand("a", 1.7f), cand("b", -0.2f)))
        assertEquals(1f, s.candidates[0].confidence)
        assertEquals(0f, s.candidates[1].confidence)
    }
}

/**
 * Row 52.14 (group 2, model from photo): no candidate is shown as a confirmed model before the user
 * confirms, even at high confidence. Filed before as 52.13, which is the later use of the confirmed image.
 */
class Row52_14NoCandidateIsConfirmedBeforeUserTest {
    @Test
    fun highConfidenceStillLeavesNothingConfirmedAndNothingStored() {
        val store = FakeStore()
        val s = ModelIdentificationSession("dev", listOf(cand("a", 0.99f)))
        assertNull(s.confirmedModelId)
        assertTrue(store.links.isEmpty())
    }

    @Test
    fun confirmingAModelNotShownIsRefused() {
        val store = FakeStore()
        val s = ModelIdentificationSession("dev", listOf(cand("a", 0.9f)))
        assertEquals(ConfirmResult.NotACandidate, s.confirm("zzz", store))
        assertTrue(store.links.isEmpty())
    }
}

/**
 * Row 52.12 (model from photo): the user confirms the right candidate, and after confirmation the model
 * is linked to the device on the network and stored in its file. Filed before as 52.14.
 */
class Row52_12ConfirmLinksOnlyThatDeviceTest {
    @Test
    fun confirmationStoresModelAgainstTheSessionDeviceOnly() {
        val store = FakeStore()
        val s = ModelIdentificationSession("dev-A", listOf(cand("a", 0.9f), cand("b", 0.4f)))
        val r = s.confirm("b", store) as ConfirmResult.Linked
        assertEquals("dev-A", r.deviceId)
        assertEquals(listOf(Triple("dev-A", "b", "img-b")), store.links)
        assertEquals("b", s.confirmedModelId)
    }
}

/**
 * Row 52.13 (model from photo): the confirmed image is used later to show interactive components and
 * consumable levels. Filed before as 52.15, which is the near-model image rule.
 */
class Row52_13ConfirmedImageForComponentViewTest {
    @Test
    fun exactImageIsHandedToTheComponentView() {
        val r = ModelIdentificationSession("d", listOf(cand("a", 0.9f))).confirm("a", FakeStore()) as ConfirmResult.Linked
        assertEquals("img-a", r.imageForComponentView)
    }
}

/**
 * Row 52.15 (group 2, model from photo): a near-model image is not used and shown as the exact
 * model's image. Row 52.16 is the acceptance sentence (right model in the top three, confirming
 * links the right device) and is tested in Row52AcceptanceTests.kt.
 */
class Row52_15NearModelImageNeverPassedOffTest {
    @Test
    fun nearModelImageIsNotStoredOrShownAsTheExactModels() {
        val store = FakeStore()
        val r = ModelIdentificationSession("d", listOf(cand("a", 0.9f, exact = false))).confirm("a", store) as ConfirmResult.Linked
        assertNull(r.imageForComponentView)
        assertNull(store.links.single().third)
    }
}

/**
 * Row 52.25 (group 4, copy): camera scan with automatic crop, perspective correction and lighting
 * improvement, then a simple copy screen. Row 52.24 is a different sentence: the copy-shop problem
 * (photocopying needs a multifunction device and the phone does not do the whole job).
 * Only the geometry and tone helpers are tested here; finding the edges on a live frame needs a device.
 */
class Row52_25AutoCropPerspectiveLightingTest {
    @Test
    fun cornersAreOrderedWhateverTheInputOrder() {
        val tl = Pt(10f, 10f); val tr = Pt(110f, 14f); val br = Pt(108f, 160f); val bl = Pt(8f, 150f)
        val o = PageCleanup.orderCorners(listOf(br, tl, bl, tr))!!
        assertEquals(listOf(tl, tr, br, bl), o)
        assertNull(PageCleanup.orderCorners(listOf(tl, tr, br)))
    }

    @Test
    fun outputSizeUsesTheLongerOppositeEdges() {
        val o = listOf(Pt(0f, 0f), Pt(100f, 0f), Pt(90f, 150f), Pt(0f, 140f))
        assertEquals(Pair(100, 150), PageCleanup.outputSize(o))
        assertNull(PageCleanup.outputSize(listOf(Pt(0f, 0f), Pt(0f, 0f), Pt(0f, 0f), Pt(0f, 0f))))
    }

    @Test
    fun whitePointStretchBringsPaperToWhite() {
        val grey = IntArray(100) { if (it < 90) 200 else 20 }
        val out = PageCleanup.whitePointStretch(grey)
        assertEquals(255, out[0])
        assertTrue(out[95] < 60)
    }

    @Ignore("auto-detecting the page edges on a live camera frame needs a device")
    @Test
    fun edgesDetectedOnRealFrame() {}
}

class Row52_25CopyScreenOffersOnlyReportedOptionsTest {
    @Test
    fun nothingReportedMeansNothingOffered() {
        val o = offeredOptions(null)
        assertTrue(o.paperSizes.isEmpty()); assertTrue(o.colorModes.isEmpty()); assertFalse(o.duplexOffered); assertNull(o.maxCopies)
    }

    @Test
    fun reportedCapabilitiesAreOffered() {
        val o = offeredOptions(ReportedCopyCapabilities(listOf("A4"), listOf("mono"), true, 99))
        assertEquals(listOf("A4"), o.paperSizes); assertTrue(o.duplexOffered); assertEquals(99, o.maxCopies)
    }
}

private class FakeEngine(val reply: String? = null) : PrintEngineGate {
    var calls = 0
    override fun submit(pages: List<ScanPage>, choice: CopyChoice): String? { calls++; return reply }
}

class Row52_26ReorderPagesTest {
    @Test
    fun movePutsThePageAtTheNewPosition() {
        val s = ScanPageSet(listOf(ScanPage("1", "a"), ScanPage("2", "b"), ScanPage("3", "c")))
        assertTrue(s.move(2, 0))
        assertEquals(listOf("3", "1", "2"), s.pages.map { it.id })
        assertFalse(s.move(5, 0))
    }
}

/**
 * Row 52.26 (group 4, copy): several pages in a row in one document, with the ability to reorder them
 * and delete a page before printing. Delete is one half of 52.26; reorder is Row52_26ReorderPagesTest.
 * Filed before as 52.27, which is the same-engine print job.
 */
class Row52_26DeletePageTest {
    @Test
    fun deleteRemovesOnlyThatPage() {
        val s = ScanPageSet(listOf(ScanPage("1", "a"), ScanPage("2", "b")))
        assertTrue(s.delete("1"))
        assertEquals(listOf("2"), s.pages.map { it.id })
        assertFalse(s.delete("nope"))
    }
}

/**
 * Row 52.27 (copy): the final output is a normal print job through the same submission engine, not a
 * special path that bypasses capability checks. Filed before as 52.28, which is the scan-and-print
 * acceptance sentence (Row52_28CameraCopyAcceptanceTest).
 */
class Row52_27OrdinaryPrintJobTest {
    private val caps = ReportedCopyCapabilities(listOf("A4"), listOf("mono"), false, 10)
    private fun set() = ScanPageSet(listOf(ScanPage("1", "a")))

    @Test
    fun validChoiceGoesThroughTheEngine() {
        val e = FakeEngine()
        assertEquals(CopySubmit.Sent, set().submit(CopyChoice(3, "A4", "mono", false), caps, e))
        assertEquals(1, e.calls)
    }

    @Test
    fun optionsThePrinterDidNotReportAreRefusedBeforeTheEngine() {
        val e = FakeEngine()
        assertEquals(CopySubmit.Rejected("DUPLEX_NOT_REPORTED"), set().submit(CopyChoice(1, "A4", "mono", true), caps, e))
        assertEquals(CopySubmit.Rejected("PAPER_NOT_REPORTED"), set().submit(CopyChoice(1, "A3", null, false), caps, e))
        assertEquals(CopySubmit.Rejected("COLOR_NOT_REPORTED"), set().submit(CopyChoice(1, null, "color", false), caps, e))
        assertEquals(CopySubmit.Rejected("COPIES_UNSUPPORTED"), set().submit(CopyChoice(11, null, null, false), caps, e))
        assertEquals(CopySubmit.Rejected("PAPER_NOT_REPORTED"), set().submit(CopyChoice(1, "A4", null, false), null, e))
        assertEquals(0, e.calls)
    }

    @Test
    fun engineRefusalIsPassedBack() {
        assertEquals(CopySubmit.Rejected("PRINTER_OFFLINE"), set().submit(CopyChoice(1, null, null, false), caps, FakeEngine("PRINTER_OFFLINE")))
    }

    @Test
    fun emptySetIsNotSent() {
        assertEquals(CopySubmit.Rejected("NO_PAGES"), ScanPageSet().submit(CopyChoice(1, null, null, false), caps, FakeEngine()))
    }
}


/**
 * 52.25: the correction step of the camera-copy fallback, and the fact that the copy path runs it.
 *
 * The fallback is the app's own CameraX multi-page copy, which is what prints a scan when the platform
 * document scanner is not available. Its correction decisions are PageCleanup's and are pure, so they
 * run here; the bitmap work itself cannot, because Robolectric does not render pixels. The last test is
 * the wiring: delete the correction from the composer and it fails, which is the property the row is
 * about. Live-frame edge detection is still @Ignore above and listed on ROW_PDF_ARABIC_DEVICE_STAGE.md.
 */
class Row52_25FallbackCorrectionTest {

    @Test
    fun aPageWithNoDetectedCornersIsTheWholeFrame() {
        val c = PageCleanup.correction(1000, 800, null)
        assertEquals(1000, c.width)
        assertEquals(800, c.height)
        assertEquals(
            listOf(Pt(0f, 0f), Pt(1000f, 0f), Pt(1000f, 800f), Pt(0f, 800f)),
            c.corners
        )
    }

    @Test
    fun detectedCornersAreOrderedAndFlattenedToTheLongerOppositeEdges() {
        val c = PageCleanup.correction(
            1000,
            800,
            listOf(Pt(90f, 150f), Pt(0f, 0f), Pt(0f, 140f), Pt(100f, 0f))
        )
        assertEquals(
            listOf(Pt(0f, 0f), Pt(100f, 0f), Pt(90f, 150f), Pt(0f, 140f)),
            c.corners
        )
        assertEquals(100, c.width)
        assertEquals(150, c.height)
    }

    @Test
    fun aDetectionThatIsNotFourCornersFallsBackToTheFrameRatherThanCroppingToAGuess() {
        val c = PageCleanup.correction(640, 480, listOf(Pt(1f, 1f), Pt(2f, 2f), Pt(3f, 3f)))
        assertEquals(640, c.width)
        assertEquals(480, c.height)
        assertEquals(listOf(Pt(0f, 0f), Pt(640f, 0f), Pt(640f, 480f), Pt(0f, 480f)), c.corners)
    }

    @Test
    fun theWhiteLevelIsThePapersOwnGreyLevel() {
        val grey = IntArray(100) { if (it < 90) 200 else 20 }
        assertEquals(200, PageCleanup.whiteLevel(grey))
        assertEquals("a black page must never divide by zero", 1, PageCleanup.whiteLevel(IntArray(10) { 0 }))
    }

    @Test
    fun theCopyComposerCorrectsEveryPageBeforeItDrawsIt() {
        val source = listOf(
            "app/src/main/java/com/mtolba/printerhubpro/camera/CopyDocumentComposer.kt",
            "src/main/java/com/mtolba/printerhubpro/camera/CopyDocumentComposer.kt"
        ).map(::File).firstOrNull { it.exists() }
        assertNotNull("guard must load CopyDocumentComposer.kt from ${File(".").absolutePath}", source)
        val text = source!!.readText()
        val compose = text.indexOf("fun compose(")
        assertTrue("the composer must still have its compose entry", compose >= 0)
        val correction = text.indexOf("correctedPage(", compose)
        assertTrue("every captured page must be corrected before it is drawn", correction > compose)
        assertTrue("the geometry decision is PageCleanup's", text.contains("PageCleanup.correction("))
        assertTrue("and the tone decision is PageCleanup's too", text.contains("PageCleanup.whiteLevel("))
    }
}
