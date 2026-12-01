package com.mtolba.printerhubpro.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanBoundsTest {

    // ---- planPage: what is approved, what is refused, and what a refusal may suggest ----

    @Test
    fun `a4 at 600 is approved and is about thirty five megapixels`() {
        val plan = ScanBounds.planPage(requestedDpi = 600)
        assertTrue(plan is ScanBounds.Plan.Approved)
        val approved = plan as ScanBounds.Plan.Approved
        assertEquals(600, approved.dpi)
        assertTrue("was ${approved.pixels}", approved.pixels in 34_000_000..35_500_000)
        assertNull(approved.adjustedFrom)
    }

    @Test
    fun `legal at 600 is planned at a lower offered dpi before any paper moves`() {
        // 8.5 x 14 inches in thousandths is about 42.8 MP at 600 dpi: over the cap. Rather than refuse,
        // the plan drops to the nearest offered dpi that fits and says what was asked for.
        val plan = ScanBounds.planPage(
            requestedDpi = 600,
            offeredDpi = listOf(300, 600),
            regionWidthMilliInch = 8500,
            regionHeightMilliInch = 14000
        )
        assertTrue(plan is ScanBounds.Plan.Approved)
        val approved = plan as ScanBounds.Plan.Approved
        assertEquals(300, approved.dpi)
        assertEquals(600, approved.adjustedFrom)
        assertTrue(approved.pixels in 1..ScanBounds.MAX_PAGE_PIXELS)
    }

    @Test
    fun `legal at 600 with no published list drops to a common dpi`() {
        val approved = ScanBounds.planPage(
            requestedDpi = 600,
            regionWidthMilliInch = 8500,
            regionHeightMilliInch = 14000
        ) as ScanBounds.Plan.Approved
        assertEquals(400, approved.dpi)
        assertEquals(600, approved.adjustedFrom)
    }

    @Test
    fun `a scanner that only offers a dpi that cannot fit is refused, and says why`() {
        // The region is fine: 75 dpi would fit easily. The scanner simply offers nothing usable.
        val refused = ScanBounds.planPage(
            requestedDpi = 600,
            offeredDpi = listOf(600),
            regionWidthMilliInch = 8500,
            regionHeightMilliInch = 14000
        ) as ScanBounds.Plan.Refused
        assertEquals("DPI_NOT_OFFERED_FOR_REGION", refused.reason)
        assertNull(refused.suggestedDpi)
    }

    @Test
    fun `a region too large even at the lowest dpi is refused as too large`() {
        // 400 inches square: 30000 x 30000 pixels even at 75 dpi.
        val refused = ScanBounds.planPage(
            requestedDpi = 300,
            regionWidthMilliInch = 400_000,
            regionHeightMilliInch = 400_000
        ) as ScanBounds.Plan.Refused
        assertEquals("REGION_TOO_LARGE", refused.reason)
        assertNull(refused.suggestedDpi)
    }

    @Test
    fun `every approved dpi is one the scanner offers, and every refusal names a real problem`() {
        val regions = listOf(
            8270 to 11693,       // A4
            8500 to 14000,       // US Legal
            11693 to 16535,      // A3
            2100 to 2970,        // A10-ish
            500 to 500,          // a stamp
            40_000 to 40_000     // absurd
        )
        val dpis = listOf(75, 100, 150, 200, 300, 400, 600, 1200)
        val offers = listOf(
            emptyList<Int>(),
            listOf(600),
            listOf(300, 600),
            listOf(150, 300, 600),
            listOf(300, 600, 1200)
        )
        val ranges = listOf(null, "150-600-150", "150-600")
        for ((width, height) in regions) {
            for (dpi in dpis) {
                for (offered in offers) {
                    for (range in ranges) {
                        val plan = ScanBounds.planPage(dpi, offered, range, width, height)
                        when (plan) {
                            is ScanBounds.Plan.Approved -> {
                                if (offered.isNotEmpty()) {
                                    assertTrue(
                                        "approved $plan.dpi not offered in $offered",
                                        plan.dpi in offered
                                    )
                                }
                                assertTrue(plan.pixels in 1..ScanBounds.MAX_PAGE_PIXELS)
                                // An adjusted plan must report what was asked for, and differ from it.
                                if (plan.adjustedFrom != null) {
                                    assertTrue(plan.adjustedFrom != plan.dpi)
                                    assertEquals(dpi, plan.adjustedFrom)
                                }
                            }
                            is ScanBounds.Plan.Refused -> {
                                assertNull("a refusal must not suggest a dpi", plan.suggestedDpi)
                                assertTrue(
                                    "unexpected reason ${plan.reason}",
                                    plan.reason == "REGION_TOO_LARGE" || plan.reason == "DPI_NOT_OFFERED_FOR_REGION"
                                )
                                if (plan.reason == "REGION_TOO_LARGE") {
                                    assertTrue(
                                        "REGION_TOO_LARGE but 75 dpi fits for ${width}x$height",
                                        ScanBounds.pixelsForPage(width, height, 75) !in 1..ScanBounds.MAX_PAGE_PIXELS
                                    )
                                } else {
                                    assertTrue(
                                        "DPI_NOT_OFFERED_FOR_REGION but 75 dpi does not fit for ${width}x$height",
                                        ScanBounds.pixelsForPage(width, height, 75) in 1..ScanBounds.MAX_PAGE_PIXELS
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `a published range drops to a step value that fits`() {
        val approved = ScanBounds.planPage(
            requestedDpi = 600,
            offeredRange = "150-600-150",
            regionWidthMilliInch = 8500,
            regionHeightMilliInch = 14000
        ) as ScanBounds.Plan.Approved
        assertEquals(450, approved.dpi)
        assertEquals(600, approved.adjustedFrom)
    }

    // ---- planDpi: one decision, and it says when it changed the answer ----

    @Test
    fun `dpi is decided in one place and the change is reported`() {
        assertEquals(ScanBounds.DpiChoice(300, null), ScanBounds.planDpi(300, listOf(150, 300, 600)))
        // Nearest offered wins: 150 is 50 away from 200, 300 is 100 away.
        assertEquals(ScanBounds.DpiChoice(150, 200), ScanBounds.planDpi(200, listOf(150, 300)))
        // A published range keeps the requested value, clamped into the range.
        assertEquals(ScanBounds.DpiChoice(500, null), ScanBounds.planDpi(500, emptyList(), "150-600"))
        assertEquals(ScanBounds.DpiChoice(600, 900), ScanBounds.planDpi(900, emptyList(), "150-600"))
        assertEquals(ScanBounds.DpiChoice(300, 450), ScanBounds.planDpi(450, emptyList(), null))
        assertEquals(ScanBounds.DpiChoice(150, null), ScanBounds.planDpi(150, emptyList(), null))
    }

    @Test
    fun `a published step is respected`() {
        val range = ScanBounds.parseResolutionRange("150-600-150")
        assertNotNull(range)
        assertEquals(listOf(150, 300, 450, 600), range!!.values())
        assertEquals(450, range.clamp(500))
        assertEquals(600, range.clamp(900))
        assertEquals(150, range.clamp(100))
        assertEquals(ScanBounds.DpiChoice(450, 500), ScanBounds.planDpi(500, emptyList(), "150-600-150"))
    }

    @Test
    fun `an unreadable range falls back to the common values`() {
        assertNull(ScanBounds.parseResolutionRange("fast"))
        assertNull(ScanBounds.parseResolutionRange("600-300"))
        assertEquals(ScanBounds.DpiChoice(300, null), ScanBounds.planDpi(300, emptyList(), "fast"))
        assertEquals(ScanBounds.ResolutionRange(300, 600, 1), ScanBounds.parseResolutionRange("300-600"))
        assertEquals(ScanBounds.ResolutionRange(300, 600, 50), ScanBounds.parseResolutionRange("300-600/50"))
    }

    @Test
    fun `an approved plan carries the dpi actually used and what was asked for`() {
        val approved = ScanBounds.planPage(requestedDpi = 450, offeredDpi = listOf(300)) as ScanBounds.Plan.Approved
        assertEquals(300, approved.dpi)
        assertEquals(450, approved.adjustedFrom)
    }

    @Test
    fun `a tie between two offered dpis goes to the lower one`() {
        // 200 is 50 from 150 and 50 from 250.
        assertEquals(150, ScanBounds.planDpi(200, listOf(150, 250)).dpi)
    }

    // ---- units ----

    @Test
    fun `escl units convert at ten thirds, not times ten`() {
        assertEquals(8267, ScanBounds.fromEsclUnits(2480))
        assertEquals(11693, ScanBounds.fromEsclUnits(3508))
        assertEquals(0, ScanBounds.fromEsclUnits(0))
    }

    @Test
    fun `a4 from escl units gives the same pixel count as the milli-inch defaults`() {
        val fromUnits = ScanBounds.pixelsForPage(
            ScanBounds.fromEsclUnits(2480),
            ScanBounds.fromEsclUnits(3508),
            600
        )
        val fromDefaults = ScanBounds.pixelsForPage(
            ScanBounds.A4_WIDTH_MILLI_INCH,
            ScanBounds.A4_HEIGHT_MILLI_INCH,
            600
        )
        assertEquals(fromDefaults, fromUnits)
    }

    // ---- byte caps, counted per chunk ----

    @Test
    fun `the page and job caps are inclusive at exactly the limit`() {
        assertTrue(ScanBounds.pageAllowed(ScanBounds.MAX_PAGE_BYTES, 0))
        assertFalse(ScanBounds.pageAllowed(ScanBounds.MAX_PAGE_BYTES + 1, 0))
        assertTrue(ScanBounds.pageAllowed(1_000, ScanBounds.MAX_JOB_BYTES - 1_000))
        assertFalse(ScanBounds.pageAllowed(1_001, ScanBounds.MAX_JOB_BYTES - 1_000))
    }

    @Test
    fun `the copy cap is counted per chunk, not trusted from Content-Length`() {
        assertTrue(ScanBounds.chunkAllowed(1_000, 0, 0))
        assertFalse(ScanBounds.chunkAllowed(1_000, ScanBounds.MAX_PAGE_BYTES, 0))
        assertTrue(ScanBounds.chunkAllowed(1_000, ScanBounds.MAX_PAGE_BYTES - 1_000, 0))
        assertFalse(ScanBounds.chunkAllowed(1_001, ScanBounds.MAX_PAGE_BYTES - 1_000, 0))
        assertTrue(ScanBounds.chunkAllowed(1_000, 0, ScanBounds.MAX_JOB_BYTES - 1_000))
        assertFalse(ScanBounds.chunkAllowed(1_001, 0, ScanBounds.MAX_JOB_BYTES - 1_000))
        assertFalse(ScanBounds.chunkAllowed(-1, 0, 0))
    }

    // ---- decode ----

    @Test
    fun `the decode cap is inclusive at exactly forty megapixels`() {
        assertTrue(ScanBounds.decodeAllowed(8000, 5000))
        assertFalse(ScanBounds.decodeAllowed(8001, 5000))
        assertFalse(ScanBounds.decodeAllowed(0, 5000))
    }

    @Test
    fun `anything inSampleSizeFor would give up on is refused by decodeAllowed`() {
        // inSampleSizeFor stops at sample 16. Past that a bitmap cannot be brought under the target,
        // so decodeAllowed must refuse it outright rather than let the sampler try.
        val sizes = listOf(8000 to 5000, 40000 to 40000, 60000 to 60000, 16000 to 16000)
        for ((width, height) in sizes) {
            val sample = ScanBounds.inSampleSizeFor(width, height)
            assertTrue("sample $sample for ${width}x$height", sample in 1..16)
            val pixels = width.toLong() * height.toLong()
            if (pixels > ScanBounds.MAX_DECODE_PIXELS) {
                assertFalse("decodeAllowed must refuse ${width}x$height", ScanBounds.decodeAllowed(width, height))
            } else {
                assertTrue("decodeAllowed must allow ${width}x$height", ScanBounds.decodeAllowed(width, height))
            }
        }
        assertEquals(16, ScanBounds.inSampleSizeFor(60000, 60000))
        assertFalse(ScanBounds.decodeAllowed(60000, 60000))
    }

    @Test
    fun `decoding always samples down to about sixteen megapixels`() {
        // A4 at 600 dpi is about 35 MP; sample 2 gives about 8.7 MP, under the target.
        assertEquals(2, ScanBounds.inSampleSizeFor(4960, 7016))
        assertEquals(1, ScanBounds.inSampleSizeFor(2480, 3508))
        assertTrue(ScanBounds.inSampleSizeFor(20000, 20000) >= 4)
    }

    // ---- PDF page size ----

    @Test
    fun `the pdf page comes from the region or the pre-sample bounds, never the decoded bitmap`() {
        val fromRegion = ScanBounds.pdfPageSizePoints(
            ScanBounds.A4_WIDTH_MILLI_INCH,
            ScanBounds.A4_HEIGHT_MILLI_INCH
        )
        assertEquals(595 to 841, fromRegion)
        // The declared bounds before sampling are the same page.
        val fromDeclared = ScanBounds.pdfPageSizePointsFromPixels(4960, 7016, 600)
        assertEquals(fromRegion, fromDeclared)
        // The decoded bitmap at sample 2 would be half A4, which is why it is never used.
        val fromDecoded = ScanBounds.pdfPageSizePointsFromPixels(2480, 3508, 600)
        assertTrue(fromDecoded.first < fromRegion.first)
    }

    // ---- deadline ----

    @Test
    fun `the deadline budget is a minute plus twenty seconds a page, capped at fifteen minutes`() {
        assertEquals(80_000L, ScanBounds.deadlineBudgetMs(1))
        assertEquals(120_000L, ScanBounds.deadlineBudgetMs(3))
        assertEquals(15L * 60_000L, ScanBounds.deadlineBudgetMs(100))
    }

    @Test
    fun `a budget of zero or less is already spent`() {
        assertTrue(ScanBounds.deadlinePassed(0, 0, 0))
        assertTrue(ScanBounds.deadlinePassed(0, 0, -5))
        assertFalse(ScanBounds.deadlinePassed(1_000, 1_000, 60_000))
        assertTrue(ScanBounds.deadlinePassed(1_000, 61_000, 60_000))
    }
}
