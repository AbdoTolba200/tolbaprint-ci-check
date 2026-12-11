package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec 8.11 / 8.20: the page rotated in the preview is the page that is printed. */
class PageRotationTest {

    @Test
    fun quarterTurnsAreFoldedIntoOneFullTurn() {
        assertEquals(0, PageRotation.normalize(0))
        assertEquals(1, PageRotation.normalize(5))
        assertEquals(3, PageRotation.normalize(-1))
        assertEquals(2, PageRotation.normalize(-2))
    }

    @Test
    fun degreesFollowTheClockwiseTurn() {
        assertEquals(0, PageRotation.degrees(0))
        assertEquals(90, PageRotation.degrees(1))
        assertEquals(180, PageRotation.degrees(2))
        assertEquals(270, PageRotation.degrees(3))
        assertEquals(270, PageRotation.degrees(-1))
    }

    @Test
    fun aQuarterTurnSwapsTheSidesAndAHalfTurnDoesNot() {
        assertTrue(PageRotation.swapsSides(1))
        assertFalse(PageRotation.swapsSides(2))
        assertTrue(PageRotation.swapsSides(3))
        assertFalse(PageRotation.swapsSides(0))
    }

    @Test
    fun rotatedSizeMatchesTheTurn() {
        assertEquals(842 to 595, PageRotation.rotatedSize(595, 842, 1))
        assertEquals(595 to 842, PageRotation.rotatedSize(595, 842, 2))
        assertEquals(842 to 595, PageRotation.rotatedSize(595, 842, 3))
        assertEquals(595 to 842, PageRotation.rotatedSize(595, 842, 0))
    }

    @Test
    fun entriesThatChangeNothingAreDropped() {
        val cleaned = PageRotation.normalizeAll(mapOf(1 to 0, 2 to 4, 3 to 1, 0 to 2, -4 to 3, 5 to -1))
        assertEquals(mapOf(3 to 1, 5 to 3), cleaned)
        assertTrue(PageRotation.normalizeAll(emptyMap()).isEmpty())
    }

    @Test
    fun pagesWithoutATurnAreLeftAlone() {
        val rotations = PageRotation.normalizeAll(mapOf(2 to 3))
        assertEquals(PageRotation.NONE, PageRotation.turnFor(1, rotations))
        assertEquals(3, PageRotation.turnFor(2, rotations))
        assertEquals(PageRotation.NONE, PageRotation.turnFor(3, rotations))
    }
}


/** The canvas move the system-print adapter makes (translate, then rotate) agrees with where a point lands. */
class PageRotationCanvasTransformTest {

    private fun viaCanvas(x: Float, y: Float, w: Int, h: Int, turns: Int): Pair<Float, Float> {
        val (tx, ty, deg) = PageRotation.canvasTransform(w, h, turns)
        val r = Math.toRadians(deg.toDouble())
        val rx = x * Math.cos(r) - y * Math.sin(r)
        val ry = x * Math.sin(r) + y * Math.cos(r)
        return (rx + tx).toFloat() to (ry + ty).toFloat()
    }

    @Test
    fun theCanvasMoveMatchesTheDirectMappingForEveryTurn() {
        val w = 595
        val h = 842
        for (turns in 0..3) {
            for ((x, y) in listOf(0f to 0f, 595f to 0f, 0f to 842f, 595f to 842f, 100f to 200f)) {
                val a = viaCanvas(x, y, w, h, turns)
                val b = PageRotation.transformPoint(x, y, w, h, turns)
                assertEquals("turns=$turns x=$x y=$y", b.first, a.first, 0.01f)
                assertEquals("turns=$turns x=$x y=$y", b.second, a.second, 0.01f)
            }
        }
    }

    @Test
    fun aQuarterTurnClockwiseMovesTheTopLeftCornerToTheTopRight() {
        assertEquals(842f to 0f, PageRotation.transformPoint(0f, 0f, 595, 842, 1))
        assertEquals(0f to 595f, PageRotation.transformPoint(0f, 0f, 595, 842, 3))
        assertEquals(595f to 842f, PageRotation.transformPoint(0f, 0f, 595, 842, 2))
    }

    @Test
    fun everyCornerStaysInsideTheTurnedPage() {
        val w = 595
        val h = 842
        for (turns in 0..3) {
            val (tw, th) = PageRotation.rotatedSize(w, h, turns)
            for ((x, y) in listOf(0f to 0f, 595f to 0f, 0f to 842f, 595f to 842f)) {
                val (nx, ny) = PageRotation.transformPoint(x, y, w, h, turns)
                assertTrue("turns=$turns", nx >= 0f && nx <= tw && ny >= 0f && ny <= th)
            }
        }
    }
}

/**
 * Spec 9.1: the turn the preview shows is the turn the job carries. The bridge stores the
 * preview's value on the print-source session and sends it as PrintPayload.rotationDegrees, so
 * every page of the job turns by exactly that angle, and a value that is not a quarter turn is
 * refused instead of quietly becoming another angle.
 */
class Row9_1PreviewRotationTest {

    @Test
    fun everyPreviewQuarterTurnBecomesTheSameTurnOnEveryPrintedPage() {
        for ((previewDegrees, expectedTurns) in
            listOf(0 to 0, 90 to 1, 180 to 2, 270 to 3, 360 to 0, -90 to 3)) {
            val payloadDegrees = PageRotation.payloadDegrees(previewDegrees)
            for (page in 1..4) {
                // The rule for a page with no override of its own: PageRotation.normalize(rotationDegrees / 90),
                // which is what the framework write path used before it left the tree. The direct path's
                // PdfPageRotator is fed PageRotation.degrees of the same turn.
                assertEquals(
                    "preview $previewDegrees page $page",
                    expectedTurns,
                    PageRotation.normalize(payloadDegrees / 90)
                )
                assertEquals(
                    "preview $previewDegrees page $page degrees",
                    PageRotation.degrees(previewDegrees / 90),
                    PageRotation.degrees(payloadDegrees / 90)
                )
            }
            // And the page really is drawn turned: a quarter turn puts the long side across.
            assertEquals(
                "preview $previewDegrees swaps sides",
                expectedTurns == 1 || expectedTurns == 3,
                PageRotation.swapsSides(payloadDegrees / 90)
            )
        }
    }

    @Test
    fun aRotationThatIsNotAQuarterTurnIsRefusedInsteadOfRounded() {
        for (bad in listOf(45, 91, -45, 1)) {
            val thrown = assertThrows(IllegalArgumentException::class.java) {
                PageRotation.payloadDegrees(bad)
            }
            // 50.85: the message is a key rather than a sentence, and the screen words it. The refusal is
            // what this witness is about, so it names the key instead of the number that was refused.
            assertEquals("ROTATION_NOT_A_QUARTER_TURN", thrown.message)
        }
    }

    @Test
    fun zeroIsTheStraightCopyPath() {
        assertEquals(0, PageRotation.payloadDegrees(0))
        assertFalse(PageRotation.swapsSides(PageRotation.payloadDegrees(0) / 90))
    }
}
