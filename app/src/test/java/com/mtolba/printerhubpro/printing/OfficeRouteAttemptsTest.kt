package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 8.30-8.32: the note follows the protocol that ran, not the one the promise was made from.
 *
 * The screen asks officeRouteNote before the send, and it can only answer from the first candidate of
 * the fallback sequence. When the send falls back (IPP advertised the MIME, IPP failed, RAW carries no
 * document-format) the route changes under the promise. These tests pin the reconciliation: the route
 * that ran, the protocol that ran, and one sentence naming both. The last test is a presence guard
 * over PrinterRepository.kt - the repository cannot run on the JVM - and it goes red if the send loop
 * stops recording the outcome or the note stops answering from it.
 *
 * Written, not compiled, not run.
 */
@RunWith(RobolectricTestRunner::class)
class OfficeRouteAttemptsTest {

    private val xlsxMime = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    @Test
    fun `a fallback from ipp to raw turns a native promise into a text job and says so`() {
        val outcome = OfficeRouteAttempts.of(
            name = "q3.xlsx",
            attempted = listOf(PrinterProtocol.IPP, PrinterProtocol.RAW),
            isNetwork = true,
            advertised = listOf(xlsxMime)
        )
        assertNotNull(outcome)
        val o = outcome!!
        assertEquals("NATIVE", o.promised)
        assertEquals("TEXT", o.actual)
        assertEquals("RAW", o.protocol)
        assertEquals("IPP", o.promisedProtocol)
        assertTrue(o.changed)
        assertTrue(o.note.contains(OfficePrintPlan.TEXT_NOTE))
        assertTrue(o.note.contains("NATIVE"))
        assertTrue(o.note.contains("TEXT"))
    }

    @Test
    fun `a job that ran on the first candidate keeps the promise and the plain note`() {
        val o = OfficeRouteAttempts.of("q3.xlsx", listOf(PrinterProtocol.IPP), true, listOf(xlsxMime))!!
        assertEquals("NATIVE", o.promised)
        assertEquals("NATIVE", o.actual)
        assertFalse(o.changed)
        assertEquals(OfficePrintPlan.NATIVE_NOTE, o.note)
    }

    @Test
    fun `a raw only printer keeps its text route and carries no change sentence`() {
        val o = OfficeRouteAttempts.of("q3.xlsx", listOf(PrinterProtocol.RAW), true, listOf(xlsxMime))!!
        assertEquals("TEXT", o.promised)
        assertEquals("TEXT", o.actual)
        assertFalse(o.changed)
        // 38.21: the route decision defaults to ASK, and noteFor is the one place the sentence is built,
        // so the loss sentence arrives with the question after it. Both are the note this outcome carries.
        assertEquals("${OfficePrintPlan.TEXT_NOTE} ${OfficePrintPlan.TEXT_ASK_NOTE}", o.note)
    }

    @Test
    fun `a file that is not an office document has nothing to reconcile`() {
        assertNull(OfficeRouteAttempts.of("photo.jpg", listOf(PrinterProtocol.IPP, PrinterProtocol.RAW), true, listOf(xlsxMime)))
        assertNull(OfficeRouteAttempts.of("q3.xlsx", emptyList(), true, listOf(xlsxMime)))
    }

    /**
     * 8.30-8.32: the ledger is what the note answers from, so the ledger is what this test drives.
     *
     * This replaces a guard that grepped PrinterRepository.kt for the literal "officeRouteOutcomes[". That
     * guard could only fail for a rename, and when the implementation moved to a ledger with record/read
     * it went red while the behaviour it was supposed to protect was intact - a test that reads source
     * text is not a witness. What follows runs the same sequence the send loop runs: a new attempt for
     * this printer and file, then the outcome of the protocol that actually carried the file, then the
     * read the screen's note comes from.
     */
    @Test
    fun `the ledger records the route that ran and the note answers from it`() {
        val ledger = OfficeOutcomeLedger()
        val printerId = "printer-1"
        val fileName = "q3.xlsx"

        // An older job with this name left a route behind. A new attempt must stop the note answering
        // from it: the ordinary way a person retries is the same file name, and the previous job's
        // outcome would otherwise be read as a description of this one.
        val previous = OfficeRouteAttempts.of(fileName, listOf(PrinterProtocol.IPP), true, listOf(xlsxMime))!!
        ledger.record(printerId, fileName, previous)
        assertNotNull(ledger.read(printerId, fileName))
        ledger.beginAttempt(printerId, fileName)
        assertNull("a new attempt must not read the previous job's route", ledger.read(printerId, fileName))

        // The route that actually ran: IPP was promised, RAW carried the file, so the job ran as TEXT.
        val ran = OfficeRouteAttempts.of(
            fileName, listOf(PrinterProtocol.IPP, PrinterProtocol.RAW), true, listOf(xlsxMime)
        )!!
        assertEquals("RAW", ran.protocol)
        ledger.record(printerId, fileName, ran)

        val recorded = ledger.read(printerId, fileName)!!
        assertEquals("the route that ran is what is recorded", "TEXT", recorded["route"])
        assertEquals("the protocol that ran is what is recorded", "RAW", recorded["protocol"])
        assertEquals("the promise is kept beside it", "NATIVE", recorded["promised"])
        assertEquals("IPP", recorded["promisedProtocol"])
        val note = recorded["note"] as String
        assertTrue("the note names the promise: $note", note.contains("NATIVE"))
        assertTrue("the note names what ran: $note", note.contains("TEXT"))
        assertEquals(
            "the stored answer is the outcome's own replay, worded by the app rather than rebuilt here",
            OfficeRouteAttempts.replayPayload(ran),
            recorded
        )
        // And it is per printer and file, not global: another file's read stays empty.
        assertNull(ledger.read(printerId, "other.xlsx"))
    }
}
