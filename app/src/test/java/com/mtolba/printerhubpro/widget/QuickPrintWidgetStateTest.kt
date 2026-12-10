package com.mtolba.printerhubpro.widget

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.tile.QuickPrintTileReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Row 50.53: the home-screen widget says what Quick Print will use, before it is tapped.
 *
 * What these tests prove: the widget names the default printer and the fact about it, each state a
 * printer can be in has its own reason, and the honest cases (nothing saved, nothing chosen, the
 * default unreachable, the store unreadable) are told apart instead of all looking like a widget that
 * is ready to print.
 *
 * What they do not prove: that the provider paints the line (that is RemoteViews, which needs a device
 * or Robolectric) or that the strings read well. Written, not compiled or run here - CI's Kotlin
 * unit-test job compiles it.
 */
class QuickPrintWidgetStateTest {

    private fun printer(
        name: String = "Office LaserJet",
        ip: String = "192.168.1.10",
        customName: String = "",
        isDefault: Boolean = false,
        status: String = "UNKNOWN",
    ) = PrinterDevice(
        name = name,
        ip = ip,
        customName = customName,
        isDefault = isDefault,
        status = status,
    )

    @Test
    fun `an online default printer is named on the widget with its fact`() {
        val state = QuickPrintWidget.stateFor(listOf(printer(isDefault = true, status = "ONLINE")))
        assertEquals(QuickPrintWidgetLine.PRINTER_AND_FACT, state.line)
        assertEquals(QuickPrintTileReason.ONLINE, state.reason)
        assertEquals("Office LaserJet", state.printerName)
        assertEquals("Office LaserJet · متصلة", state.text("متصلة"))
    }

    @Test
    fun `the name the user gave the printer wins over the one discovery found`() {
        val state = QuickPrintWidget.stateFor(
            listOf(printer(customName = "My printer", isDefault = true, status = "ONLINE"))
        )
        assertEquals("My printer", state.printerName)
    }

    @Test
    fun `no saved printer is a fact with no name, not a blank widget`() {
        val state = QuickPrintWidget.stateFor(emptyList())
        assertEquals(QuickPrintWidgetLine.FACT_ONLY, state.line)
        assertEquals(QuickPrintTileReason.NO_PRINTERS, state.reason)
        assertEquals("", state.printerName)
        assertEquals("لا توجد طابعات محفوظة", state.text("لا توجد طابعات محفوظة"))
    }

    @Test
    fun `printers saved but none chosen as default says that, and names none`() {
        val state = QuickPrintWidget.stateFor(listOf(printer(status = "ONLINE")))
        assertEquals(QuickPrintTileReason.NO_DEFAULT_PRINTER, state.reason)
        assertEquals("", state.printerName)
        assertNotEquals(
            "a saved printer with no default must not read as nothing saved",
            QuickPrintWidget.stateFor(emptyList()).reason,
            state.reason
        )
    }

    @Test
    fun `an unreachable default printer keeps its name and says it is offline`() {
        val state = QuickPrintWidget.stateFor(listOf(printer(isDefault = true, status = "OFFLINE")))
        assertEquals(QuickPrintTileReason.OFFLINE, state.reason)
        assertEquals("Office LaserJet", state.printerName)
    }

    @Test
    fun `a default printer that reports no state says so instead of looking ready`() {
        val state = QuickPrintWidget.stateFor(listOf(printer(isDefault = true, status = "NOT_REPORTED")))
        assertEquals(QuickPrintTileReason.STATE_NOT_REPORTED, state.reason)
        assertNotEquals(QuickPrintTileReason.ONLINE, state.reason)
    }

    @Test
    fun `a store that could not be read is its own case, never no printers`() {
        val unreadable = QuickPrintWidget.unreadable()
        assertEquals(QuickPrintTileReason.STATE_UNREADABLE, unreadable.reason)
        assertEquals("", unreadable.printerName)
        assertNotEquals(QuickPrintWidget.stateFor(emptyList()).reason, unreadable.reason)
    }
}
