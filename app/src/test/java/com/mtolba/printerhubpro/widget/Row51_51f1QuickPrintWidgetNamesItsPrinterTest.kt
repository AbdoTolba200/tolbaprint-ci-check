package com.mtolba.printerhubpro.widget

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.mtolba.printerhubpro.R
import com.mtolba.printerhubpro.model.PrinterDevice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Row 51.51.f1: the Quick Print widget names the printer it will print to.
 *
 * The row's closing condition is a witness on the screen, not on the state object: QuickPrintWidgetStateTest already
 * proves the state carries a name, and it says in its own header that it does not prove the provider paints it. So
 * these tests build the widget's own RemoteViews, apply them the way the launcher does, and read the text of the
 * TextView the widget shows - the words a person sees on the home screen.
 *
 * What it proves: with a default printer saved, the widget's state line carries that printer's name; with a name the
 * person gave the printer, it carries that name; and with nothing saved it names no printer rather than leaving a
 * blank or borrowing one. Deleting the state line, painting it without the name, or dropping the name from
 * QuickPrintWidgetState turns these red.
 *
 * What it does NOT cover: that a launcher draws the RemoteViews, that the widget is on a home screen at all, or how the
 * line reads in either language. Written, not compiled or run here - there is no Kotlin toolchain in this environment;
 * CI's android-unit-tests job compiles and runs it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Row51_51f1QuickPrintWidgetNamesItsPrinterTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    private fun printer(
        name: String = "Office LaserJet",
        ip: String = "192.168.1.10",
        customName: String = "",
        isDefault: Boolean = false,
        status: String = "ONLINE",
    ) = PrinterDevice(
        name = name,
        ip = ip,
        customName = customName,
        isDefault = isDefault,
        status = status,
    )

    /** The state line as the launcher would draw it: the RemoteViews applied to a parent and the text read back. */
    private fun stateLine(printers: List<PrinterDevice>): String {
        val state = QuickPrintWidget.stateFor(printers)
        val views = QuickPrintWidgetProvider().widgetViews(context, 1, state, null)
        val parent = FrameLayout(context)
        val rendered: View = views.apply(context, parent)
        return rendered.findViewById<TextView>(R.id.widget_quick_print_state).text.toString()
    }

    @Test
    fun `the widget's own line carries the default printer's name`() {
        val line = stateLine(listOf(printer(isDefault = true)))
        assertTrue("the widget line names the printer it will use: $line", line.contains("Office LaserJet"))
    }

    @Test
    fun `the name the person gave the printer is the name on the widget`() {
        val line = stateLine(listOf(printer(customName = "Room 204", isDefault = true)))
        assertTrue("the widget shows the name the person set: $line", line.contains("Room 204"))
    }

    @Test
    fun `with nothing saved the widget names no printer`() {
        val line = stateLine(emptyList())
        assertFalse("no printer is invented when none is saved: $line", line.contains("Office LaserJet"))
        assertTrue("the line still says something: $line", line.isNotBlank())
    }

    @Test
    fun `the painted line is the state's own sentence, with the name in front of the fact`() {
        // One rule, one line: the widget paints what the state says, so the widget and the tile cannot drift into two
        // different sentences about the same default printer. The fact is not rebuilt here - only its position is
        // checked, because the words are resources and this test would otherwise pin a translation.
        val printers = listOf(printer(isDefault = true))
        val state = QuickPrintWidget.stateFor(printers)
        val line = stateLine(printers)
        assertTrue("the line begins with the printer's name: $line", line.startsWith(state.printerName))
        assertTrue("and carries a fact after it: $line", line.length > state.printerName.length)
    }
}
