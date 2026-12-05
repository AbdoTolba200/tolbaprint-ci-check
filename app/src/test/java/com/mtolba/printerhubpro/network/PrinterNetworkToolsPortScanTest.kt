package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.network.PrinterNetworkTools.PortAnswer
import com.mtolba.printerhubpro.network.PrinterNetworkTools.PortScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fold that turns per-port answers into a sweep, without a socket and without the engine.
 *
 * This is the defect in one place: an empty port list used to mean "nothing answered" and also
 * "we could not ask", and the two are different sentences. A pure fold is the only part of that
 * path a JVM test can hold, so it is the part that is tested here; the bridge calls themselves
 * are proved by CI and by a device.
 */
class PrinterNetworkToolsPortScanTest {
    @Test
    fun anEmptySweepThatAskedEveryPortIsEvidence() {
        val scan = PortScan.of(
            listOf(631 to PortAnswer.Closed, 9100 to PortAnswer.Closed, 515 to PortAnswer.Closed)
        )
        assertTrue(scan.open.isEmpty())
        assertFalse(scan.engineFailed)
        assertEquals(3, scan.asked)
    }

    @Test
    fun anEmptySweepThatCouldNotAskIsNotEvidence() {
        val scan = PortScan.of(
            listOf(631 to PortAnswer.EngineFailed("ENGINE_UNAVAILABLE"), 9100 to PortAnswer.Closed)
        )
        assertTrue(scan.open.isEmpty())
        assertTrue(scan.engineFailed)
        assertEquals("ENGINE_UNAVAILABLE", scan.firstFailure)
    }

    @Test
    fun anOpenPortStandsEvenWhenAnotherPortCouldNotBeAsked() {
        val scan = PortScan.of(
            listOf(631 to PortAnswer.Open, 9100 to PortAnswer.EngineFailed("boom"))
        )
        assertEquals(listOf(631), scan.open)
        assertTrue(scan.engineFailed)
    }

    @Test
    fun theFirstFailureIsTheOneReported() {
        val scan = PortScan.of(
            listOf(631 to PortAnswer.EngineFailed("first"), 9100 to PortAnswer.EngineFailed("second"))
        )
        assertEquals("first", scan.firstFailure)
        assertEquals(2, scan.engineFailures.size)
    }
}
