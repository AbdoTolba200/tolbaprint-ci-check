package com.mtolba.printerhubpro.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * §51.5: the record says whether a port accepted a connection or answered with meaningful
 * data, and an open port is never turned into a working protocol.
 *
 * The details here are written out by hand, so the expected records are literals and not
 * values the code under test produced.
 */
class PortAnswerBookTest {

    @Test
    fun aPortThatIsNotOpenIsClosed() {
        assertEquals(PortAnswer.CLOSED, PortAnswerBook.record(9100, open = false, detail = "PJL OK").answer)
    }

    @Test
    fun anOpenPortWithNothingToSayAcceptedOnly() {
        assertEquals(PortAnswer.ACCEPTED_ONLY, PortAnswerBook.record(9100, open = true, detail = "").answer)
    }

    @Test
    fun whitespaceIsNotData() {
        assertEquals(PortAnswer.ACCEPTED_ONLY, PortAnswerBook.record(631, open = true, detail = "  \n\t ").answer)
    }

    @Test
    fun anAnsweredPortKeepsWhatItSaid() {
        val record = PortAnswerBook.record(631, open = true, detail = "IPP printer-attributes-supported")
        assertEquals(PortAnswer.MEANINGFUL_DATA, record.answer)
        assertEquals("IPP printer-attributes-supported", record.detail)
    }

    @Test
    fun aLongAnswerIsShortenedAndItsLineBreaksFlattened() {
        val record = PortAnswerBook.record(80, open = true, detail = "HTTP/1.1 200 OK\nServer: HP LaserJet 400 M401n\nContent-Type: text/html")
        assertEquals(PortAnswer.MEANINGFUL_DATA, record.answer)
        assertFalse(record.detail.contains("\n"))
        assertTrue(record.detail.length <= 48)
    }

    @Test
    fun theBookIsOrderedByThePortsTheSpecNames() {
        val book = PortAnswerBook.book(listOf(8080, 80, 9100, 631), mapOf(80 to "HTTP title", 8080 to "custom"))
        assertEquals(listOf(9100, 631, 80, 8080), book.map { it.port })
    }

    @Test
    fun aUdpAnswerIsRecordedEvenWithoutAnOpenTcpPort() {
        // §51.5: 427 answers over UDP, so the TCP scan never lists it. Its answer still
        // belongs in the book, and it reads as an answer, not as an open TCP port.
        val book = PortAnswerBook.book(
            openPorts = listOf(9100),
            answers = mapOf(9100 to "PJL HP LaserJet", 427 to "SLPv2 UDP service reply")
        )
        val summary = PortAnswerBook.summary(book)
        assertTrue(summary.contains("427 answered (SLPv2 UDP service reply)"))
        assertEquals(listOf(9100, 427), book.map { it.port })
    }

    @Test
    fun anOpenPortWithNoAnswerIsNotShownAsAProtocol() {
        val book = PortAnswerBook.book(listOf(9100, 631), mapOf(631 to "IPP"))
        val summary = PortAnswerBook.summary(book)
        assertTrue(summary.contains("9100 open, no answer"))
        assertTrue(summary.contains("631 answered (IPP)"))
        assertFalse(summary.contains("9100 answered"))
    }
}
