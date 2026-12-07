package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.JobTrackingEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * 34.24 / 11.1: the RAW per-copy push in PrinterRepository tells copyPush which failures are uncertain.
 *
 * What the line does and does not do: copyPush always rethrows, so the copy loop stops at the first copy that
 * throws whether or not the predicate is passed. The predicate decides the per-copy label, UNCERTAIN versus
 * FAILED. Without it a RAW copy that stopped mid-body is labelled FAILED while the journal says Unknown, and
 * the per-copy screen reports that copy as failed to send.
 *
 * The first test is a PRESENCE GUARD OVER THE SOURCE TEXT, the same shape as PlanEvidenceReachTest. PrinterRepository
 * cannot run on the JVM, so it reads PrinterRepository.kt and asserts the copyPush wrapping sendRawBytes passes the
 * type predicate. It proves the line is there and nothing about behaviour. It goes red if the line is reverted or
 * deleted, and it will also go red if a refactor moves the sendRawBytes call away from its copyPush, or renames
 * either; that is by design, and the fix is to update the guard with the move, not to delete it. When a test can
 * drive the RAW loop against a device that drops the ack, that test replaces this one.
 * The second test runs the engine with that same predicate and shows what the label becomes and that later copies
 * are never started; it passes with or without the repository line, because it supplies the predicate itself.
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). Lands in the same commit as p6, which it depends on.
 */
class RawCopyPushGuardTest {
    @Test
    fun `the copyPush around sendRawBytes passes the uncertain-type predicate`() {
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt",
            "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").map(::File).firstOrNull { it.exists() }
        assertNotNull("guard must load PrinterRepository.kt from ${File(".").absolutePath}", f)
        val text = f!!.readText()
        var from = 0
        var wrapped = 0
        while (true) {
            val call = text.indexOf("PrinterNetworkTools.sendRawBytes(", from)
            if (call < 0) break
            val push = text.lastIndexOf("JobTrackingEngine.copyPush(", call)
            if (push >= 0 && call - push < 300) {
                wrapped++
                assertTrue(
                    "the copyPush around sendRawBytes must pass { it is PrintOutcomeUncertainException }",
                    text.substring(push, call).contains("it is PrintOutcomeUncertainException")
                )
            }
            from = call + 1
        }
        assertTrue("expected at least one copyPush around sendRawBytes", wrapped >= 1)
    }

    @Test
    fun `a RAW copy that stops mid-body is labelled uncertain and no later copy starts`() {
        val t = "raw-copies-" + UUID.randomUUID()
        val started = mutableListOf<Int>()
        try {
            repeat(10) { i ->
                JobTrackingEngine.copyPush(t, i + 1, 10, { it is PrintOutcomeUncertainException }) {
                    started += i + 1
                    if (i == 1) throw PrintOutcomeUncertainException("stopped after the first byte of copy 2")
                }
            }
            fail("the uncertain copy must end the loop")
        } catch (e: PrintOutcomeUncertainException) {
        }
        assertEquals(listOf(1, 2), started)
        val states = JobTrackingEngine.copyProgress(t)!!.states
        assertEquals(JobTrackingEngine.CopyState.HANDED_OFF, states[0])
        assertEquals(JobTrackingEngine.CopyState.UNCERTAIN, states[1])
        assertTrue(states.drop(2).all { it == JobTrackingEngine.CopyState.PENDING })
    }
}
