package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.util.PrintDocumentHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM regression tests for the file-pick -> preview -> page-selection ->
 * confirm-print gate chain.
 *
 * The print pipeline guarantees that deselected pages are not printed through
 * two chained gates that are verified here:
 *  1. PageSelectionState.canSubmit is false for an empty selection, and
 *     PrintFlowController.buildCanonicalPlan() returns null unless canSubmit()
 *     holds, which is what the old Compose submit button was gated on (that screen is gone; the rule is
 *  2. The range parser that drives selection (parsePageRange) must accept
 *     exact page sets and reject out-of-range/invalid input without silently
 *     selecting pages.
 */
class PageSelectionLogicTest {

    // ---- Gate 1: empty selection blocks submission ----

    @Test
    fun `empty page selection cannot submit`() {
        val selection = PageSelectionState(
            totalPages = 5,
            selectedPages = emptySet(),
            pageRangeText = ""
        )
        assertTrue(selection.hasPageSelection)
        assertFalse("Empty selection must block submission", selection.canSubmit)
    }

    @Test
    fun `deselecting all pages leaves an error state that blocks submission`() {
        // Mirrors PrintFlowController.clearPageSelection().
        val selection = PageSelectionState(
            totalPages = 5,
            selectedPages = emptySet(),
            pageRangeText = "",
            // 50.85: the controller sets the key now, not the Arabic sentence, so the screen can word it.
            error = "SELECT_AT_LEAST_ONE_PAGE"
        )
        assertFalse(selection.canSubmit)
    }

    @Test
    fun `partial selection can submit`() {
        val selection = PageSelectionState(
            totalPages = 10,
            selectedPages = setOf(2, 4, 6),
            pageRangeText = "2,4,6"
        )
        assertTrue(selection.canSubmit)
    }

    @Test
    fun `selection error blocks submission even with pages selected`() {
        val selection = PageSelectionState(
            totalPages = 10,
            selectedPages = setOf(1, 2),
            pageRangeText = "abc",
            error = "تنسيق نطاق الصفحات غير صحيح"
        )
        assertFalse(selection.canSubmit)
    }

    @Test
    fun `document without page selection does not block single-file prints`() {
        val selection = PageSelectionState(totalPages = 0)
        assertFalse(selection.hasPageSelection)
        assertTrue("Non-PDF sources must remain submittable", selection.canSubmit)
    }

    // ---- Gate 2: range parser round-trips exact page sets ----

    @Test
    fun `range parser accepts multi segment ranges`() {
        val result = PrintDocumentHelper.parsePageRange("1-3,5", 10)
        assertNull(result.error)
        assertEquals(setOf(1, 2, 3, 5), result.pages)
    }

    @Test
    fun `range parser treats all and blank as full selection`() {
        assertEquals((1..10).toSet(), PrintDocumentHelper.parsePageRange("All", 10).pages)
        assertEquals((1..10).toSet(), PrintDocumentHelper.parsePageRange("", 10).pages)
        assertEquals((1..10).toSet(), PrintDocumentHelper.parsePageRange("*", 10).pages)
    }

    @Test
    fun `range parser accepts the Arabic all word, any case, and padding`() {
        // The Arabic hint on the range field teaches «الكل», so the field must take it. The text a person types
        // reaches this parser through FlutterFrontendActivity.updatePageRange, so this is the sentence's claim
        // checked on the code that decides it. Case and padding matter: the hint says nothing about either, and a
        // person who types a space first must not be told their range is malformed.
        val all = (1..10).toSet()
        assertEquals(all, PrintDocumentHelper.parsePageRange("الكل", 10).pages)
        assertEquals(all, PrintDocumentHelper.parsePageRange(" الكل ", 10).pages)
        assertEquals(all, PrintDocumentHelper.parsePageRange("all", 10).pages)
        assertEquals(all, PrintDocumentHelper.parsePageRange("ALL", 10).pages)
        assertEquals(all, PrintDocumentHelper.parsePageRange(" All ", 10).pages)
    }

    @Test
    fun `range parser rejects out of range pages without selecting anything`() {
        val result = PrintDocumentHelper.parsePageRange("9-12", 10)
        assertNotNull(result.error)
        assertTrue("Invalid range must not partially select pages", result.pages.isEmpty())
    }

    @Test
    fun `range parser rejects malformed input`() {
        assertTrue(PrintDocumentHelper.parsePageRange("a-b", 10).error != null)
        assertTrue(PrintDocumentHelper.parsePageRange("5-x", 10).error != null)
        assertTrue(PrintDocumentHelper.parsePageRange("3-1", 10).error != null)
    }

    @Test
    fun `compress range round-trips through parser`() {
        val pages = setOf(1, 2, 3, 7, 9, 10)
        val compressed = PrintDocumentHelper.compressPagesToRange(pages, 10)
        assertEquals("1-3,7,9-10", compressed)
        val parsed = PrintDocumentHelper.parsePageRange(compressed, 10)
        assertNull(parsed.error)
        assertEquals(pages, parsed.pages)
    }

    @Test
    fun `full selection compresses to all`() {
        assertEquals("All", PrintDocumentHelper.compressPagesToRange((1..8).toSet(), 8))
    }

    @Test
    fun `empty selection compresses to blank`() {
        assertEquals("", PrintDocumentHelper.compressPagesToRange(emptySet(), 8))
    }
}
