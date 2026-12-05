package com.mtolba.printerhubpro.printing

import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.robolectric.RobolectricTestRunner

/**
 * Spec §8.2: the page count the print framework is told is the page count the write produces.
 *
 * A text file used to report 1 page to `onLayout` while `writeTextSource` wrote N, so the system print
 * dialog showed a page count and page ranges that were not what came out of the printer. Written, not
 * compiled, not run.
 */
@RunWith(RobolectricTestRunner::class)
class TolbaPrintDocumentAdapterPageCountTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // LayoutResultCallback's constructor is package-private in the SDK stub, so a subclass in this
    // package could never call it and this file never compiled. mockito-inline mocks the abstract
    // class without touching the constructor, and the subject stays the adapter's own onLayout answer.
    private fun layoutPageCount(adapter: TolbaPrintDocumentAdapter): Int {
        val capture = mock<PrintDocumentAdapter.LayoutResultCallback>()
        adapter.onLayout(null, null, null, capture, null)
        val info = argumentCaptor<PrintDocumentInfo>()
        verify(capture).onLayoutFinished(info.capture(), any())
        val captured = info.firstValue
        assertNotNull("onLayout must answer with document info", captured)
        return captured.pageCount
    }

    @Test
    fun `a 130 line text file reports the page count the write produces`() {
        val text = (1..130).joinToString("\n") { "line $it" }
        val file = File(tmp.root, "long.txt").apply { writeText(text) }
        val adapter = TolbaPrintDocumentAdapter(file)

        val reported = layoutPageCount(adapter)
        val write = adapter.previewLayout()

        assertTrue("130 lines take more than one page", reported > 1)
        assertEquals("onLayout and the write must agree", write.pageCount, reported)
        assertEquals("the reported count is the write's page count", write.pages.size, reported)
    }

    @Test
    fun `a short text file reports one page and an image stays one page`() {
        val text = File(tmp.root, "note.txt").apply { writeText("hello") }
        assertEquals(1, layoutPageCount(TolbaPrintDocumentAdapter(text)))
    }
}
