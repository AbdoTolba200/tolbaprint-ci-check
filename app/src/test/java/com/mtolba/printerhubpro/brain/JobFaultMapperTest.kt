package com.mtolba.printerhubpro.brain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JobFaultMapperTest {
    private fun code(vararg messages: String?) = JobFaultMapper.of(messages.toList())

    @Test fun englishMessages() {
        assertEquals(FaultCode.PAPER_JAMMED, code("Media-jam on tray 1"))
        assertEquals(FaultCode.PAPER_JAMMED, code("Paper jam. Clear the jam and try again."))
        assertEquals(FaultCode.PAPER_EMPTY, code("Media empty: load paper"))
        assertEquals(FaultCode.PAPER_EMPTY, code("Out of paper"))
        assertEquals(FaultCode.TONER_LOW, code("Toner low"))
        assertEquals(FaultCode.TONER_EMPTY, code("Replace toner cartridge"))
        assertEquals(FaultCode.TRAY_MISMATCH, code("Wrong paper size for tray 2"))
        assertEquals(FaultCode.PRINTER_OFFLINE, code("Printer is unreachable"))
        assertEquals(FaultCode.PRINTER_OFFLINE, code("Connection timed out after 30000 ms"))
        assertEquals(FaultCode.SLOW_RESPONSE, code("Printer is busy"))
    }

    @Test fun arabicMessages() {
        assertEquals(FaultCode.PAPER_JAMMED, code("ورق محشور في الدرج"))
        assertEquals(FaultCode.PAPER_JAMMED, code("انحشار ورق"))
        assertEquals(FaultCode.PAPER_EMPTY, code("نفد الورق، حط ورق"))
        assertEquals(FaultCode.TONER_EMPTY, code("الحبر خلص، غير الحبر"))
        assertEquals(FaultCode.TONER_LOW, code("الحبر منخفض"))
        assertEquals(FaultCode.TRAY_MISMATCH, code("مقاس الورق غير مطابق"))
        assertEquals(FaultCode.PRINTER_OFFLINE, code("تعذر الاتصال بالطابعة"))
        assertEquals(FaultCode.SLOW_RESPONSE, code("الطابعة مشغول"))
    }

    @Test fun aJamIsNotReadAsAnEmptyTray() {
        assertEquals(FaultCode.PAPER_JAMMED, code("Paper jam in tray 1, paper tray empty sensor"))
    }

    @Test fun unrecognizedTextAnswersNothing() {
        assertNull(code("Print completed"))
        assertNull(code("unknown error"))
        assertNull(code(""))
        assertNull(code("   "))
        assertNull(code(null))
        assertNull(JobFaultMapper.of(emptyList()))
        assertNull(code("الطباعة اكتملت"))
    }

    @Test fun theJobsOwnMessageIsReadBeforeItsLog() {
        assertEquals(FaultCode.PRINTER_OFFLINE, code("Printer offline", "earlier: paper jam cleared"))
        assertEquals(FaultCode.PAPER_JAMMED, code("", "media-jam"))
        assertEquals(FaultCode.PAPER_JAMMED, code(null, "media-jam"))
    }

    @Test fun onlyTheCodeLeavesTheMapper() {
        // A message is never echoed back: the mapper answers with an enum and nothing else.
        val code = JobFaultMapper.of(listOf("jam at 2026-12-01 10:00 for file salary.pdf"))
        assertEquals(FaultCode.PAPER_JAMMED, code)
        assertEquals("PAPER_JAMMED", code?.name)
    }
}
