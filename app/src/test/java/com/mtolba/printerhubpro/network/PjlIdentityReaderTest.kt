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
}
