package com.mtolba.printerhubpro.network

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 51.6: the reply shapes real devices send to `@PJL INFO ID`, and the ones that must not be
 * read as a model. Every expected value below is a literal taken from the reply format, not
 * something the parser produces for itself.
 */
class PjlIdentityReaderTest {

    @Test
    fun aQuotedModelAfterTheEchoedQueryIsTheModel() {
        val reply = "\u001B%-12345X@PJL INFO ID\r\n\"HP LaserJet M404dn\"\r\n\u001B%-12345X"
        assertEquals("HP LaserJet M404dn", PjlIdentityReader.parseInfoId(reply))
    }

    @Test
    fun anUnquotedModelIsAccepted() {
        val reply = "@PJL INFO ID\r\nBrother HL-L2350DW\r\n"
        assertEquals("Brother HL-L2350DW", PjlIdentityReader.parseInfoId(reply))
    }

    @Test
    fun aModelWithoutAnEchoedQueryIsStillRead() {
        val reply = "\u001B%-12345X\r\nEPSON ET-2750 Series\r\n"
        assertEquals("EPSON ET-2750 Series", PjlIdentityReader.parseInfoId(reply))
    }

    @Test
    fun aBareEchoIsNotAModel() {
        assertEquals("", PjlIdentityReader.parseInfoId("@PJL INFO ID\r\n"))
        assertEquals("", PjlIdentityReader.parseInfoId("\u001B%-12345X@PJL INFO ID\r\n\u001B%-12345X"))
    }

    @Test
    fun anErrorReplyIsNotAModel() {
        assertEquals("", PjlIdentityReader.parseInfoId("@PJL INFO ID\r\n@PJL EOJ\r\n"))
    }

    @Test
    fun aStatusNumberIsNotAModel() {
        assertEquals("", PjlIdentityReader.parseInfoId("@PJL INFO ID\r\n12345\r\n"))
    }

    @Test
    fun anEmptyReplyIsNotAModel() {
        assertEquals("", PjlIdentityReader.parseInfoId(""))
        assertEquals("", PjlIdentityReader.parseInfoId("   \r\n\r\n"))
    }

    @Test
    fun aVeryLongReplyIsCutToAModelSizedString() {
        val long = "Canon iR-ADV C5535 " + "X".repeat(300)
        val parsed = PjlIdentityReader.parseInfoId("@PJL INFO ID\r\n$long\r\n")
        assertEquals(120, parsed.length)
        assertEquals("Canon iR-ADV C5535", parsed.take(18))
    }

    @Test
    fun aClosedPortIsNotAnError() {
        // Nothing listens on port 1 on a test host; the reader must return "" and not throw.
        assertEquals("", PjlIdentityReader.readInfoId("127.0.0.1", 1, 200))
    }
}
