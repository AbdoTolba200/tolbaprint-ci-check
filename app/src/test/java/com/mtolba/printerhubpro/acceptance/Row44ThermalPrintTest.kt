package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.network.ThermalPrint
import com.mtolba.printerhubpro.network.ThermalPrint.Language
import com.mtolba.printerhubpro.network.ThermalPrint.Roll
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * Spec section 44 (rows 44.1 to 44.4) on ThermalPrint, which only builds bytes. Expected values
 * are the exact strings and bytes the code documents, worked out by hand from the source.
 * 44.4 needs two real devices and stays @Ignore.
 *
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row44ThermalPrintTest {

    // ---- 44.1: ZPL, EPL, ESC/POS and 58/80 mm rolls are named and distinguished ----
    @Test
    fun row44_1_languagesAreDetectedFromTheCommandSetClaimAndNeverGuessed() {
        assertEquals(Language.ZPL, ThermalPrint.detectLanguage("ZPL II"))
        assertEquals(Language.EPL, ThermalPrint.detectLanguage("EPL2"))
        assertEquals(Language.ESC_POS, ThermalPrint.detectLanguage("ESC/POS"))
        assertNull("an unknown command set stays unknown", ThermalPrint.detectLanguage("PCL"))
        assertNull(ThermalPrint.detectLanguage(""))
    }

    @Test
    fun row44_1_rolls58And80mmCarryTheirOwnWidthAndColumns() {
        assertEquals(58, Roll.MM58.widthMm); assertEquals(384, Roll.MM58.printableDots); assertEquals(32, Roll.MM58.columns)
        assertEquals(80, Roll.MM80.widthMm); assertEquals(576, Roll.MM80.printableDots); assertEquals(48, Roll.MM80.columns)
    }

    // ---- 44.2: raw passthrough, simple label editor with common sizes, receipt ----
    @Test
    fun row44_2_rawPassthroughRecognisesZplAndEplFilesAndNothingElse() {
        assertEquals(Language.ZPL, ThermalPrint.looksLikeRawThermal("^XA^FO20,20^FDx^FS^XZ".toByteArray()))
        assertEquals(Language.EPL, ThermalPrint.looksLikeRawThermal("N\nA20,20,0,3,1,1,N,\"x\"\nP1\n".toByteArray()))
        assertEquals(Language.EPL, ThermalPrint.looksLikeRawThermal("q609\nQ203,26\n".toByteArray()))
        assertNull("a PDF is not thermal", ThermalPrint.looksLikeRawThermal("%PDF-1.4".toByteArray()))
        assertNull(ThermalPrint.looksLikeRawThermal(ByteArray(0)))
    }

    @Test
    fun row44_2_zplLabelHasTheExactCommandSequenceAndRefusesBadSizes() {
        assertEquals(
            "^XA\n^CI28\n^PW400\n^LL240\n^FO20,20^A0N,40,40^FH_^FDHi^FS\n^PQ2\n^XZ\n",
            ThermalPrint.zplLabel(400, 240, 2, "Hi")
        )
        assertEquals("a caret in user text is escaped, not interpreted", "A_5Eb", ThermalPrint.zplEscape("A^b"))
        assertNull(ThermalPrint.zplLabel(0, 240, 1, "x"))
        assertNull(ThermalPrint.zplLabel(400, 240, 0, "x"))
        assertNull(ThermalPrint.zplLabel(400, 240, 1000, "x"))
    }

    @Test
    fun row44_2_eplLabelEscapesQuotesAndRefusesBadCopies() {
        assertEquals("\nN\nA20,20,0,3,1,1,N,\"a\\\"b\"\nP1\n", ThermalPrint.eplLabel(1, "a\"b"))
        assertNull(ThermalPrint.eplLabel(0, "x"))
    }

    @Test
    fun row44_2_commonLabelSizesConvertToDotsAt8PerMm() {
        val s = ThermalPrint.COMMON_LABEL_SIZES.first { it.name == "40x30 mm" }
        assertEquals(320, s.widthDots)
        assertEquals(240, s.heightDots)
        assertTrue(ThermalPrint.COMMON_LABEL_SIZES.size >= 5)
    }

    @Test
    fun row44_2_receiptIsInitTextFeedAndOptionallyCut() {
        val head = byteArrayOf(0x1B, 0x40) + "hello".toByteArray() + byteArrayOf(0x0A, 0x1B, 0x64, 0x03)
        assertArrayEquals(head, ThermalPrint.receipt(Roll.MM58, "hello", autoCut = false))
        assertArrayEquals(head + byteArrayOf(0x1D, 0x56, 0x42, 0x00), ThermalPrint.receipt(Roll.MM58, "hello", autoCut = true))
    }

    @Test
    fun row44_2_wrapSplitsOnSpacesAndBreaksOverlongWords() {
        assertEquals(listOf("aaaa bbbb"), ThermalPrint.wrap("aaaa bbbb", 9))
        assertEquals(listOf("aaaa", "bbbb"), ThermalPrint.wrap("aaaa bbbb", 8))
        assertEquals(listOf("abcd", "efgh", "ij"), ThermalPrint.wrap("abcdefghij", 4))
    }

    // ---- 44.3: automatic cut, approximate preview, warning that the preview is not the printer's font ----
    @Test
    fun row44_3_cutIsOnlyEmittedWhenAsked() {
        val withCut = ThermalPrint.receipt(Roll.MM80, "x", autoCut = true)
        val without = ThermalPrint.receipt(Roll.MM80, "x", autoCut = false)
        assertEquals(without.size + 4, withCut.size)
    }

    @Test
    fun row44_3_previewAlwaysCarriesTheNotTheSameFontWarning() {
        val p = ThermalPrint.preview(Roll.MM58, "hello world")
        assertEquals(ThermalPrint.PREVIEW_WARNING, p.warning)
        assertTrue(p.warning.isNotBlank())
        assertEquals(384, p.widthDots)
        assertEquals(listOf("hello world"), p.lines)
    }

    // ---- 44.4: real devices ----
    @Ignore("Needs two real devices: a 58 mm Bluetooth receipt printer and a networked ZPL label printer. Not run.")
    @Test
    fun row44_4_receiptOverBluetoothAndZplLabelOverNetworkOnRealDevices() {
        // The observation is paper from each printer; no code can assert it.
    }
}
