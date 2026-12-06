package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Spec 50.27: a place the user set is the place that comes back, and a coordinate that is not a place
 * is refused rather than stored as one. The store is the host half of the distance line: without it
 * the Dart side could measure a distance once and lose it on the next screen.
 */
class PrinterPlaceStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store(): PrinterPlaceStore =
        PrinterPlaceStore(File(tmp.newFolder(), "printer-places.tsv"))

    @Test
    fun `a saved place comes back and a second printer does not disturb the first`() {
        val s = store()
        assertTrue(s.put(PrinterPlace("p1", 30.0444, 31.2357, "المكتب")))
        assertTrue(s.put(PrinterPlace("p2", 30.05, 31.24)))
        assertEquals(PrinterPlace("p1", 30.0444, 31.2357, "المكتب"), s.get("p1"))
        assertEquals(2, s.all().size)
        assertNull(s.get("p2")?.label)
    }

    @Test
    fun `clearing one printer leaves the others`() {
        val s = store()
        s.put(PrinterPlace("p1", 30.0, 31.0))
        s.put(PrinterPlace("p2", 31.0, 32.0))
        assertTrue(s.clear("p1"))
        assertFalse(s.clear("p1"))
        assertEquals(setOf("p2"), s.all().keys)
    }

    @Test
    fun `a coordinate that is not a place is refused`() {
        val s = store()
        assertFalse(s.put(PrinterPlace("p1", 91.0, 31.0)))
        assertFalse(s.put(PrinterPlace("p1", 30.0, 181.0)))
        assertFalse(s.put(PrinterPlace("p1", Double.NaN, 31.0)))
        assertTrue(s.all().isEmpty())
    }

    @Test
    fun `a corrupt line costs one entry, not the file`() {
        val f = File(tmp.newFolder(), "printer-places.tsv")
        val s = PrinterPlaceStore(f)
        s.put(PrinterPlace("p1", 30.0, 31.0, "desk"))
        f.appendText("p2\tnonsense\n")
        s.put(PrinterPlace("p3", 32.0, 33.0))
        assertEquals(setOf("p1", "p3"), s.all().keys)
    }

    @Test
    fun `a tab in the label does not become a second column`() {
        val s = store()
        s.put(PrinterPlace("p1", 30.0, 31.0, "desk\tby the window"))
        // One tab becomes one space, so the label cannot gain a column and the line still parses back.
        assertEquals("desk by the window", s.get("p1")?.label)
    }
}
