package com.mtolba.printerhubpro.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Row 44.1: one working command language for one roll width - ESC/POS on a 58 mm roll, 32 columns of font A.
 *
 * These are the bytes a printer would receive, written out as a fixed fixture instead of being recomputed from
 * the builder, so a change to the init, the wrapping, the feed or the cut has to be seen here and accepted. The
 * transport itself (the Rust RAW send, Bluetooth, USB) is not run: this proves the stream, not the socket.
 */
class Row44_1ReceiptWireTest {

    private val escInit = byteArrayOf(0x1B, 0x40)
    private val lf = byteArrayOf(0x0A)
    private val feed = byteArrayOf(0x1B, 0x64, 0x03)
    private val cut = byteArrayOf(0x1D, 0x56, 0x42, 0x00)

    private val order = "TolbaPrint market order 12: 4 items Total: 25.00 EGP"

    private fun ascii(text: String) = text.toByteArray(Charsets.US_ASCII)

    private fun countOf(haystack: ByteArray, needle: ByteArray): Int {
        var count = 0
        var i = 0
        while (i <= haystack.size - needle.size) {
            var match = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) {
                count++
                i += needle.size
            } else {
                i++
            }
        }
        return count
    }

    @Test
    fun `a 58 mm receipt is init, 32 column lines, feed and cut`() {
        val expected = escInit +
            ascii("TolbaPrint market order 12: 4") + lf +
            ascii("items Total: 25.00 EGP") + lf +
            feed + cut
        assertArrayEquals(expected, ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, autoCut = true))
    }

    @Test
    fun `the same receipt on an 80 mm roll keeps the wider line`() {
        val expected = escInit +
            ascii("TolbaPrint market order 12: 4 items Total: 25.00") + lf +
            ascii("EGP") + lf +
            feed + cut
        assertArrayEquals(expected, ThermalPrint.receipt(ThermalPrint.Roll.MM80, order, autoCut = true))
    }

    @Test
    fun `three copies are three complete receipts, not one with three feeds`() {
        val one = ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, autoCut = true)
        val three = ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, autoCut = true, copies = 3)
        assertEquals(one.size * 3, three.size)
        assertArrayEquals(one + one + one, three)
        // Each copy is its own job for the printer: its own init and its own cut.
        assertEquals(3, countOf(three, escInit))
        assertEquals(3, countOf(three, cut))
        assertEquals(3, countOf(three, feed))
    }

    @Test
    fun `a copy count below one is one receipt, never silence`() {
        val one = ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, autoCut = true, copies = 1)
        assertArrayEquals(one, ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, autoCut = true, copies = 0))
        assertArrayEquals(one, ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, autoCut = true, copies = -3))
    }

    @Test
    fun `no cut means no cut bytes in any copy`() {
        val plain = ThermalPrint.receipt(ThermalPrint.Roll.MM58, order, autoCut = false, copies = 2)
        assertEquals(0, countOf(plain, cut))
        assertEquals(2, countOf(plain, escInit))
        assertEquals(2, countOf(plain, feed))
    }
}
