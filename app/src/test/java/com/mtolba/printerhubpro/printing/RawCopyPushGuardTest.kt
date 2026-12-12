package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.core.JobTrackingEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
 *
 * 50.13: the guard used to accept a copyPush only within 300 characters of the send. The cancel flag's creation,
 * registration and closing now sit between the two, so that window reported zero wrapped call sites while the
 * wrapping was untouched - a pin on a shape that moved, failing on a behaviour that did not. It now matches the
 * enclosing block by brace depth, which is what "wrapped" always meant, and the third test is its negative
 * control: the same matcher must still report an unwrapped send, a wrapped send without the predicate, and a send
 * whose copyPush has already closed.
 */
class RawCopyPushGuardTest {

    /** One sendRawBytes call site, and what the text around it says about the copyPush it belongs to. */
    private data class Site(val insideCopyPush: Boolean, val passesUncertainPredicate: Boolean)

    @Test
    fun `the copyPush around sendRawBytes passes the uncertain-type predicate`() {
        val f = listOf("app/src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt",
            "src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").map(::File).firstOrNull { it.exists() }
        assertNotNull("guard must load PrinterRepository.kt from ${File(".").absolutePath}", f)
        val sites = rawSendSites(f!!.readText())

        assertTrue("expected at least one copyPush around sendRawBytes", sites.any { it.insideCopyPush })
        sites.filter { it.insideCopyPush }.forEach { site ->
            assertTrue(
                "the copyPush around sendRawBytes must pass { it is PrintOutcomeUncertainException }",
                site.passesUncertainPredicate
            )
        }
    }

    @Test
    fun `the matcher still catches a send that is not wrapped, and one wrapped without the predicate`() {
        // Not wrapped at all: the case the guard exists for.
        val bare = """
            fun f() {
                PrinterNetworkTools.sendRawBytes(printer.ip, port, bytes, payload)
            }
        """.trimIndent()
        val bareSite = rawSendSites(bare).single()
        assertFalse("a bare send must not count as wrapped", bareSite.insideCopyPush)

        // Wrapped, but the predicate is missing: the label would be FAILED for a copy that stopped mid-body.
        val unwrappedPredicate = """
            fun f() {
                JobTrackingEngine.copyPush(submissionId, 1, 2) {
                    PrinterNetworkTools.sendRawBytes(printer.ip, port, bytes, payload)
                }
            }
        """.trimIndent()
        val noPredicate = rawSendSites(unwrappedPredicate).single()
        assertTrue("the push does enclose this send", noPredicate.insideCopyPush)
        assertFalse("the predicate is missing, so this must fail the guard", noPredicate.passesUncertainPredicate)

        // A push that has already closed, with the send after it: proximity alone would have matched this.
        val closedPush = """
            fun f() {
                JobTrackingEngine.copyPush(submissionId, 1, 2, { it is PrintOutcomeUncertainException }) {
                    start()
                }
                PrinterNetworkTools.sendRawBytes(printer.ip, port, bytes, payload)
            }
        """.trimIndent()
        assertFalse(
            "a send after the push has closed is not wrapped by it",
            rawSendSites(closedPush).single().insideCopyPush
        )

        // And the case that started this: the wrapping is real, but the flag plumbing pushes the send far away.
        val farApart = """
            fun f() {
                JobTrackingEngine.copyPush(submissionId, 1, 2, { it is PrintOutcomeUncertainException }) {
                    ${"// a comment that stands in for the flag's creation, registration and closing\n                    ".repeat(8)}val cancelFlag = SendCancelFlag.create()
                    PrinterNetworkTools.sendRawBytes(printer.ip, port, bytes, payload, cancel = cancelFlag)
                }
            }
        """.trimIndent()
        val far = rawSendSites(farApart).single()
        assertTrue("the push still encloses this send, however far away it sits", far.insideCopyPush)
        assertTrue("and it still carries the predicate", far.passesUncertainPredicate)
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

    // ---- the matcher ----

    private fun rawSendSites(text: String): List<Site> {
        val sites = mutableListOf<Site>()
        var from = 0
        while (true) {
            val call = text.indexOf("PrinterNetworkTools.sendRawBytes(", from)
            if (call < 0) break
            val push = enclosingCopyPush(text, call)
            sites += if (push == null) {
                Site(insideCopyPush = false, passesUncertainPredicate = false)
            } else {
                Site(insideCopyPush = true, passesUncertainPredicate = predicateInArguments(text, push))
            }
            from = call + 1
        }
        return sites
    }

    /**
     * The index of the `JobTrackingEngine.copyPush(` whose lambda body holds [call], or null when no push encloses
     * it. Candidates are tried nearest first, and a candidate whose lambda has already closed before the call does
     * not count - which is the whole difference between "wrapped" and "near". The lambda is the block after the
     * argument list, not the `{ it is ... }` predicate inside it.
     */
    private fun enclosingCopyPush(text: String, call: Int): Int? {
        var search = call
        while (true) {
            val push = text.lastIndexOf("JobTrackingEngine.copyPush(", search)
            if (push < 0) return null
            val argsOpen = text.indexOf('(', push)
            val argsClose = if (argsOpen < 0) -1 else matching(text, argsOpen, '(', ')')
            if (argsClose > 0) {
                val lambdaOpen = text.indexOf('{', argsClose)
                if (lambdaOpen in 0 until call && matching(text, lambdaOpen, '{', '}') > call) return push
            }
            search = push - 1
        }
    }

    /** Whether the push's argument list carries the predicate. It sits in the arguments, never in the lambda. */
    private fun predicateInArguments(text: String, push: Int): Boolean {
        val argsOpen = text.indexOf('(', push)
        val argsClose = if (argsOpen < 0) -1 else matching(text, argsOpen, '(', ')')
        if (argsClose <= 0) return false
        return text.substring(push, argsClose).contains("it is PrintOutcomeUncertainException")
    }

    /**
     * The index of the bracket closing the one at [open], counting only this bracket pair and skipping string
     * literals and line comments, so a bracket inside a sentence does not end a block early. Returns -1 when it
     * never closes.
     */
    private fun matching(text: String, open: Int, openChar: Char, closeChar: Char): Int {
        var depth = 0
        var i = open
        while (i < text.length) {
            when {
                text.startsWith("//", i) -> i = text.indexOf('\n', i).let { if (it < 0) text.length else it }
                text.startsWith("\"\"\"", i) ->
                    i = text.indexOf("\"\"\"", i + 3).let { if (it < 0) text.length else it + 3 }
                text[i] == '"' -> {
                    var j = i + 1
                    while (j < text.length && text[j] != '"') {
                        if (text[j] == '\\') j++
                        j++
                    }
                    i = j + 1
                }
                text[i] == openChar -> { depth++; i++ }
                text[i] == closeChar -> { depth--; if (depth == 0) return i; i++ }
                else -> i++
            }
        }
        return -1
    }
}
