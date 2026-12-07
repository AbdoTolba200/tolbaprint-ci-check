package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 44.3: the approximate preview, and the warning that it is not the printer's own font.
 *
 * The receipt preview wraps at the roll's columns; the label preview says what the label can hold and
 * what it cannot, because a label that overflows is the mistake a preview exists to catch. Nothing here
 * opens a socket: the preview is a pure sketch of the layout, and every answer says so.
 */
class Row44_3PreviewTest {

    private val order = "TolbaPrint market order 12: 4 items Total: 25.00 EGP"
    private val shelf = "Shelf A3 pick 12 units before Friday evening shift"

    @Test
    fun `a 58 mm receipt previews at 32 columns and carries the warning`() {
        val reply = ThermalPrint.previewReply("receipt", order, 58, 0, 0)
        assertEquals(true, reply["ok"])
        assertEquals("ESC_POS", reply["language"])
        assertEquals(32, reply["columns"])
        assertEquals(384, reply["widthDots"])
        assertEquals(listOf("TolbaPrint market order 12: 4", "items Total: 25.00 EGP"), reply["lines"])
        assertEquals(emptyList<String>(), reply["overflowLines"])
        assertEquals(ThermalPrint.PREVIEW_WARNING, reply["warning"])
    }

    @Test
    fun `an 80 mm receipt previews at 48 columns`() {
        val reply = ThermalPrint.previewReply("receipt", order, 80, 0, 0)
        assertEquals(48, reply["columns"])
        assertEquals(576, reply["widthDots"])
        assertEquals(listOf("TolbaPrint market order 12: 4 items Total: 25.00", "EGP"), reply["lines"])
        assertEquals(ThermalPrint.PREVIEW_WARNING, reply["warning"])
    }

    @Test
    fun `a 40 by 30 mm label holds six lines of sixteen characters`() {
        val preview = ThermalPrint.previewLabel(40, 30, shelf)!!
        assertEquals(320, preview.widthDots)
        assertEquals(240, preview.heightDots)
        assertEquals(16, preview.columns)
        assertEquals(6, preview.capacity)
        assertEquals(listOf("Shelf A3 pick 12", "units before", "Friday evening", "shift"), preview.lines)
        assertTrue("a text that fits has nothing to overflow", preview.overflowLines.isEmpty())
        assertEquals(ThermalPrint.PREVIEW_WARNING, preview.warning)
    }

    @Test
    fun `a label that cannot hold its text names the lines that will not print`() {
        val preview = ThermalPrint.previewLabel(40, 30, "$shelf $shelf")!!
        assertEquals(6, preview.lines.size)
        assertEquals(listOf("evening shift"), preview.overflowLines)
    }

    @Test
    fun `a size that is not a label is not previewed`() {
        assertNull(ThermalPrint.previewLabel(0, 30, shelf))
        assertNull(ThermalPrint.previewLabel(40, 0, shelf))
        assertNull(ThermalPrint.previewLabel(301, 30, shelf))
    }

    @Test
    fun `a label preview without a label size is refused, with the warning still attached`() {
        val reply = ThermalPrint.previewReply("zpl", shelf, 58, 0, 0)
        assertEquals(false, reply["ok"])
        assertEquals("LABEL_SIZE_REQUIRED", reply["code"])
        assertEquals(ThermalPrint.PREVIEW_WARNING, reply["warning"])
    }

    @Test
    fun `an unknown language is refused rather than previewed as something else`() {
        val reply = ThermalPrint.previewReply("tspl", shelf, 58, 40, 30)
        assertEquals(false, reply["ok"])
        assertEquals("UNKNOWN_KIND", reply["code"])
        assertEquals(ThermalPrint.PREVIEW_WARNING, reply["warning"])
    }

    @Test
    fun `an epl label previews in its own language`() {
        val reply = ThermalPrint.previewReply("epl", shelf, 58, 40, 30)
        assertEquals(true, reply["ok"])
        assertEquals("EPL", reply["language"])
        assertEquals(16, reply["columns"])
        assertEquals(ThermalPrint.PREVIEW_WARNING, reply["warning"])
    }

    @Test
    fun `every answer that previews anything carries the warning`() {
        val answers = listOf(
            ThermalPrint.previewReply("receipt", order, 58, 0, 0),
            ThermalPrint.previewReply("zpl", shelf, 58, 40, 30),
            ThermalPrint.previewReply("epl", shelf, 58, 40, 30),
            ThermalPrint.previewReply("auto", shelf, 58, 40, 30)
        )
        for (answer in answers) {
            assertEquals(ThermalPrint.PREVIEW_WARNING, answer["warning"])
        }
    }
}
