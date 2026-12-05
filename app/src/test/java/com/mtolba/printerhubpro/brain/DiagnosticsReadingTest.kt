package com.mtolba.printerhubpro.brain

import com.mtolba.printerhubpro.brain.DiagnosticsReading.Fault
import com.mtolba.printerhubpro.brain.DiagnosticsReading.Finding
import com.mtolba.printerhubpro.brain.DiagnosticsReading.Source
import com.mtolba.printerhubpro.brain.DiagnosticsReading.Status
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsReadingTest {

    private fun f(
        status: Status = Status.HEALTHY,
        fault: Fault = Fault.NONE,
        source: Source = Source.LIVE,
    ) = Finding(status, fault, source)

    private fun headline(vararg findings: Finding) =
        DiagnosticsReading.read(findings.toList()).headline

    @Test
    fun nothingToReadSaysSo() {
        val r = DiagnosticsReading.read(emptyList())
        assertEquals("noTests", r.headline)
        assertEquals(0, r.total)
        assertFalse(r.stale)
        assertTrue(r.causes.isEmpty())
    }

    @Test
    fun everyCheckFineIsReady() {
        assertEquals("ready", headline(f(), f(), f()))
    }

    /** A reading built from the last discovery is about then, not now, and says so. */
    @Test
    fun resultsFromTheLastDiscoveryAreMarkedStale() {
        val stored = DiagnosticsReading.read(listOf(f(source = Source.STORED), f(source = Source.STORED)))
        assertEquals("ready", stored.headline)
        assertTrue(stored.stale)
        val mixed = DiagnosticsReading.read(listOf(f(source = Source.STORED), f()))
        assertFalse(mixed.stale)
    }

    /** The connection breaks in an order, and the earliest broken layer is the answer. */
    @Test
    fun theEarliestBrokenLayerWins() {
        assertEquals(
            "printerOffline",
            headline(
                f(Status.CRITICAL, Fault.PORT_CLOSED),
                f(Status.CRITICAL, Fault.PRINTER_OFFLINE),
            )
        )
        assertEquals(
            "networkUnreachable",
            headline(
                f(Status.CRITICAL, Fault.AUTH_FAILURE),
                f(Status.CRITICAL, Fault.NETWORK_UNREACHABLE),
            )
        )
        assertEquals(
            "portClosed",
            headline(
                f(Status.CRITICAL, Fault.PROTOCOL_UNSUPPORTED),
                f(Status.CRITICAL, Fault.PORT_CLOSED),
            )
        )
        assertEquals(
            "protocolUnsupported",
            headline(
                f(Status.CRITICAL, Fault.AUTH_FAILURE),
                f(Status.CRITICAL, Fault.PROTOCOL_UNSUPPORTED),
            )
        )
        assertEquals("authFailure", headline(f(Status.CRITICAL, Fault.AUTH_FAILURE)))
    }

    @Test
    fun aPrinterErrorAndAnUnreportedStatusKeepTheirOwnAnswer() {
        assertEquals("printerError", headline(f(Status.CRITICAL, Fault.PRINTER_ERROR)))
        assertEquals(
            "statusNotReported",
            headline(f(Status.CRITICAL, Fault.STATUS_NOT_REPORTED))
        )
    }

    /** A failure the app could not explain stays a failure: it is never rounded down. */
    @Test
    fun anUnexplainedFailureIsStillAFailure() {
        assertEquals("failedUnexplained", headline(f(Status.CRITICAL, Fault.NOT_DETERMINED)))
        assertEquals("failedUnexplained", headline(f(Status.CRITICAL, Fault.NONE)))
        assertEquals(
            "failedUnexplained",
            headline(f(), f(Status.CRITICAL, Fault.NOT_DETERMINED), f(Status.WARNING, Fault.NOT_DETERMINED))
        )
    }

    @Test
    fun warningsAloneAreTheirOwnAnswer() {
        assertEquals("warningOnly", headline(f(), f(Status.WARNING)))
        // A warning next to an unknown reading is still a warning, not "nothing concluded".
        assertEquals("warningOnly", headline(f(Status.WARNING), f(Status.UNKNOWN)))
    }

    @Test
    fun allUnknownConcludesNothing() {
        assertEquals("nothingConcluded", headline(f(Status.UNKNOWN), f(Status.UNKNOWN)))
    }

    @Test
    fun theCountsSayHowMuchOfTheRunFailed() {
        val r = DiagnosticsReading.read(
            listOf(
                f(),
                f(Status.CRITICAL, Fault.NETWORK_UNREACHABLE),
                f(Status.CRITICAL, Fault.NETWORK_UNREACHABLE),
                f(Status.WARNING),
                f(Status.UNKNOWN),
            )
        )
        assertEquals(5, r.total)
        assertEquals(2, r.failed)
        assertEquals(1, r.warned)
        assertEquals(1, r.unknown)
        assertEquals("networkUnreachable", r.headline)
    }

    /** `none` is not a cause. The rest come most common first, and a tie reads the same way twice. */
    @Test
    fun causesAreCountedAndOrdered() {
        val r = DiagnosticsReading.read(
            listOf(
                f(Status.CRITICAL, Fault.AUTH_FAILURE),
                f(Status.CRITICAL, Fault.PORT_CLOSED),
                f(Status.CRITICAL, Fault.PORT_CLOSED),
                f(),
            )
        )
        assertEquals(listOf("port_closed", "auth_failure"), r.causes.map { it.fault })
        assertEquals(listOf(2, 1), r.causes.map { it.count })
        val tie = DiagnosticsReading.read(
            listOf(
                f(Status.CRITICAL, Fault.AUTH_FAILURE),
                f(Status.CRITICAL, Fault.PORT_CLOSED),
            )
        )
        // A tie follows the order the connection breaks, not the order the checks ran.
        assertEquals(listOf("port_closed", "auth_failure"), tie.causes.map { it.fault })
    }

    @Test
    fun causesAreCapped() {
        val r = DiagnosticsReading.read(
            Fault.values().filter { it != Fault.NONE }.map { f(Status.CRITICAL, it) }
        )
        assertTrue(r.causes.size <= DiagnosticsReading.MAX_CAUSES)
        assertTrue(r.causes.none { it.fault == "none" })
    }
}
