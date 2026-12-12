package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.printing.PrintJobSession.Outcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 8.48/8.51: a job prints its documents in order, stops at the first one that does not print, and
 * never claims pages that did not come out. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class PrintJobRunnerTest {

    private fun doc(name: String, pages: Int) = PrintJobSession.Document(
        uri = "content://documents/$name",
        displayName = name,
        mimeType = "application/pdf",
        sizeBytes = 1024L,
        pageCount = pages,
        textOnly = false
    )

    private fun job(vararg pages: Int): PrintJobSession {
        val session = PrintJobSession()
        pages.forEachIndexed { index, count -> session.add(doc("doc$index.pdf", count)) }
        return session
    }

    @Test
    fun `documents are sent in the order they are listed`() = runBlocking {
        val session = job(1, 1, 1)
        val sent = mutableListOf<String>()
        val summary = PrintJobRunner.run(session) { _, document ->
            sent += document.displayName
            Outcome.PRINTED to ""
        }
        assertEquals(listOf("doc0.pdf", "doc1.pdf", "doc2.pdf"), sent)
        assertEquals(3, summary.attempted)
        assertEquals(3, summary.printed)
        assertTrue(summary.complete)
        assertNull(summary.stoppedAtIndex)
        assertEquals(3, session.state()["printedDocuments"])
    }

    @Test
    fun `a failure stops the run, names the document and marks the rest not attempted`() = runBlocking {
        val session = job(2, 2, 2)
        val sent = mutableListOf<String>()
        val summary = PrintJobRunner.run(session) { index, document ->
            sent += document.displayName
            if (index == 1) throw IllegalStateException("paper jam in tray 1")
            Outcome.PRINTED to ""
        }
        assertEquals("nothing after the failure may be sent", listOf("doc0.pdf", "doc1.pdf"), sent)
        assertEquals(2, summary.attempted)
        assertEquals(1, summary.printed)
        assertEquals(1, summary.stoppedAtIndex)
        assertEquals("doc1.pdf", summary.stoppedAtFileName)
        assertTrue(summary.reason!!.contains("paper jam in tray 1"))
        // No prefix: the outcome is a field, and this sentence is what the message carried.
        assertFalse(summary.reason!!.startsWith("FAILED"))
        assertFalse(summary.complete)
        assertEquals(Outcome.PRINTED, session.outcomeOf(0))
        assertEquals(Outcome.FAILED, session.outcomeOf(1))
        assertEquals(Outcome.NOT_ATTEMPTED, session.outcomeOf(2))
    }

    @Test
    fun `a held document stops the job and is not counted as printed`() = runBlocking {
        val session = job(1, 1, 1)
        val summary = PrintJobRunner.run(session) { index, _ ->
            if (index == 1) Outcome.HELD to "hold-42" else Outcome.PRINTED to ""
        }
        assertEquals(1, summary.stoppedAtIndex)
        assertEquals(1, summary.printed)
        assertEquals(Outcome.HELD, session.outcomeOf(1))
        assertEquals(Outcome.NOT_ATTEMPTED, session.outcomeOf(2))
        assertEquals(1, session.state()["printedDocuments"])
    }

    @Test
    fun `the printed total equals the planned total only when every page went out`() = runBlocking {
        val session = job(2, 3)
        val planned = session.state()["plannedTotalPages"]

        PrintJobRunner.run(session) { _, _ -> Outcome.PRINTED to "" }
        val printedAll = session.state()
        assertEquals(5, printedAll["printedPages"])
        assertEquals(planned, printedAll["printedPages"])
        assertEquals(true, printedAll["totalsMatch"])

        PrintJobRunner.run(session) { index, _ ->
            if (index == 1) Outcome.UNCERTAIN to "no answer from the printer" else Outcome.PRINTED to ""
        }
        val partial = session.state()
        assertEquals(2, partial["printedPages"])
        assertEquals(false, partial["totalsMatch"])
    }

    @Test
    fun `an unknown page count never claims a matching total`() = runBlocking {
        val session = job(0, 2)
        PrintJobRunner.run(session) { _, _ -> Outcome.PRINTED to "" }
        val state = session.state()
        assertNull("the planned total is unknown, so no comparison may be made", state["totalsMatch"])
        assertEquals(2, state["printedPages"])
    }

    @Test
    fun `an empty job sends nothing`() = runBlocking {
        val session = PrintJobSession()
        var calls = 0
        val summary = PrintJobRunner.run(session) { _, _ ->
            calls++
            Outcome.PRINTED to ""
        }
        assertEquals(0, calls)
        assertEquals(0, summary.attempted)
        assertEquals(0, summary.printed)
    }

    @Test
    fun `a refusal the printer named keeps its code and keyword on the summary`() = runBlocking {
        val session = job(1, 1)
        val summary = PrintJobRunner.run(session) { index, _ ->
            if (index == 0) {
                throw PrinterRejectedJob(
                    "client-error-document-format-not-supported",
                    0x040A,
                    "IPP Print-Job failed: refused"
                )
            }
            Outcome.PRINTED to ""
        }
        // The confirm screen words this instead of printing the message as host prose.
        assertEquals(PrinterRejectedJob.CODE, summary.stoppedCode)
        assertEquals("client-error-document-format-not-supported", summary.stoppedKeyword)
        // The reason is the message itself, and the outcome is its own field: "FAILED: " in front of the
        // sentence was a machine's word glued to it, and the log reads the word from here.
        assertEquals("IPP Print-Job failed: refused", summary.reason)
        assertEquals(Outcome.FAILED, summary.stoppedOutcome)
        assertEquals(0, summary.stoppedAtIndex)
        assertEquals(0, summary.printed)
    }

    @Test
    fun `a failure that names no code leaves the summary code empty`() = runBlocking {
        val session = job(1, 1)
        val summary = PrintJobRunner.run(session) { _, _ -> throw IllegalStateException("socket closed") }
        assertEquals("", summary.stoppedCode)
        assertEquals("", summary.stoppedKeyword)
        assertEquals("socket closed", summary.reason)
        assertEquals(Outcome.FAILED, summary.stoppedOutcome)
    }
}
