package com.mtolba.printerhubpro.network

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Row 44: thermal printing, one method per claim this file can actually hold in a JVM test.
 *
 * Row 44.4 - "a 58 mm receipt over Bluetooth, and a ZPL label over the network, on two real
 * devices" - is not claimed here, and this file used to pretend it was: Row44_4TwoRealDevicesNeed
 * Hardware called Assume.assumeTrue(..., false), so it always skipped and could never fail while
 * reading like the row's witness. A skipped test that reads like a witness is worse than no test,
 * because the row's evidence line then says "test" and nobody looks again.
 *
 * What can be witnessed without hardware is witnessed, where it lives:
 * - the bytes: zplLabel, eplLabel, receipt, wrap and preview, in the methods above;
 * - the network leg: native/printer_core/src/net.rs, thermal_wire_tests, which sends a built label
 *   over a real TCP connection to a listener in the test process and reads it back off the socket.
 *
 * What is left for hardware: the Bluetooth leg (PrinterNetworkTools.sendThermalBluetooth opens a
 * real RFCOMM socket to the paired printer) and the paper itself. Neither is claimed by any method
 * in this file, and no method here skips to imply otherwise.
 */
class Row44_ThermalPrintTest {
    @Test fun Row44_1LanguageIsDetectedFromTheCommandSetAndNeverGuessed() {
        assertEquals(ThermalPrint.Language.ZPL, ThermalPrint.detectLanguage("ZPL"))
        assertEquals(ThermalPrint.Language.EPL, ThermalPrint.detectLanguage("EPL2"))
        assertEquals(ThermalPrint.Language.ESC_POS, ThermalPrint.detectLanguage("ESC/POS"))
        assertNull(ThermalPrint.detectLanguage("PCL,PJL"))
        assertNull(ThermalPrint.detectLanguage(""))
    }

    @Test fun Row44_1ZplEscapesControlCharactersSoTextCannotInjectCommands() {
        val z = ThermalPrint.zplLabel(406, 203, 1, "a^XZ~b_c")!!
        assertTrue(z, z.contains("^FDa_5EXZ_7Eb_5Fc^FS"))
        assertTrue(z.startsWith("^XA") && z.trimEnd().endsWith("^XZ"))
    }

    @Test fun Row44_1BadZplAndEplInputIsRefused() {
        assertNull(ThermalPrint.zplLabel(0, 100, 1, "x"))
        assertNull(ThermalPrint.zplLabel(100, 100, 0, "x"))
        assertNull(ThermalPrint.eplLabel(1000, "x"))
    }

    @Test fun Row44_1EplEscapesQuotesAndDropsNonAscii() {
        val e = ThermalPrint.eplLabel(2, "say \"hi\" \u0639")!!
        assertTrue(e, e.contains("\"say \\\"hi\\\" ?\""))
        assertTrue(e.contains("P2"))
    }

    @Test fun Row44_2RollWidthsDecideTheLineLength() {
        assertEquals(32, ThermalPrint.Roll.MM58.columns)
        assertEquals(48, ThermalPrint.Roll.MM80.columns)
        val lines58 = ThermalPrint.wrap("word ".repeat(30), ThermalPrint.Roll.MM58.columns)
        assertTrue(lines58.all { it.length <= 32 })
        val lines80 = ThermalPrint.wrap("word ".repeat(30), ThermalPrint.Roll.MM80.columns)
        assertTrue(lines80.all { it.length <= 48 })
        assertTrue(lines80.size < lines58.size)
    }

    @Test fun Row44_2ALongWordIsSplitNotLost() {
        val lines = ThermalPrint.wrap("x".repeat(70), 32)
        assertEquals(70, lines.sumOf { it.length })
        assertTrue(lines.all { it.length <= 32 })
    }

    @Test fun Row44_3AutoCutIsAppendedOnlyWhenAsked() {
        val withCut = ThermalPrint.receipt(ThermalPrint.Roll.MM80, "Hi", true)
        val noCut = ThermalPrint.receipt(ThermalPrint.Roll.MM80, "Hi", false)
        assertArrayEquals(byteArrayOf(0x1D, 0x56, 0x42, 0x00), withCut.copyOfRange(withCut.size - 4, withCut.size))
        assertEquals(withCut.size - 4, noCut.size)
        assertArrayEquals(byteArrayOf(0x1B, 0x40), withCut.copyOfRange(0, 2))
    }

    @Test fun Row44_3LabelPreviewWarningTest() {
        val p = ThermalPrint.preview(ThermalPrint.Roll.MM58, "Shelf A3")
        assertEquals(ThermalPrint.PREVIEW_WARNING, p.warning)
        assertTrue(p.warning.contains("different"))
        assertEquals(384, p.widthDots)
    }
}

class Row44_2RawPassthroughTest {
    @Test fun Row44_2ZplAndEplFilesAreRecognisedAndOthersAreNot() {
        assertEquals(ThermalPrint.Language.ZPL, ThermalPrint.looksLikeRawThermal("^XA^FDx^FS^XZ".toByteArray()))
        assertEquals(ThermalPrint.Language.EPL, ThermalPrint.looksLikeRawThermal("N\nA10,10,0,2,1,1,N,\"x\"\nP1\n".toByteArray()))
        assertNull(ThermalPrint.looksLikeRawThermal("%PDF-1.7".toByteArray()))
        assertNull(ThermalPrint.looksLikeRawThermal(ByteArray(0)))
    }

    @Test fun Row44_2CommonLabelSizesAreListedWithDots() {
        val s = ThermalPrint.COMMON_LABEL_SIZES.first { it.name == "100x150 mm" }
        assertEquals(800, s.widthDots)
        assertEquals(1200, s.heightDots)
    }
}
