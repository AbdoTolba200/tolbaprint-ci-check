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
import java.io.File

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

    @Test
    fun `the send loop records the route that ran and the note answers from it`() {
        val repo = source("src/main/java/com/mtolba/printerhubpro/repo/PrinterRepository.kt").readText()
        assertTrue(repo.contains("OfficeRouteAttempts.of("))
        assertTrue("the outcome must be recorded", repo.contains("recordOfficeRouteOutcome("))
        assertTrue("the record must be kept per printer and file", repo.contains("officeRouteOutcomes["))
        assertTrue("only a changed route is worth recording", repo.contains("?.takeIf { it.changed }"))
        // Three candidate loops exist in this file, so "the last for (candidate ..." is the wrong anchor:
        // it lands on a loop that runs after the file send. Anchor on the file-send block instead, and
        // close it with the statement that ends that loop, so the guard fails if the recording moves out
        // of it in either direction.
        val files = repo.indexOf("files.forEach { file ->")
        val loop = repo.indexOf("for (candidate in protocols) {", files)
        val loopEnd = repo.indexOf("val finalProtocol = used", loop)
        val record = repo.indexOf("recordOfficeRouteOutcome(printer.id, file.displayName, outcome)")
        assertTrue(
            "the recording must sit inside the file-send candidate loop",
            files >= 0 && loop > files && loopEnd > loop && record > loop && record < loopEnd
        )
    }

    private fun source(relative: String): File {
        val file = listOf(File(relative), File("../$relative"), File("app/$relative"))
            .firstOrNull { it.isFile }
        assertTrue("guard must load $relative from ${File(".").absolutePath}", file != null)
        return file!!
    }
}
