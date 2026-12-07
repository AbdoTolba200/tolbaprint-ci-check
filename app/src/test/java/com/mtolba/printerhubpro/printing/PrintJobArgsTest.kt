package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Spec 8.48-8.52: the argument contract the job bridge methods read. A missing argument must not become
 * a value: an absent copies leaves the job's copies in place, and an absent index is an error, not 0.
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class PrintJobArgsTest {

    @Test
    fun `an index is read from the map and a missing or non numeric one is null`() {
        assertEquals(2, PrintJobArgs.index(mapOf("index" to 2)))
        assertEquals(3, PrintJobArgs.index(mapOf("fromIndex" to 3L), PrintJobArgs.FROM_INDEX))
        assertNull(PrintJobArgs.index(emptyMap<String, Any?>()))
        assertNull(PrintJobArgs.index(mapOf("index" to "two")))
        assertNull(PrintJobArgs.index(mapOf("index" to null)))
    }

    @Test
    fun `a document's own options keep only what was sent`() {
        val options = PrintJobArgs.documentOptions(
            mapOf(
                "copies" to 7,
                "duplex" to true,
                "colorMode" to "mono",
                "paperSize" to "A5",
                "pagesPerSheet" to 4
            )
        )
        assertEquals(DocOptions(copies = 7, duplex = true, colorMode = "mono", paperSize = "A5", pagesPerSheet = 4), options)
    }

    @Test
    fun `a partial override leaves the rest to the job`() {
        val options = PrintJobArgs.documentOptions(mapOf("copies" to 2))
        assertEquals(DocOptions(copies = 2), options)
        assertNull(options.duplex)
        assertNull(options.colorMode)
        assertNull(options.paperSize)
        assertNull(options.pagesPerSheet)
    }

    @Test
    fun `a blank string is not a chosen option`() {
        val options = PrintJobArgs.documentOptions(mapOf("colorMode" to "", "paperSize" to "  "))
        assertNull(options.colorMode)
        assertNull(options.paperSize)
    }

    @Test
    fun `the override reaches exactly one document through the job`() {
        val job = PrintJobSession()
        listOf("a.pdf", "b.pdf").forEach { name ->
            job.add(
                PrintJobSession.Document(
                    uri = "content://documents/$name",
                    displayName = name,
                    mimeType = "application/pdf",
                    sizeBytes = 10L,
                    pageCount = 2,
                    textOnly = false
                )
            )
        }
        val index = PrintJobArgs.index(mapOf("index" to 1))!!
        assertEquals(true, job.setDocumentOptions(index, PrintJobArgs.documentOptions(mapOf("copies" to 9))))
        assertEquals(9, job.effectiveOptions(1).copies)
        assertEquals(1, job.effectiveOptions(0).copies)
    }
}
