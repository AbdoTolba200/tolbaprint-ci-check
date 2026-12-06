package com.mtolba.printerhubpro.flutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 46.1: clause 5 asks for a model-matching official image but does not say where it comes from, what licence
 * covers it, or how it is updated. Until it does, the app's own copy must stay silent on all three: a label
 * that named a source, a licence or an update method would state something the spec never established.
 *
 * This is a copy guard, not a behaviour test. The gate itself (no source, licence or verification date means
 * no image) is pinned in PrinterImagePlaceholderTest.
 */
class Row46_1ProvenanceSilenceTest {

    private val labels = listOf(PrinterImagePlaceholder.LABEL_AR, PrinterImagePlaceholder.LABEL_EN)

    @Test
    fun `the placeholder label names no source, no licence and no update method`() {
        val forbidden = listOf(
            // source claims
            "official", "catalog", "vendor", "manufacturer", "مصدر", "رسمي",
            // licence claims
            "licen", "copyright", "رخصة", "ترخيص", "حقوق",
            // update-method claims
            "update", "download", "sync", "تحديث", "تنزيل", "مزامنة"
        )
        for (label in labels) {
            val lower = label.lowercase()
            for (word in forbidden) {
                assertFalse("the label must not claim '$word': $label", lower.contains(word.lowercase()))
            }
        }
    }

    @Test
    fun `the placeholder label names no brand and no model`() {
        val brands = listOf("hp", "canon", "epson", "brother", "xerox", "ricoh", "kyocera", "samsung", "lexmark")
        for (label in labels) {
            for (brand in brands) {
                assertFalse("the label must not name a brand: $label", label.lowercase().contains(brand))
            }
        }
    }

    @Test
    fun `the slot carries only what to draw, and no provenance to read`() {
        val hidden = PrinterImagePlaceholder.slot(showImage = false)
        assertEquals(
            setOf(
                "showImage", "placeholder", "placeholderKind", "placeholderLabelAr", "placeholderLabelEn"
            ),
            hidden.keys
        )
        assertTrue(hidden["placeholder"] != null)
        // One shape either way: when an image shows, the placeholder keys are present and null.
        val shown = PrinterImagePlaceholder.slot(showImage = true)
        assertEquals(hidden.keys, shown.keys)
        assertNull(shown["placeholder"])
    }
}
