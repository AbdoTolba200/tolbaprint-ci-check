package com.mtolba.printerhubpro.acceptance

import com.mtolba.printerhubpro.intake.FaultKind
import com.mtolba.printerhubpro.intake.PrinterTestInput
import com.mtolba.printerhubpro.intake.PrinterTestRunner
import com.mtolba.printerhubpro.intake.TcpOutcome
import com.mtolba.printerhubpro.intake.TcpProber
import com.mtolba.printerhubpro.intake.TestStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Rows 12.2-12.5 against PrinterTestRunner with a fake TCP prober, so no socket is opened.
 * 12.2: the 14 listed tests are present. 12.3: each carries the six fields. 12.4: the four
 * classes exist, and Unknown is never Critical when nothing answered. 12.5: the faults are kept apart.
 *
 * NOT covered, so every row stays PARTIAL: SNMP and PJL are never run (the runner says so and
 * reports Unknown), PRINTER_OFFLINE, PROTOCOL_UNSUPPORTED, AUTH_FAILURE and PRINTER_ERROR are never
 * produced by anything in the runner, 12.4's "practical suggestions" live in the activity's
 * diagnosticsSnapshot (private, not unit-testable without the Activity), 12.1 is a screen.
 * Status: written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 */
class Row12_DiagnosticsTest {
    private var t = 1000L
    private fun runner(outcome: (Int) -> TcpOutcome, ping: Boolean? = false) = PrinterTestRunner(
        tcp = TcpProber { _, port, _ -> outcome(port) },
        reachable = { _, _ -> ping },
        resolve = { true },
        clock = { t += 5; t },
        timeoutMs = 10
    )
    private val input = PrinterTestInput(
        host = "192.168.1.10", identityKnown = true, capabilityTruth = "CONFIRMED",
        suppliesReported = false, traysReported = false, storedAtMs = 500L
    )

    @Test fun `12-2 every listed test is present`() {
        val ids = runner({ TcpOutcome.OPEN }).run(input).map { it.id }.toSet()
        val listed = setOf("reachability", "ping", "dns", "tcp_ports", "ipp", "ipps", "snmp", "pjl",
            "raw", "lpd", "identity", "capability", "supplies", "trays")
        assertEquals(listed, ids)
    }

    @Test fun `12-3 each test shows name status duration result failure reason and timestamp`() {
        runner({ TcpOutcome.OPEN }).run(input).forEach { r ->
            val m = r.toMap()
            listOf("name", "status", "durationMs", "result", "failureReason", "timestampMs").forEach { k ->
                assertTrue("${r.id} lacks $k", m.containsKey(k))
            }
            assertTrue("${r.id} name blank", r.name.isNotBlank())
            assertTrue("${r.id} result blank", r.result.isNotBlank())
        }
    }

    @Test fun `12-4 unknown is not critical when nothing answered`() {
        val all = runner({ TcpOutcome.TIMEOUT }).run(input)
        assertFalse(all.any { it.status == TestStatus.CRITICAL })
        assertEquals(TestStatus.UNKNOWN, all.first { it.id == "reachability" }.status)
        assertEquals(TestStatus.UNKNOWN, all.first { it.id == "snmp" }.status)
    }

    @Test fun `12-4 healthy and critical are both reachable classes`() {
        assertEquals(TestStatus.HEALTHY, runner({ TcpOutcome.OPEN }).run(input).first { it.id == "ipp" }.status)
        assertEquals(TestStatus.CRITICAL, runner({ TcpOutcome.UNREACHABLE }).run(input).first { it.id == "reachability" }.status)
    }

    @Test fun `12-5 closed port unreachable network and not reported are different faults`() {
        val refused = runner({ TcpOutcome.REFUSED }).run(input)
        val unreachable = runner({ TcpOutcome.UNREACHABLE }).run(input)
        val timeout = runner({ TcpOutcome.TIMEOUT }).run(input)
        assertEquals(FaultKind.PORT_CLOSED, refused.first { it.id == "ipp" }.fault)
        assertEquals(FaultKind.NETWORK_UNREACHABLE, unreachable.first { it.id == "ipp" }.fault)
        assertEquals(FaultKind.NOT_DETERMINED, timeout.first { it.id == "ipp" }.fault)
        assertEquals(FaultKind.STATUS_NOT_REPORTED, timeout.first { it.id == "supplies" }.fault)
        assertFalse("a timeout must not be called printer offline", timeout.any { it.fault == FaultKind.PRINTER_OFFLINE })
        assertFalse("a refused port must not be called unreachable", refused.any { it.fault == FaultKind.NETWORK_UNREACHABLE })
    }
}
