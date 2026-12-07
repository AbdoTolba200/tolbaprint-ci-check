package com.mtolba.printerhubpro.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 44.2: the independent thermal path decides the language and the bytes in one pure place, so what
 * it would put on the wire can be asserted without a printer row and without a socket.
 *
 * The transport itself (Rust RAW send over LAN 9100, Bluetooth SPP, USB) is not run here.
 */
class Row44_2ThermalJobTest {

    private val order = "TolbaPrint market order 12: 4 items Total: 25.00 EGP"

    private fun ready(job: ThermalPrint.Job): ThermalPrint.Job.Ready {
        assertTrue("expected a ready job, got $job", job is ThermalPrint.Job.Ready)
        return job as ThermalPrint.Job.Ready
    }

    private fun refused(job: ThermalPrint.Job): ThermalPrint.Job.Refused {
        assertTrue("expected a refusal, got $job", job is ThermalPrint.Job.Refused)
        return job as ThermalPrint.Job.Refused
    }

    // ---- the printer's own claim ------------------------------------------------------------

    @Test
    fun `the language comes from the CMD field of the device id`() {
        assertEquals(ThermalPrint.Language.ZPL, ThermalPrint.languageFromDeviceId("MFG:Zebra;MDL:ZD410;CMD:ZPL"))
        assertEquals(ThermalPrint.Language.EPL, ThermalPrint.languageFromDeviceId("MFG:Generic;CMD:EPL2;"))
        assertEquals(ThermalPrint.Language.ESC_POS, ThermalPrint.languageFromDeviceId("mfg:Epson;cmd:ESC/POS"))
        assertEquals(ThermalPrint.Language.ZPL, ThermalPrint.languageFromDeviceId("CMD:ZPL"))
    }

    @Test
    fun `a model name that mentions a language is not a claim about it`() {
        // The CMD field is the claim; the model name is a name.
        assertNull(ThermalPrint.languageFromDeviceId("MFG:ZPLTech;MDL:ZPL-900;CMD:PCL"))
        assertNull(ThermalPrint.languageFromDeviceId("MFG:Zebra;MDL:ZPL-900"))
        assertNull(ThermalPrint.languageFromDeviceId(""))
    }

    // ---- the kind the caller asked for ------------------------------------------------------

    @Test
    fun `a receipt is ESC POS at the roll the caller named`() {
        val job = ready(ThermalPrint.buildJob("receipt", order, 2, 58, true, 0, 0, ""))
        assertEquals(ThermalPrint.Language.ESC_POS, job.language)
        assertArrayEquals(ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, true, 2), job.bytes)
    }

    @Test
    fun `the same language spelled differently is the same language`() {
        for (kind in listOf("escpos", "ESC/POS", "esc_pos", " Receipt ")) {
            val job = ready(ThermalPrint.buildJob(kind, order, 1, 58, false, 0, 0, ""))
            assertEquals("kind $kind", ThermalPrint.Language.ESC_POS, job.language)
        }
    }

    @Test
    fun `a roll at or over 80 mm gets the wider line and anything below it the 58 mm one`() {
        val narrow = ready(ThermalPrint.buildJob("receipt", order, 1, 58, false, 0, 0, ""))
        val wide = ready(ThermalPrint.buildJob("receipt", order, 1, 80, false, 0, 0, ""))
        val seventyNine = ready(ThermalPrint.buildJob("receipt", order, 1, 79, false, 0, 0, ""))
        assertArrayEquals(ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, false, 1), narrow.bytes)
        assertArrayEquals(ThermalPrint.receipt(ThermalPrint.Roll.MM80, order, false, 1), wide.bytes)
        assertArrayEquals(ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, false, 1), seventyNine.bytes)
    }

    @Test
    fun `a zpl label carries its size and its copy count`() {
        val job = ready(ThermalPrint.buildJob("zpl", "Shelf A3", 2, 58, false, 40, 30, ""))
        val text = String(job.bytes, Charsets.UTF_8)
        assertEquals(ThermalPrint.Language.ZPL, job.language)
        assertTrue(text.startsWith("^XA"))
        assertTrue(text.contains("^PW320"))
        assertTrue(text.contains("^LL240"))
        assertTrue(text.contains("^PQ2"))
    }

    @Test
    fun `an epl label carries its copy count`() {
        val job = ready(ThermalPrint.buildJob("epl", "Shelf A3", 3, 58, false, 40, 30, ""))
        assertEquals(ThermalPrint.Language.EPL, job.language)
        assertTrue(String(job.bytes, Charsets.US_ASCII).contains("P3"))
    }

    @Test
    fun `auto takes the language from the printer and refuses when it never said`() {
        val zpl = ready(ThermalPrint.buildJob("auto", "Shelf A3", 1, 58, false, 40, 30, "MFG:Zebra;CMD:ZPL"))
        assertEquals(ThermalPrint.Language.ZPL, zpl.language)
        val epson = ready(ThermalPrint.buildJob("auto", order, 1, 58, false, 0, 0, "MFG:Epson;CMD:ESCPOS"))
        assertEquals(ThermalPrint.Language.ESC_POS, epson.language)
        val silent = refused(ThermalPrint.buildJob("auto", order, 1, 58, false, 0, 0, ""))
        assertEquals("UNKNOWN_THERMAL_LANGUAGE", silent.code)
        assertTrue(silent.message.isNotBlank())
    }

    @Test
    fun `an unknown kind and an unusable label are refused by name`() {
        assertEquals("UNKNOWN_KIND", refused(ThermalPrint.buildJob("tspl", order, 1, 58, false, 0, 0, "")).code)
        assertEquals("INVALID_LABEL", refused(ThermalPrint.buildJob("zpl", order, 1, 58, false, 0, 30, "")).code)
        assertEquals("INVALID_LABEL", refused(ThermalPrint.buildJob("epl", order, 0, 58, false, 0, 0, "")).code)
    }

    @Test
    fun `a receipt with no copy count still prints once`() {
        val job = ready(ThermalPrint.buildJob("receipt", order, 0, 58, true, 0, 0, ""))
        assertArrayEquals(ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, true, 1), job.bytes)
    }
}
