package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 32.3: the file's needs include margins and scaling, so the plan says both.
 *
 * The row names paper, colour, duplex, quality, margins, scaling, selected pages, copies and
 * collation. The plan carried everything except margins and scaling, so a user who picked a margin
 * or a scaling mode saw neither on the confirm sheet, and the plan did not record it either.
 *
 * Both are optional rows on purpose: a printer that decides its own margin is a real answer, so an
 * unset margin or scaling is shown as "not chosen" and does NOT hold the plan back. Only a setting
 * that must be answered keeps the plan incomplete, and that is asserted here too.
 */
class Row32_3PlanMarginsScalingTest {

    private fun plan(settings: PrintSettings) =
        PrintPlanBuilder.plan(settings, DocumentFacts(totalPages = 4))

    private fun row(plan: PrintPlan, label: String): PlanLine =
        plan.lines.first { it.label == label }

    @Test
    fun `margins and scaling are rows on the sheet`() {
        val built = plan(PrintSettings(printerName = "HP", mediaSize = "A4", trayName = "tray-1"))
        assertTrue(built.lines.any { it.label == "الهوامش" })
        assertTrue(built.lines.any { it.label == "التحجيم" })
    }

    @Test
    fun `a margin nobody chose reads as not chosen and does not block the plan`() {
        val built = plan(PrintSettings(printerName = "HP", mediaSize = "A4", trayName = "tray-1"))
        val margins = row(built, "الهوامش")
        assertFalse(margins.chosen)
        assertEquals(PrintPlanBuilder.NOT_CHOSEN, margins.value)
        assertNull(built.marginHundredthsOfMm)
        // The whole point of an optional row: it is on the sheet, and it does not hold the send back.
        // (The plan is not "ready" here because paper type, colour and quality are unanswered - which is
        // the control in the last test - so the assertion is about these two rows only.)
        assertFalse(built.missing.contains("الهوامش"))
        assertFalse(built.missing.contains("التحجيم"))
    }

    @Test
    fun `a chosen margin is shown in millimetres and carried on the plan`() {
        val built = plan(
            PrintSettings(printerName = "HP", mediaSize = "A4", trayName = "tray-1", marginHundredthsOfMm = 1200)
        )
        assertEquals("12 مم", row(built, "الهوامش").value)
        assertTrue(row(built, "الهوامش").chosen)
        assertEquals(1200, built.marginHundredthsOfMm)
    }

    @Test
    fun `a scaling mode is shown in the user's words and carried on the plan`() {
        val built = plan(
            PrintSettings(printerName = "HP", mediaSize = "A4", trayName = "tray-1", scaling = "fit")
        )
        assertEquals("ملاءمة الصفحة", row(built, "التحجيم").value)
        assertEquals("fit", built.scaling)
        assertEquals("تعبئة الصفحة", row(plan(PrintSettings(scaling = "fill")), "التحجيم").value)
        assertEquals("الحجم الفعلي", row(plan(PrintSettings(scaling = "actual")), "التحجيم").value)
    }

    @Test
    fun `a scaling word the app does not know is shown as it came`() {
        // Not translated into something the user did not pick, and not silently dropped.
        assertEquals("auto", row(plan(PrintSettings(scaling = "auto")), "التحجيم").value)
    }

    @Test
    fun `a setting that must be answered still holds the plan back`() {
        // The control for the optional rows: media size is required, so an unset one is still missing.
        val built = plan(PrintSettings(printerName = "HP", trayName = "tray-1"))
        assertTrue(built.missing.contains("مقاس الورق"))
        assertFalse(built.ready)
    }
}
