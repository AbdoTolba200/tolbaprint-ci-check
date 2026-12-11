package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec 8.2: the page count the preview reports is the page count the layout produces.
 *
 * This file used to ask the print framework's adapter - onLayout, then PrintDocumentInfo.pageCount - and compare
 * that answer with the write. The adapter left the tree with the framework print path, so the half of the claim
 * about what the framework is told went with the code that told it: there is no onLayout and no
 * PrintDocumentInfo on any road a job takes now, and this file no longer pretends to check either.
 *
 * What is left is the half a person sees, and it is still about live code: the count
 * [SourcePreviewLayout.previewLayout] reports is the number of pages it laid out, and that number is what the
 * confirm screen shows and what a job row carries. A 130-line text file must make more than one page, and the
 * count must equal the pages, because a preview that says one thing and lays out another is the same defect the
 * old adapter had - a dialog promising pages the write did not produce.
 *
 * The image and Office cases are not here: [TextPagePreviewTest] covers them through the same call.
 */
@RunWith(RobolectricTestRunner::class)
class SourcePreviewLayoutPageCountTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `a 130 line text file reports the page count the layout produces`() {
        val text = (1..130).joinToString("\n") { "line $it" }
        val file = File(tmp.root, "long.txt").apply { writeText(text) }
        val layout = SourcePreviewLayout(file).previewLayout()

        assertTrue("130 lines take more than one page", layout.pageCount > 1)
        assertEquals("the reported count is the pages laid out", layout.pages.size, layout.pageCount)
    }

    @Test
    fun `a short text file reports one page`() {
        val text = File(tmp.root, "note.txt").apply { writeText("hello") }
        val layout = SourcePreviewLayout(text).previewLayout()

        assertEquals("one line of text is one page", 1, layout.pageCount)
        assertEquals("and the count is the pages laid out", 1, layout.pages.size)
    }
}
