package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Row 50.13.a, the record half: the key a screen words has to reach the job payload, and a job written without
 * one has to read exactly as it did before the columns existed.
 *
 * This goes through the mapper rather than the entity, because the mapper is what Dart actually reads: a column
 * that exists and is never mapped is the same as no column, and a default that is not what we think would show up
 * here as an empty string where a host sentence belongs.
 */
class Row50_13aExplanationKeyReachesTheJobRowTest {

    private fun job(
        explanationKey: String = "",
        explanationParams: String = "",
        messageKey: String = "",
        messageParams: String = "",
        status: String = "canceled"
    ) = PrintJob(
        id = "job-1",
        printerId = "printer-1",
        printerName = "Office HP",
        printerIp = "10.0.0.5",
        documentName = "letter.pdf",
        protocolUsed = PrinterProtocol.RAW.name,
        createdAt = 1_765_000_000_000,
        status = status,
        lifecycleState = status,
        message = "أُلغيت المهمة أثناء الإرسال.",
        explanationKey = explanationKey,
        explanationParams = explanationParams,
        messageKey = messageKey,
        messageParams = messageParams
    )

    @Test
    fun `a keyed line reaches the payload with its values`() {
        val payload = FlutterUiBridgeMapper.jobFullSummary(
            job(explanationKey = "CANCELED_AFTER_DATA", explanationParams = "{\"bytes\":\"16384\"}")
        )
        assertEquals("CANCELED_AFTER_DATA", payload["explanationKey"])
        assertEquals("{\"bytes\":\"16384\"}", payload["explanationParams"])
        // The host sentence still travels beside it: the keyed line is what the screen words, the sentence is
        // what the record keeps, and neither replaces the other.
        assertEquals("أُلغيت المهمة أثناء الإرسال.", payload["explanation"])
    }

    @Test
    fun `a job written before the columns reads as no key, not as a blank key with values`() {
        val payload = FlutterUiBridgeMapper.jobFullSummary(job())
        assertEquals("", payload["explanationKey"])
        assertEquals("", payload["explanationParams"])
        assertEquals("أُلغيت المهمة أثناء الإرسال.", payload["explanation"])
    }

    @Test
    fun `a job message key reaches the payload beside the sentence it keys`() {
        val payload = FlutterUiBridgeMapper.jobFullSummary(
            job(messageKey = "IPP_REPORTING_STOPPED", messageParams = "{\"at\":\"12:04\"}")
        )
        assertEquals("IPP_REPORTING_STOPPED", payload["messageKey"])
        assertEquals("{\"at\":\"12:04\"}", payload["messageParams"])
        // The host sentence still travels: the key is what the screen words, the sentence is what the record
        // keeps, and neither replaces the other.
        assertEquals("أُلغيت المهمة أثناء الإرسال.", payload["explanation"])
    }

    @Test
    fun `a failed job still hands over its message key, though its explanation is empty`() {
        // A failed row carries no explanation on purpose - its message is a diagnostic dump, and the screen's
        // failure table is what words it - so the key has to travel on its own or the three message lines the
        // interface lane keys would be unreachable exactly where they matter.
        val payload = FlutterUiBridgeMapper.jobFullSummary(
            job(status = "failed", messageKey = "RANGE_FILTERED_LOCALLY")
        )
        assertEquals("RANGE_FILTERED_LOCALLY", payload["messageKey"])
        assertEquals("", payload["explanation"])
        assertEquals("أُلغيت المهمة أثناء الإرسال.", payload["failureReason"])
    }

    @Test
    fun `a job written before the message columns reads as no key, not as a blank key with values`() {
        val payload = FlutterUiBridgeMapper.jobFullSummary(job())
        assertEquals("", payload["messageKey"])
        assertEquals("", payload["messageParams"])
        assertEquals("أُلغيت المهمة أثناء الإرسال.", payload["explanation"])
    }
}
