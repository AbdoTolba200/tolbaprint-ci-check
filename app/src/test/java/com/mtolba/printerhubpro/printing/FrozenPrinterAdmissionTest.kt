package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.flutter.BridgeErrors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 34.13: a stopped printer's queue refuses new sends, before enqueue, with a reason.
 * Mutations: make admitSend return null always and the refusal tests fail; delete the admitSend call from
 * runWithSubmissionGuardCore, or move it below printJobQueue.enqueue, and the order guard fails; drop the
 * hasConfirmedResend check and the resend guard fails.
 */
class FrozenPrinterAdmissionTest {
    private val scheduler = PrintQueueScheduler()

    @Test fun `a frozen printer refuses with its reason and an unfrozen one admits`() {
        val q = PrintJobQueue()
        assertNull("fixture guard: an unfrozen printer admits", scheduler.admitSend("p1", q.freezeReason("p1")))
        assertTrue(q.freezePrinter("p1", "did not answer"))
        val refusal = scheduler.admitSend("p1", q.freezeReason("p1"))
        assertNotNull(refusal)
        assertEquals("PRINTER_SENDS_FROZEN", refusal!!.code)
        assertTrue(refusal.textAr.contains("did not answer"))
        assertTrue(q.unfreezePrinter("p1"))
        assertNull(scheduler.admitSend("p1", q.freezeReason("p1")))
    }

    @Test fun `a blank reason is not a freeze and one printer's freeze does not stop another`() {
        val q = PrintJobQueue()
        q.freezePrinter("p1", "stopped")
        assertNull(scheduler.admitSend("p1", "  "))
        assertNull(scheduler.admitSend("p2", q.freezeReason("p2")))
    }

    @Test fun `the refusal carries the code the bridge and the screen already read`() {
        val refusal = scheduler.admitSend("p1", "stopped")!!
        val error = PrinterSendsFrozenRefused("p1", refusal)
        assertTrue(error.message!!.startsWith("PRINTER_SENDS_FROZEN: "))
        assertEquals("PRINTER_SENDS_FROZEN", BridgeErrors.codeOf(error))
    }

    private fun repoSource(): String {
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt",
            "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").map(::File).firstOrNull { it.exists() }
        assertNotNull("guard must load PrinterRepository.kt from ${File(".").absolutePath}", f)
        return f!!.readText()
    }

    @Test fun `the send entry asks before it enqueues`() {
        val text = repoSource()
        val fn = text.indexOf("private suspend fun <T> runWithSubmissionGuardCore(")
        assertTrue(fn >= 0)
        val admit = text.indexOf("QueueRuntime.scheduler.admitSend(", fn)
        val enqueue = text.indexOf("printJobQueue.enqueue(key, printerId)", fn)
        assertTrue("admitSend must be called in the send entry", admit > fn)
        assertTrue("enqueue must still be in the send entry", enqueue > fn)
        assertTrue("the refusal must come before the job enters the queue", admit < enqueue)
        val guard = text.indexOf("submissionGuard.run(key)", fn)
        assertTrue("and before the duplicate guard takes the key", admit < guard)
    }

    @Test fun `a confirmed resend is not refused at the entry`() {
        val text = repoSource()
        val fn = text.indexOf("private suspend fun <T> runWithSubmissionGuardCore(")
        val admit = text.indexOf("QueueRuntime.scheduler.admitSend(", fn)
        val window = text.substring(maxOf(fn, admit - 700), admit)
        assertTrue(window.contains("hasConfirmedResend(key)"))
    }
}
