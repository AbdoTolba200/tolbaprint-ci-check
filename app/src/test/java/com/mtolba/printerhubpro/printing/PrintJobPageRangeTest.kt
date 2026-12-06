package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 8.52: a document's own page range, from the arguments the UI sends to the string the job
 * submits for that document.
 *
 * The Dart side can prove the screen sends `pageRange`; only this half can prove the host keeps it and
 * that the submit really carries it. Before this, submitPrintJob passed "All" for every document, so a
 * range set on one document was dropped at the printer with nothing to show for it.
 *
 * The chain is four steps, and each one is asserted here:
 *   1. the bridge reads `pageRange` out of the call's arguments;
 *   2. the session stores it and reports it in the state the UI gates its control on;
 *   3. the job's own range applies to a document that has none, and the document's own wins;
 *   4. the range the submit is given is [PrintJobArgs.rangeOf] of that document's effective options,
 *      which is "All" exactly when the document carries none.
 */
class PrintJobPageRangeTest {

    private fun document(name: String) = PrintJobSession.Document(
        uri = "content://documents/$name",
        displayName = name,
        mimeType = "application/pdf",
        sizeBytes = 10L,
        pageCount = 2,
        textOnly = false
    )

    private fun jobWithTwoDocuments() = PrintJobSession().apply {
        add(document("a.pdf"))
        add(document("b.pdf"))
    }

    @Suppress("UNCHECKED_CAST")
    private fun optionsOf(state: Map<String, Any?>, index: Int): Map<String, Any?> {
        val documents = state["documents"] as List<Map<String, Any?>>
        return documents[index]["options"] as Map<String, Any?>
    }

    @Test
    fun `the bridge reads a document's page range out of the arguments`() {
        val options = PrintJobArgs.documentOptions(mapOf("index" to 0, "pageRange" to "2,5"))
        assertEquals("2,5", options.pageRange)
    }

    @Test
    fun `a blank range is not a chosen range`() {
        val options = PrintJobArgs.documentOptions(mapOf("index" to 0, "pageRange" to "   "))
        assertNull(options.pageRange)
        // And a document with no range still submits the whole document.
        assertEquals("All", PrintJobArgs.rangeOf(PrintJobSession.DEFAULT_JOB_OPTIONS))
    }

    @Test
    fun `a document's own range is what its submit is given`() {
        val job = jobWithTwoDocuments()
        assertTrue(job.setDocumentOptions(0, DocOptions(pageRange = "1-2")))

        // The exact expression FlutterFrontendActivity.submitPrintJob hands to submitPrintPlan.
        assertEquals("1-2", PrintJobArgs.rangeOf(job.effectiveOptions(0)))
    }

    @Test
    fun `a document without a range still submits the whole document`() {
        val job = jobWithTwoDocuments()
        assertTrue(job.setDocumentOptions(0, DocOptions(pageRange = "1-2")))

        // The other document was never given a range, and it must not inherit its neighbour's.
        assertEquals("All", PrintJobArgs.rangeOf(job.effectiveOptions(1)))
    }

    @Test
    fun `the state carries the range the UI gates its control on`() {
        val job = jobWithTwoDocuments()
        assertTrue(job.setDocumentOptions(0, DocOptions(pageRange = "1-2")))
        val state = job.state()

        // The key is present on every document, with null meaning "the whole document": a host that
        // carries the field at all is a host whose control will not be dropped at submit.
        assertEquals("1-2", optionsOf(state, 0)["pageRange"])
        assertTrue(optionsOf(state, 1).containsKey("pageRange"))
        assertNull(optionsOf(state, 1)["pageRange"])
    }

    @Test
    fun `a job-wide range applies to a document without its own and the document's own wins`() {
        val job = jobWithTwoDocuments()
        job.setJobOptions(job.jobOptions().copy(pageRange = "3-4"))
        assertEquals("3-4", PrintJobArgs.rangeOf(job.effectiveOptions(0)))

        assertTrue(job.setDocumentOptions(0, DocOptions(pageRange = "1")))
        assertEquals("1", PrintJobArgs.rangeOf(job.effectiveOptions(0)))
        assertEquals("3-4", PrintJobArgs.rangeOf(job.effectiveOptions(1)))
    }

    @Test
    fun `a document's range reaches the submit arguments`() {
        val jobArguments: Map<String, Any?> = mapOf(
            "printerId" to "p1",
            "copies" to 1,
            "pageRange" to "All"
        )

        val overridden = PrintJobArgs.withDocumentOptions(jobArguments, DocOptions(pageRange = "1-2"))
        assertEquals("1-2", overridden[PrintJobArgs.PAGE_RANGE])

        // No override: the arguments are untouched, and the job's own range stays what it was.
        val untouched = PrintJobArgs.withDocumentOptions(jobArguments, null)
        assertEquals("All", untouched[PrintJobArgs.PAGE_RANGE])
    }
}
