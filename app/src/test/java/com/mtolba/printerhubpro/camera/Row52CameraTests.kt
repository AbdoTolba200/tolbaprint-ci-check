package com.mtolba.printerhubpro.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

class Row52_12TopThreeCandidatesTest {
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

class Row52_13NoCandidateIsConfirmedBeforeUserTest {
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

class Row52_14ConfirmLinksOnlyThatDeviceTest {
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

class Row52_15ConfirmedImageForComponentViewTest {
    @Test
    fun exactImageIsHandedToTheComponentView() {
        val r = ModelIdentificationSession("d", listOf(cand("a", 0.9f))).confirm("a", FakeStore()) as ConfirmResult.Linked
        assertEquals("img-a", r.imageForComponentView)
    }
}

/**
 * ROW ID CONFLICT, id kept until the spec row is known. The spec sentence for 52.16 is that a photo of a
 * supported device gives the right model within the top three and that confirming links it to the right
 * device without changing another device's identity (the acceptance class in Row52AcceptanceTests.kt).
 * This test is about something else: a near-model image is never stored or shown as the exact model's.
 * That is image honesty and belongs to a different row. Which row is not known from the code.
 */
class Row52_16NearModelImageNeverPassedOffTest {
    @Test
    fun nearModelImageIsNotStoredOrShownAsTheExactModels() {
        val store = FakeStore()
        val r = ModelIdentificationSession("d", listOf(cand("a", 0.9f, exact = false))).confirm("a", store) as ConfirmResult.Linked
        assertNull(r.imageForComponentView)
        assertNull(store.links.single().third)
    }
}

/**
 * ROW ID CONFLICT, id kept until the spec row is known. The spec sentence for 52.24 is the copy-shop
 * problem: photocopying needs a multifunction device and a phone cannot do the whole job, so the user
 * goes to a copy shop for one page. These tests are about auto crop, perspective correction and
 * lighting cleanup of a scanned page. That is not 52.24's sentence, and no test in this class covers
 * 52.24's own sentence. Which row is about crop, perspective and lighting is not known from the code.
 */
class Row52_24AutoCropPerspectiveLightingTest {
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

class Row52_27DeletePageTest {
    @Test
    fun deleteRemovesOnlyThatPage() {
        val s = ScanPageSet(listOf(ScanPage("1", "a"), ScanPage("2", "b")))
        assertTrue(s.delete("1"))
        assertEquals(listOf("2"), s.pages.map { it.id })
        assertFalse(s.delete("nope"))
    }
}

class Row52_28OrdinaryPrintJobTest {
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
