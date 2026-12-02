package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The transport preview the confirm screen reads. Expected values are written by hand. The property
 * test at the bottom pins the preview to the fallback rule itself, so a sequence it shows is always
 * one the submit loop would actually walk.
 */
class TransportPreviewTest {

    private val ippRawLpd = listOf(PrinterProtocol.IPP, PrinterProtocol.RAW, PrinterProtocol.LPD)

    @Test
    fun `https ipp never shows a plaintext protocol after it`() {
        val preview = TransportPreviewPolicy.build(PrinterProtocol.AUTO, ippRawLpd, ippEndpointEncrypted = true)
        assertEquals(listOf(PrinterProtocol.IPP), preview.sequence)
        assertEquals(PrinterProtocol.IPP, preview.resolved)
        assertEquals(true, preview.transportEncrypted)
        assertFalse(preview.fallbackAllowed)
    }

    @Test
    fun `unknown ipp endpoint is unknown encryption and no plaintext fallback`() {
        val preview = TransportPreviewPolicy.build(PrinterProtocol.AUTO, ippRawLpd, ippEndpointEncrypted = null)
        assertEquals(listOf(PrinterProtocol.IPP), preview.sequence)
        assertNull(preview.transportEncrypted)
        assertFalse(preview.fallbackAllowed)
    }

    @Test
    fun `plain http ipp is unencrypted and may fall back to raw and lpd`() {
        val preview = TransportPreviewPolicy.build(PrinterProtocol.AUTO, ippRawLpd, ippEndpointEncrypted = false)
        assertEquals(ippRawLpd, preview.sequence)
        assertEquals(false, preview.transportEncrypted)
        assertTrue(preview.fallbackAllowed)
    }

    @Test
    fun `raw first then ipp stops before a plaintext protocol that follows ipp over https`() {
        val preview = TransportPreviewPolicy.build(
            PrinterProtocol.RAW,
            listOf(PrinterProtocol.RAW, PrinterProtocol.IPP, PrinterProtocol.LPD),
            ippEndpointEncrypted = true
        )
        assertEquals(listOf(PrinterProtocol.RAW, PrinterProtocol.IPP), preview.sequence)
        assertEquals(PrinterProtocol.RAW, preview.resolved)
        assertEquals(false, preview.transportEncrypted)
        assertEquals(PrinterProtocol.RAW, preview.requested)
        assertTrue(preview.fallbackAllowed)
    }

    @Test
    fun `raw only is plaintext with no fallback`() {
        val preview = TransportPreviewPolicy.build(PrinterProtocol.AUTO, listOf(PrinterProtocol.RAW), ippEndpointEncrypted = null)
        assertEquals(PrinterProtocol.RAW, preview.resolved)
        assertEquals(false, preview.transportEncrypted)
        assertFalse(preview.fallbackAllowed)
    }

    @Test
    fun `no protocol known is unknown and never raw`() {
        val preview = TransportPreviewPolicy.build(PrinterProtocol.AUTO, emptyList(), ippEndpointEncrypted = null)
        assertEquals(PrinterProtocol.AUTO, preview.resolved)
        assertNull(preview.transportEncrypted)
        assertTrue(preview.sequence.isEmpty())
        assertFalse(preview.fallbackAllowed)
    }

    @Test
    fun `every step the preview shows is a step the fallback rule permits`() {
        val sequences = listOf(
            ippRawLpd,
            listOf(PrinterProtocol.RAW, PrinterProtocol.IPP, PrinterProtocol.LPD),
            listOf(PrinterProtocol.LPD, PrinterProtocol.IPP, PrinterProtocol.RAW),
            listOf(PrinterProtocol.IPP, PrinterProtocol.LPD),
            listOf(PrinterProtocol.RAW, PrinterProtocol.LPD)
        )
        for (raw in sequences) {
            for (encrypted in listOf(true, false, null)) {
                val shown = TransportPreviewPolicy.build(PrinterProtocol.AUTO, raw, encrypted).sequence
                for (i in 1 until shown.size) {
                    val failedWasEncrypted = shown[i - 1] == PrinterProtocol.IPP && (encrypted ?: true)
                    assertTrue(
                        "preview shows ${shown[i]} after ${shown[i - 1]} (ippEncrypted=$encrypted) but the rule forbids it",
                        TransportFallbackPolicy.mayFallback(
                            failedWasEncrypted,
                            shown[i],
                            java.net.ConnectException("refused")
                        )
                    )
                }
            }
        }
    }
}
