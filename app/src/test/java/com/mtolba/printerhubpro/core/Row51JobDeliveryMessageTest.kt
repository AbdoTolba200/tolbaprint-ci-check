package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.flutter.FlutterUiBridgeMapper
import com.mtolba.printerhubpro.model.JobTransport
import com.mtolba.printerhubpro.model.PrintJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The line a finished send leaves on the job row, and the name of the line the screen words instead of it.
 *
 * What has to hold, case by case:
 *  1. an IPP acceptance carries the job-id both in the sentence and in the keyed values, so the worded line can name
 *     the job the printer took;
 *  2. a transport hand-off keeps its caveat. The sentence says delivery was confirmed over the carrier only and that
 *     the carrier gives no completion signal from the printer - the difference between "sent" and "printed" - and the
 *     keyed values name the carrier in a form that belongs to no language;
 *  3. an IPP acceptance with no job-id is a third claim with its own name, and it is not worded as either of the
 *     other two;
 *  4. a substituted scaling mode appends its own sentence, and the key is withheld rather than drawing a line that
 *     leaves the substitution out;
 *  5. the two wire names are the strings the Dart table words, and they reach the payload the mapper hands Dart.
 */
class Row51JobDeliveryMessageTest {

    /**
     * @param protocolUsed the protocol the row records. Each case passes the protocol its own sentence names, so the
     *   fixture cannot disagree with the line it carries - a row claiming LPD while its message words a different
     *   carrier is exactly the kind of inconsistency these keys exist to surface.
     */
    private fun job(protocolUsed: String = "LPD") = PrintJob(
        id = "job-1",
        printerId = "printer-1",
        printerName = "Office HP",
        printerIp = "10.0.0.5",
        documentName = "letter.pdf",
        protocolUsed = protocolUsed,
        status = "SUBMITTED",
        lifecycleState = "SUBMITTED"
    )

    @Test
    fun `an IPP acceptance carries the job id in the sentence and in the keyed values`() {
        val line = JobDeliveryMessage.compose(
            awaitingPrinterConfirmation = true,
            ippJobId = 42,
            ippAcceptedWithoutHandle = false,
            baseMessage = "Prepared file sent",
            protocolUsed = "IPP",
            transport = JobTransport.NETWORK,
            planSentence = ""
        )
        assertEquals(JobMessageKeys.ACCEPTED_OVER_IPP, line.messageKey)
        assertEquals("{\"jobId\":\"42\"}", line.messageParams)
        assertTrue("the sentence must name the job-id: ${line.message}", line.message.contains("job-id=42"))
        // The base word is not the sentence here: the printer's acceptance is what happened.
        assertFalse(line.message.contains("Prepared file sent"))
    }

    @Test
    fun `a transport hand-off keeps its caveat and names the carrier without a language`() {
        val line = JobDeliveryMessage.compose(
            awaitingPrinterConfirmation = false,
            ippJobId = 0,
            ippAcceptedWithoutHandle = false,
            baseMessage = "Prepared file sent",
            protocolUsed = "RAW",
            transport = JobTransport.NETWORK,
            planSentence = ""
        )
        assertEquals(JobMessageKeys.HANDED_TO_TRANSPORT, line.messageKey)
        assertEquals("{\"carrier\":\"RAW\"}", line.messageParams)
        // The caveat is the point of the line: without it the sentence reads as a printed job.
        assertTrue(
            "the completion caveat must survive: ${line.message}",
            line.message.contains("لا يوفر إشارة اكتمال من الطابعة")
        )
        assertTrue("the send path's own word is kept: ${line.message}", line.message.contains("Prepared file sent"))
        // A carrier value an English screen can print as it stands.
        assertFalse("the carrier value must not carry Arabic words", line.messageParams.contains("بروتوكول"))

        val cable = JobDeliveryMessage.compose(
            awaitingPrinterConfirmation = false,
            ippJobId = 0,
            ippAcceptedWithoutHandle = false,
            baseMessage = "Text sent",
            protocolUsed = "RAW",
            transport = JobTransport.USB,
            planSentence = ""
        )
        assertEquals("{\"carrier\":\"USB\"}", cable.messageParams)
        assertTrue("a USB send names the cable, not a protocol: ${cable.message}", cable.message.contains("USB"))
    }

    @Test
    fun `an IPP acceptance with no job id is its own line, keyed with no values`() {
        val line = JobDeliveryMessage.compose(
            awaitingPrinterConfirmation = false,
            ippJobId = 0,
            ippAcceptedWithoutHandle = true,
            baseMessage = "Prepared file sent",
            protocolUsed = "IPP",
            transport = JobTransport.NETWORK,
            planSentence = ""
        )
        assertEquals(JobMessageKeys.ACCEPTED_WITHOUT_HANDLE, line.messageKey)
        assertEquals("", line.messageParams)
        // The sentence stays the host's own: it is the evidence, and it is what a build without the word shows.
        assertTrue(
            "the sentence has to say completion cannot be verified: ${line.message}",
            line.message.contains("لا يمكن التحقق التلقائي من الاكتمال")
        )
        // And it is not one of the other two claims.
        assertFalse(line.message.contains("جارٍ التحقق من حالتها"))
        assertFalse(line.message.contains("لا يوفر إشارة اكتمال"))
    }

    @Test
    fun `the no-handle line reaches the row and is cleared by the next sentence`() {
        val line = JobDeliveryMessage.compose(
            awaitingPrinterConfirmation = false,
            ippJobId = 0,
            ippAcceptedWithoutHandle = true,
            baseMessage = "Text sent",
            protocolUsed = "IPP",
            transport = JobTransport.NETWORK,
            planSentence = ""
        )
        val row = JobTrackingEngine.apply(
            job(),
            JobTrackingEngine.markTransportDeliveredEstimate(
                "trace-1",
                message = line.message,
                messageKey = line.messageKey,
                messageParams = line.messageParams
            )
        )
        assertEquals(JobMessageKeys.ACCEPTED_WITHOUT_HANDLE, row.messageKey)
        assertEquals(line.message, row.message)

        val after = JobTrackingEngine.apply(
            row,
            JobTrackingEngine.markPrinting(
                "trace-1",
                progressPercent = 20,
                truthfulEstimate = false,
                message = "الطابعة مشغولة والمهمة قيد التنفيذ."
            )
        )
        assertEquals("", after.messageKey)
        assertEquals("", after.messageParams)
    }

    @Test
    fun `a substituted scaling mode withholds the key rather than dropping its sentence`() {
        val plan = "الطابعة لا تُبلغ عن ملاءمة الصفحة، فأُرسل تعبئة الصفحة بدلًا منها."
        val line = JobDeliveryMessage.compose(
            awaitingPrinterConfirmation = false,
            ippJobId = 0,
            ippAcceptedWithoutHandle = false,
            baseMessage = "Prepared file sent",
            protocolUsed = "RAW",
            transport = JobTransport.NETWORK,
            planSentence = plan
        )
        assertEquals("", line.messageKey)
        assertEquals("", line.messageParams)
        assertTrue("the substitution has to stay in the stored sentence: ${line.message}", line.message.endsWith(plan))
    }

    @Test
    fun `the keyed line reaches the payload the screen reads`() {
        val line = JobDeliveryMessage.compose(
            awaitingPrinterConfirmation = false,
            ippJobId = 0,
            ippAcceptedWithoutHandle = false,
            baseMessage = "File sent",
            protocolUsed = "LPD",
            transport = JobTransport.NETWORK,
            planSentence = ""
        )
        val row = JobTrackingEngine.apply(
            job(),
            JobTrackingEngine.markTransportDeliveredEstimate(
                "trace-1",
                message = line.message,
                messageKey = line.messageKey,
                messageParams = line.messageParams
            )
        )
        assertEquals(JobMessageKeys.HANDED_TO_TRANSPORT, row.messageKey)
        assertEquals(line.message, row.message)

        val payload = FlutterUiBridgeMapper.jobFullSummary(row)
        assertEquals(JobMessageKeys.HANDED_TO_TRANSPORT, payload["messageKey"])
        assertEquals("{\"carrier\":\"LPD\"}", payload["messageParams"])
        assertEquals(line.message, payload["explanation"])
    }

    @Test
    fun `the two wire names are the ones the screen words`() {
        assertEquals("job.acceptedOverIpp", JobMessageKeys.ACCEPTED_OVER_IPP)
        assertEquals("job.acceptedWithoutHandle", JobMessageKeys.ACCEPTED_WITHOUT_HANDLE)
        assertEquals("job.handedToTransport", JobMessageKeys.HANDED_TO_TRANSPORT)
    }
}
