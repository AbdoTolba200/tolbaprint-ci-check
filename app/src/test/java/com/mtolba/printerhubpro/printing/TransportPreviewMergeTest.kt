package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The preview call and the setup payload must give one answer. Hand-written expectations. */
class TransportPreviewMergeTest {
    private fun raw(requested: PrinterProtocol, seq: List<PrinterProtocol>, ippEncrypted: Boolean?) =
        TransportPreviewPolicy.build(requested, seq, ippEncrypted)

    @Test
    fun ippsWhoseCertificateWouldNotBeCheckedIsNotReportedEncrypted() {
        val r = raw(PrinterProtocol.AUTO, listOf(PrinterProtocol.IPP), true)
        assertEquals(true, r.transportEncrypted) // the raw value only knows the endpoint is https
        val d = TransportDecisionPolicy.decide(r, false, true, certificateTrustable = false)
        val merged = TransportDecisionPolicy.merge(r, d)
        assertNull(merged.transportEncrypted)
        assertEquals(listOf(PrinterProtocol.IPP), merged.sequence)
    }

    @Test
    fun ippsWithACheckedCertificateIsEncrypted() {
        val r = raw(PrinterProtocol.AUTO, listOf(PrinterProtocol.IPP), true)
        val merged = TransportDecisionPolicy.merge(r, TransportDecisionPolicy.decide(r, false, true, true))
        assertEquals(true, merged.transportEncrypted)
        assertNull(merged.reason)
    }

    @Test
    fun reasonIsCarriedAndMatchesTheDecision() {
        val r = raw(PrinterProtocol.RAW, listOf(PrinterProtocol.RAW, PrinterProtocol.IPP), true)
        val d = TransportDecisionPolicy.decide(r, true, true, true)
        val merged = TransportDecisionPolicy.merge(r, d)
        assertEquals(TransportReason.USER_CHOSE, merged.reason)
        assertEquals(d!!.reason, merged.reason)
        assertEquals(false, merged.transportEncrypted)
    }

    @Test
    fun rawOnlyPrinterGetsOnlyOffered() {
        val r = raw(PrinterProtocol.AUTO, listOf(PrinterProtocol.RAW), null)
        val merged = TransportDecisionPolicy.merge(r, TransportDecisionPolicy.decide(r, false, false, null))
        assertEquals(TransportReason.ONLY_OFFERED, merged.reason)
        assertEquals(false, merged.transportEncrypted)
    }

    @Test
    fun noDecisionLeavesBothAbsent() {
        val r = raw(PrinterProtocol.AUTO, emptyList(), null)
        val merged = TransportDecisionPolicy.merge(r, TransportDecisionPolicy.decide(r, false, null, null))
        assertNull(merged.transportEncrypted)
        assertNull(merged.reason)
    }
}
