package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions
import com.mtolba.printerhubpro.document.ResolvedOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 8.52: what the job bridge now puts on the wire.
 *
 * Three things had to be true for the multi-document path to print what the confirm screen shows: the
 * job-wide options the UI sends are the ones a document without an override resolves against, a
 * document's own override reaches that document's submit arguments and no other document's, and a new
 * first document starts a new job instead of inheriting the previous one's documents.
 */
class PrintJobBridgeWiringTest {

    private val jobArguments: Map<String, Any?> = mapOf(
        "printerId" to "p1",
        "copies" to 3,
        "colorMode" to "COLOR",
        "paperSize" to "A4",
        "duplexMode" to "DUPLEX_LONG",
        "pageRange" to "All"
    )

    private fun document(name: String) = PrintJobSession.Document(
        uri = "content://documents/$name",
        displayName = name,
        mimeType = "application/pdf",
        sizeBytes = 10L,
        pageCount = 2,
        textOnly = false
    )

    private fun copiesIn(arguments: Map<String, Any?>): Int =
        arguments[PrintJobArgs.COPIES] as? Int ?: -1

    @Suppress("UNCHECKED_CAST")
    private fun reportedCopies(state: Map<String, Any?>): Int {
        val documents = state["documents"] as? List<*> ?: return -1
        val first = documents.firstOrNull() as? Map<*, *> ?: return -1
        val options = first["options"] as? Map<*, *> ?: return -1
        return options["copies"] as? Int ?: -1
    }

    @Test
    fun `the job options from a call keep what the caller left out`() {
        val current = PrintJobSession.DEFAULT_JOB_OPTIONS
        val updated = PrintJobArgs.jobOptions(mapOf("copies" to 4), current)
        assertEquals(4, updated.copies)
        assertEquals(current.duplex, updated.duplex)
        assertEquals(current.colorMode, updated.colorMode)
        assertEquals(current.paperSize, updated.paperSize)
        assertEquals(current.pagesPerSheet, updated.pagesPerSheet)
    }

    @Test
    fun `a job option that is not a usable number keeps the job's own value`() {
        val current = ResolvedOptions(copies = 2, duplex = false, colorMode = "MONO", paperSize = "A5", pagesPerSheet = 1)
        val updated = PrintJobArgs.jobOptions(mapOf("copies" to 0, "colorMode" to "  "), current)
        assertEquals(2, updated.copies)
        assertEquals("MONO", updated.colorMode)
    }

    @Test
    fun `an override reaches its own document and leaves the job's arguments for the others`() {
        val overridden = PrintJobArgs.withDocumentOptions(jobArguments, DocOptions(copies = 5))

        // The document that overrode copies prints five, and keeps every other job value.
        assertEquals(5, copiesIn(overridden))
        assertEquals("COLOR", overridden[PrintJobArgs.COLOR_MODE])
        assertEquals("A4", overridden[PrintJobArgs.PAPER_SIZE])
        assertEquals("DUPLEX_LONG", overridden[PrintJobArgs.DUPLEX_MODE])

        // A document with no override is sent the job's arguments untouched: three copies, not five.
        val untouched = PrintJobArgs.withDocumentOptions(jobArguments, null)
        assertEquals(3, copiesIn(untouched))
        assertEquals(jobArguments, untouched)
    }

    @Test
    fun `a document that overrides colour does not touch the copy count`() {
        val merged = PrintJobArgs.withDocumentOptions(jobArguments, DocOptions(colorMode = "MONO"))
        assertEquals("MONO", merged[PrintJobArgs.COLOR_MODE])
        assertEquals(3, copiesIn(merged))
    }

    @Test
    fun `duplex off is simplex and duplex on keeps the job's own duplex mode`() {
        val off = PrintJobArgs.withDocumentOptions(jobArguments, DocOptions(duplex = false))
        assertEquals("SIMPLEX", off[PrintJobArgs.DUPLEX_MODE])

        val on = PrintJobArgs.withDocumentOptions(jobArguments, DocOptions(duplex = true))
        assertEquals("DUPLEX_LONG", on[PrintJobArgs.DUPLEX_MODE])

        // A job that is not duplexing still gets a real duplex mode, never a value the printer refuses.
        val simplexJob = jobArguments + (PrintJobArgs.DUPLEX_MODE to "SIMPLEX")
        val switchedOn = PrintJobArgs.withDocumentOptions(simplexJob, DocOptions(duplex = true))
        assertEquals("DUPLEX_LONG", switchedOn[PrintJobArgs.DUPLEX_MODE])
    }

    @Test
    fun `the job keeps the options the UI sent and reports them back`() {
        val job = PrintJobSession()
        job.add(document("a.pdf"))
        job.setJobOptions(PrintJobArgs.jobOptions(jobArguments, job.jobOptions()))

        assertEquals(3, job.jobOptions().copies)
        assertEquals(3, job.effectiveOptions(0).copies)
        // What the UI reads for a document it never touched is the number that will print.
        assertEquals(3, reportedCopies(job.state()))
    }

    @Test
    fun `an override is readable on its own document and absent on the others`() {
        val job = PrintJobSession()
        job.add(document("a.pdf"))
        job.add(document("b.pdf"))
        assertTrue(job.setDocumentOptions(1, DocOptions(copies = 5)))
        assertEquals(DocOptions(copies = 5), job.overridesOf(1))
        assertNull(job.overridesOf(0))
    }

    @Test
    fun `a new first document clears the job's documents and overrides but keeps the print settings`() {
        val job = PrintJobSession()
        job.add(document("a.pdf"))
        job.add(document("b.pdf"))
        job.setDocumentOptions(0, DocOptions(copies = 2))
        job.setJobOptions(
            ResolvedOptions(copies = 4, duplex = false, colorMode = "COLOR", paperSize = "A4", pagesPerSheet = 1)
        )

        job.clear()

        assertEquals(0, job.size())
        assertNull(job.overridesOf(0))
        // The settings the user chose are not a document: they survive, so the next job does not
        // quietly go back to one copy.
        assertEquals(4, job.jobOptions().copies)
        assertEquals(0, (job.state()["documents"] as List<*>).size)
    }
}
