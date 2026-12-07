package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.document.DocOptions
import com.mtolba.printerhubpro.document.ResolvedOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 8.48-8.52: a job over several documents keeps the user's order, applies a job-wide option to
 * every document, and lets one document override it. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class PrintJobSessionTest {

    private fun doc(name: String, pages: Int, textOnly: Boolean = false) = PrintJobSession.Document(
        uri = "content://documents/$name",
        displayName = name,
        mimeType = if (textOnly) "text/plain" else "application/pdf",
        sizeBytes = 1024L,
        pageCount = pages,
        textOnly = textOnly
    )

    @Suppress("UNCHECKED_CAST")
    private fun documents(session: PrintJobSession) =
        session.state()["documents"] as List<Map<String, Any?>>

    private fun names(session: PrintJobSession) = documents(session).map { it["fileName"] as String }

    private fun jobWide(copies: Int) = ResolvedOptions(
        copies = copies,
        duplex = false,
        colorMode = null,
        paperSize = null,
        pagesPerSheet = 1
    )

    @Test
    fun `documents keep the order they were added and a move reorders them`() {
        val session = PrintJobSession()
        listOf("a.pdf", "b.pdf", "c.pdf").forEachIndexed { i, name -> session.add(doc(name, i + 2)) }
        assertEquals(listOf("a.pdf", "b.pdf", "c.pdf"), names(session))

        assertTrue(session.move(2, 0))
        assertEquals(listOf("c.pdf", "a.pdf", "b.pdf"), names(session))
        assertEquals(3, session.state()["documentCount"])
        assertEquals(listOf(0, 1, 2), documents(session).map { it["index"] })
    }

    @Test
    fun `a job-wide option reaches every document and an override wins for its own`() {
        val session = PrintJobSession()
        listOf("a.pdf", "b.pdf", "c.pdf").forEach { session.add(doc(it, 2)) }
        session.setJobOptions(jobWide(copies = 3))
        (0..2).forEach { assertEquals(3, session.effectiveOptions(it).copies) }

        assertTrue(session.setDocumentOptions(1, DocOptions(copies = 7)))
        assertEquals(3, session.effectiveOptions(0).copies)
        assertEquals(7, session.effectiveOptions(1).copies)
        assertEquals(3, session.effectiveOptions(2).copies)
        @Suppress("UNCHECKED_CAST")
        val bOptions = documents(session)[1]["options"] as Map<String, Any?>
        assertEquals(7, bOptions["copies"])
    }

    @Test
    fun `an override follows its document when the order changes`() {
        val session = PrintJobSession()
        listOf("a.pdf", "b.pdf", "c.pdf").forEach { session.add(doc(it, 2)) }
        session.setJobOptions(jobWide(copies = 1))
        session.setDocumentOptions(1, DocOptions(copies = 7))

        assertTrue(session.move(1, 0))
        assertEquals(listOf("b.pdf", "a.pdf", "c.pdf"), names(session))
        assertEquals("the override must stay on b.pdf", 7, session.effectiveOptions(0).copies)
        assertEquals(1, session.effectiveOptions(1).copies)
        assertEquals(1, session.effectiveOptions(2).copies)
    }

    @Test
    fun `removing a document carries the overrides above it down and leaves none past the end`() {
        val session = PrintJobSession()
        listOf("a.pdf", "b.pdf", "c.pdf").forEach { session.add(doc(it, 2)) }
        session.setJobOptions(jobWide(copies = 1))
        session.setDocumentOptions(2, DocOptions(copies = 5))

        assertTrue(session.remove(0))
        assertEquals(listOf("b.pdf", "c.pdf"), names(session))
        assertEquals(5, session.effectiveOptions(1).copies)
        assertTrue("no override may point past the end", (session.state()["problems"] as List<*>).isEmpty())
        assertFalse(session.remove(2))
    }

    @Test
    fun `the state reports the planner's totals and warnings for the documents in order`() {
        val session = PrintJobSession()
        session.add(doc("two.pdf", 2))
        session.add(doc("three.txt", 3, textOnly = true))

        val state = session.state()
        val estimate = session.estimate()
        assertEquals(2, state["documentCount"])
        assertEquals(estimate.totalImpressions, state["totalPages"])
        assertEquals(estimate.totalSheets, state["totalSheets"])
        assertEquals(2, documents(session)[0]["pages"])
        assertEquals(true, documents(session)[1]["textOnly"])
        val codes = (state["warnings"] as List<*>).map { (it as Map<*, *>)["code"] }
        assertTrue("a text-only document must be named", codes.contains("TEXT_ONLY_DOCUMENTS"))
        assertTrue("a multi-document job must be named", codes.contains("MULTI_DOCUMENT_JOB"))
    }

    @Test
    fun `an unknown page count stays unknown instead of becoming zero`() {
        val session = PrintJobSession()
        session.add(doc("scan.pdf", 0))
        val state = session.state()
        assertEquals(0, documents(session)[0]["pages"])
        assertEquals(false, documents(session)[0]["pagesKnown"])
        assertNull("a job with an unknown count cannot promise a total", state["totalPages"])
        assertNull(state["totalSheets"])
    }

    @Test
    fun `an empty job says so and refuses an index that is not there`() {
        val session = PrintJobSession()
        val codes = (session.state()["warnings"] as List<*>).map { (it as Map<*, *>)["code"] }
        assertTrue(codes.contains("EMPTY_JOB"))
        assertFalse(session.setDocumentOptions(0, DocOptions(copies = 2)))
        assertFalse(session.move(0, 1))
    }
}
