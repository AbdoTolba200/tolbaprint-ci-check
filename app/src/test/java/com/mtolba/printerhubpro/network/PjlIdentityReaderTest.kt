package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 51.6: what is left of this reader in Kotlin is the socket read, so that is what this test covers.
 * The reply shapes and the values they must produce moved with the parse into
 * native/printer_core/src/protocol_readers.rs, in a_pjl_reply_yields_the_model_it_names_and_nothing_else,
 * a_pjl_reply_that_names_no_model_stays_empty and a_very_long_pjl_reply_is_cut_to_a_model_sized_string.
 */
class PjlIdentityReaderTest {

    @Test
    fun aClosedPortIsNotAnError() {
        // Nothing listens on port 1 on a test host; the reader must return "" and not throw.
        assertEquals("", PjlIdentityReader.readInfoId("127.0.0.1", 1, 200))
    }

    @Test
    fun theProbeWritesOnlyTheUelAndOneInfoIdQuery() {
        // 51.6: the bytes on the wire are the whole safety claim of this reader - a probe that
        // writes anything else changes device state or sends document data. Assert the bytes.
        val bytes = PjlIdentityReader.requestBytes()
        val text = String(bytes, Charsets.US_ASCII)
        assertEquals("\u001B%-12345X@PJL INFO ID\r\n\u001B%-12345X", text)
        // exactly one PJL command, and it is the read-only query
        assertEquals(1, Regex("@PJL").findAll(text).count())
        org.junit.Assert.assertTrue(text.contains("@PJL INFO ID"))
        // nothing that changes state, writes a file or starts a job, by name
        for (forbidden in listOf(
            "SET ", "RESET", "FSAPPEND", "FSDOWNLOAD", "FSQUERY", "USTATUS",
            "RDYMSG", "OPMSG", "DINQUIRE", "EOJ", "JOB "
        )) {
            org.junit.Assert.assertFalse("the probe must not write $forbidden", text.contains(forbidden))
        }
        // a probe, not a payload
        org.junit.Assert.assertTrue("the request must stay a probe, was ${bytes.size} bytes", bytes.size <= 64)
    }
}
