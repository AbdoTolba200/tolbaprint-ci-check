package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.flutter.FlutterUiBridgeMapper
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The producer half of the message keys: a keyed sentence written by the tracking engine has to arrive on the job
 * row with its values, and the payload Dart reads has to carry it.
 *
 * What this pins, and why each case is here:
 *  1. the key and its values reach the row through [JobTrackingEngine.apply], and the host's sentence is unchanged
 *     beside them - the sentence is the evidence and the key is the line the screen words, so neither replaces the
 *     other;
 *  2. a later event that words its own message CLEARS the key. A key that outlived its sentence would draw the
 *     screen's line for a case the row is no longer in, which is the same class of lie as the sentence being in the
 *     wrong language;
 *  3. the four wire names are exactly the strings the Dart table words. A drifted name does not fail on a device -
 *     it falls back to the host's sentence - so a rename has to fail here instead.
 *
 * The sentences themselves are the repository's own literals at their producers; this test does not restate them,
 * because a copy of a sentence here would be a second producer that the first one can drift from.
 */
class Row51JobMessageKeysTest {

    private fun job() = PrintJob(
        id = "job-1",
        printerId = "printer-1",
        printerName = "Office HP",
        printerIp = "10.0.0.5",
        documentName = "letter.pdf",
        // IPP deliberately: every sentence in this file is one the IPP poll path writes, and the row's protocol is
        // part of the row it writes. A protocol the app never spoke would make the fixture disagree with the
        // message it carries.
        protocolUsed = PrinterProtocol.IPP.name,
        status = "PRINTING",
        lifecycleState = "PRINTING"
    )

    @Test
    fun `a keyed sentence reaches the row with its values and the sentence is kept`() {
        val sentence = "أفاد استعلام IPP أن الطابعة لم تعد تحتفظ بالمهمة (job-id=42)؛ اعتُبرت مكتملة."
        val row = JobTrackingEngine.apply(
            job(),
            JobTrackingEngine.markCompletedByInference(
                "trace-1",
                message = sentence,
                messageKey = JobMessageKeys.JOB_GONE_FROM_QUEUE,
                messageParams = "{\"jobId\":\"42\"}"
            )
        )
        assertEquals(JobMessageKeys.JOB_GONE_FROM_QUEUE, row.messageKey)
        assertEquals("{\"jobId\":\"42\"}", row.messageParams)
        assertEquals(sentence, row.message)

        // And on to the payload Dart actually reads: a key that stops at the row is the same as no key.
        val payload = FlutterUiBridgeMapper.jobFullSummary(row)
        assertEquals(JobMessageKeys.JOB_GONE_FROM_QUEUE, payload["messageKey"])
        assertEquals("{\"jobId\":\"42\"}", payload["messageParams"])
        assertEquals(sentence, payload["explanation"])
    }

    @Test
    fun `a later sentence with no key clears the key, so no key outlives its sentence`() {
        val keyed = JobTrackingEngine.apply(
            job(),
            JobTrackingEngine.markPrinting(
                "trace-1",
                progressPercent = 40,
                truthfulEstimate = false,
                message = "توقفت المتابعة الفعلية عبر IPP بعد فشل متكرر في الوصول للطابعة؛ تُعرض آخر حالة تم تأكيدها.",
                messageKey = JobMessageKeys.TRACKING_STOPPED
            )
        )
        assertEquals(JobMessageKeys.TRACKING_STOPPED, keyed.messageKey)

        val after = JobTrackingEngine.apply(
            keyed,
            JobTrackingEngine.markPrinting(
                "trace-1",
                progressPercent = 55,
                truthfulEstimate = false,
                message = "الطابعة مشغولة والمهمة قيد التنفيذ."
            )
        )
        assertEquals("", after.messageKey)
        assertEquals("", after.messageParams)
        assertEquals("الطابعة مشغولة والمهمة قيد التنفيذ.", after.message)
    }

    @Test
    fun `the wire names are the ones the screen words`() {
        // These strings are the contract with flutter_ui/lib/src/models/host_message_words.dart. Changing one is a
        // coordinated change with that table, not a tidy-up.
        assertEquals("job.jobGoneFromQueue", JobMessageKeys.JOB_GONE_FROM_QUEUE)
        assertEquals("job.trackingStopped", JobMessageKeys.TRACKING_STOPPED)
        assertEquals("job.completionUnconfirmed", JobMessageKeys.COMPLETION_UNCONFIRMED)
        assertEquals("job.pagesFiltered", JobMessageKeys.PAGES_FILTERED)
    }
}
