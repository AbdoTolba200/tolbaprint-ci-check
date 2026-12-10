package com.mtolba.printerhubpro.printing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec §32.7. The expected sheet content is written out here by hand, as a person reading the confirm
 * screen would check it; nothing is copied from PrintPlanBuilder.
 */
class PrintPlanTest {

    private val fullSettings = PrintSettings(
        printerName = "HP LaserJet M404",
        trayName = "Tray 2",
        mediaSize = "A4",
        mediaType = "عادي",
        colour = PrintColour.MONO,
        quality = PrintQuality.NORMAL,
        duplex = true,
        finishing = null,
        copies = 1,
        selectedPages = null
    )

    @Test
    fun `a fully chosen plan is ready and lists every setting on the sheet`() {
        val plan = PrintPlanBuilder.plan(fullSettings, DocumentFacts(totalPages = 10))
        assertTrue(plan.ready)
        // 32.3: the sheet now carries margins and scaling too, so it is twelve rows rather than ten.
        // The two new rows are appended, so every index below still points at the row it named.
        assertEquals(12, plan.lines.size)
        assertEquals("الطابعة", plan.lines[0].label)
        assertEquals("HP LaserJet M404", plan.lines[0].value)
        assertEquals("A4", plan.lines[2].value)
        assertEquals("ملون", PrintColour.COLOUR.label)
        assertEquals("أبيض وأسود", plan.lines[4].value)
        assertEquals("نعم", plan.lines[6].value)
        assertEquals("بدون", plan.lines[7].value)
        assertEquals("كل الصفحات (10)", plan.lines[9].value)
    }

    @Test
    fun `an unchosen setting is shown as not chosen and blocks readiness`() {
        val plan = PrintPlanBuilder.plan(PrintSettings(mediaSize = "A4"), DocumentFacts(totalPages = 4))
        assertFalse(plan.ready)
        assertEquals(listOf("الطابعة", "درج الورق", "نوع الورق", "اللون", "الجودة"), plan.missing)
        assertEquals(PrintPlanBuilder.NOT_CHOSEN, plan.lines[0].value)
        assertFalse(plan.lines[0].chosen)
        assertTrue(plan.lines[2].chosen)
    }

    @Test
    fun `a blank printer name is not chosen either`() {
        val plan = PrintPlanBuilder.plan(fullSettings.copy(printerName = "   "), DocumentFacts(totalPages = 2))
        assertEquals(listOf("الطابعة"), plan.missing)
        assertEquals("غير محدد", plan.lines[0].value)
    }

    @Test
    fun `zero copies becomes one copy and says so`() {
        val plan = PrintPlanBuilder.plan(fullSettings.copy(copies = 0), DocumentFacts(totalPages = 6))
        assertEquals(1, plan.copies)
        assertEquals("1", plan.lines[8].value)
        assertTrue(plan.warnings.any { it.code == "COPIES_INVALID" })
    }

    @Test
    fun `the sheet count comes from the same estimator as the print path`() {
        val plan = PrintPlanBuilder.plan(
            fullSettings.copy(selectedPages = listOf(1, 2, 3), copies = 2),
            DocumentFacts(totalPages = 10)
        )
        assertEquals(6, plan.impressions)
        assertEquals(4, plan.sheets)
        assertEquals("1,2,3", plan.lines[9].value)
    }

    @Test
    fun `a page outside the document is warned about on the sheet`() {
        val plan = PrintPlanBuilder.plan(
            fullSettings.copy(selectedPages = listOf(1, 12)),
            DocumentFacts(totalPages = 10)
        )
        assertEquals(1, plan.impressions)
        assertTrue(plan.warnings.any { it.code == "SELECTION_OUTSIDE_DOCUMENT" })
    }

    @Test
    fun `a chosen finishing is shown by name and carried on the plan`() {
        val plan = PrintPlanBuilder.plan(fullSettings.copy(finishing = "staple"), DocumentFacts(totalPages = 2))
        assertEquals("تدبيس", plan.lines[7].value)
        assertEquals("staple", plan.finishing)
    }

    /**
     * 34.11: the row prints "بدون" only when nobody asked. A name the sheet's own table does not know
     * is printed as it is - the job did ask for something, and printing "بدون" would be the sheet
     * inventing an answer to a question it was never asked.
     */
    @Test
    fun `a finishing the sheet does not know is shown as its own name`() {
        val plan = PrintPlanBuilder.plan(fullSettings.copy(finishing = "emboss"), DocumentFacts(totalPages = 2))
        assertEquals("emboss", plan.lines[7].value)
        assertEquals("emboss", plan.finishing)
    }

    /**
     * 34.11: two names, one table. The confirm row words a finishing through the file-level
     * finishingText and the setup step words it through PrintPlanBuilder.finishingLabel. If they ever
     * disagree, the picker and the sheet would name the same operation differently, and no other test
     * would say so. finishingText is private to Models.kt, so the row it words is where the two can be
     * held against each other from here.
     */
    @Test
    fun `the plan row and the sheet label word a finishing the same way`() {
        val names = listOf(
            "staple", "punch", "bind", "saddle-stitch", "edge-stitch", "fold", "trim", "booklet",
            // One the table does not know: both must hand back the printer's own word.
            "emboss"
        )
        for (name in names) {
            val plan = PrintPlanBuilder.plan(fullSettings.copy(finishing = name), DocumentFacts(totalPages = 2))
            assertEquals(
                "the row and the label disagree about $name",
                PrintPlanBuilder.finishingLabel(name),
                plan.lines[7].value
            )
        }
        val none = PrintPlanBuilder.plan(fullSettings.copy(finishing = null), DocumentFacts(totalPages = 2))
        assertEquals("nobody chose one, so the row says so", "بدون", none.lines[7].value)
        assertEquals("a blank name is nobody's choice, not a label", "", PrintPlanBuilder.finishingLabel("  "))
    }

    @Test
    fun `no finishing is shown as none`() {
        val plan = PrintPlanBuilder.plan(fullSettings.copy(finishing = null), DocumentFacts(totalPages = 2))
        assertEquals("بدون", plan.lines[7].value)
        assertNull(plan.finishing)
    }

    @Test
    fun `an unknown page count is said out loud instead of being counted`() {
        val plan = PrintPlanBuilder.plan(fullSettings, DocumentFacts(totalPages = null))
        assertEquals("كل الصفحات (العدد غير معروف)", plan.lines[9].value)
        assertEquals(null, plan.impressions)
        assertTrue(plan.warnings.any { it.code == "PAGES_UNKNOWN" })
    }
}
