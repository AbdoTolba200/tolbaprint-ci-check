package com.mtolba.printerhubpro.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A user who picks IPPS must get IPPS at the transport. The failure this pins:
 * the value used to be matched against PrinterProtocol, miss, and be stored as
 * AUTO, so the form looked right and the app never attempted TLS.
 */
class ManualProtocolChoiceTest {

    @Test
    fun ippsIsKeptAsIppOverTlsInsteadOfFallingBackToAuto() {
        val choice = ManualProtocolChoice.fromInput("IPPS")
        assertEquals("the protocol spoken is still IPP", "IPP", choice.defaultProtocol)
        assertEquals("the TLS fact is kept where the endpoint reads it", "IPPS", choice.endpointProtocolGuess)
        assertEquals(443, choice.endpointPort)
        assertNotEquals("AUTO is the bug this replaces", "AUTO", choice.defaultProtocol)
    }

    @Test
    fun theStoredChoiceReachesTheTransportAsHttps() {
        val choice = ManualProtocolChoice.fromInput("ipps")
        val printer = PrinterDevice(
            name = "TolbaSim-IPP",
            ip = "10.0.2.2",
            defaultProtocol = choice.defaultProtocol,
            endpointProtocolGuess = choice.endpointProtocolGuess,
            endpointPort = choice.endpointPort,
        )
        assertEquals("IPPS", printer.protocolGuessResolved())
        assertTrue(
            "an IPPS printer must resolve to a TLS endpoint, not plain http",
            printer.resolvedIppUrl().startsWith("https://"),
        )
        assertEquals("https://10.0.2.2/", printer.resolvedIppUrl())
        assertEquals(443, printer.endpointPortResolved())
    }

    @Test
    fun plainIppStaysPlainAndKeepsItsOwnDefault() {
        val choice = ManualProtocolChoice.fromInput("ipp")
        val printer = PrinterDevice(
            name = "p",
            ip = "10.0.2.2",
            defaultProtocol = choice.defaultProtocol,
            endpointProtocolGuess = choice.endpointProtocolGuess,
            endpointPort = choice.endpointPort,
        )
        assertEquals("IPP", printer.protocolGuessResolved())
        assertEquals("http://10.0.2.2:631/", printer.resolvedIppUrl())
    }

    @Test
    fun autoAndUnknownKeepTodaysBehaviour() {
        assertEquals("AUTO", ManualProtocolChoice.fromInput("AUTO").defaultProtocol)
        assertEquals("", ManualProtocolChoice.fromInput("AUTO").endpointProtocolGuess)
        assertEquals("AUTO", ManualProtocolChoice.fromInput("").defaultProtocol)
        assertEquals("AUTO", ManualProtocolChoice.fromInput("nonsense").defaultProtocol)
        assertEquals("RAW", ManualProtocolChoice.fromInput("raw").defaultProtocol)
        assertEquals("LPD", ManualProtocolChoice.fromInput("lpd").defaultProtocol)
    }

    @Test
    fun theFormAcceptsIppsAndHttps() {
        assertTrue(ManualProtocolChoice.accepted.contains("IPPS"))
        assertTrue(ManualProtocolChoice.accepted.contains("HTTPS"))
    }
}
