package com.mtolba.printerhubpro.intake

import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Rows 12.2-12.5: separate diagnostic tests, each with name, status, duration, result, failure
 * reason and timestamp, classified Healthy/Warning/Critical/Unknown.
 *
 * What is and is not tested here, said plainly so the screen cannot oversell it:
 *  - Tested live from this phone: reachability, ping (ICMP may be blocked, so a miss is Unknown),
 *    DNS, and TCP connect to the IPP, IPPS, RAW and LPD ports. A TCP connect proves a port accepts
 *    connections. It does not prove the protocol works, and the result text says so.
 *  - Read from what discovery stored, with source and time: identity, capability, supplies, trays.
 *    These are labelled "stored", never "queried now".
 *  - SNMP and PJL are NOT run here (they need protocol code owned by the network layer). They
 *    appear as Unknown with that reason. Unknown is never promoted to Critical.
 *
 * A refused connection is a Healthy proof of reachability (the host answered) and a Critical
 * port-closed for that port only when the user needs that port. Timeouts on every port cannot
 * separate "off", "wrong address" and "filtered"; the result says it cannot tell.
 */
enum class TestStatus(val code: String) { HEALTHY("healthy"), WARNING("warning"), CRITICAL("critical"), UNKNOWN("unknown") }

/** 12.5: causes that must never be mixed. */
enum class FaultKind(val code: String) {
    NONE("none"),
    PRINTER_OFFLINE("printer_offline"),
    NETWORK_UNREACHABLE("network_unreachable"),
    PORT_CLOSED("port_closed"),
    PROTOCOL_UNSUPPORTED("protocol_unsupported"),
    AUTH_FAILURE("auth_failure"),
    PRINTER_ERROR("printer_error"),
    STATUS_NOT_REPORTED("status_not_reported"),
    NOT_DETERMINED("not_determined"),
}

enum class TcpOutcome { OPEN, REFUSED, TIMEOUT, UNREACHABLE, ERROR }

fun interface TcpProber {
    fun connect(host: String, port: Int, timeoutMs: Int): TcpOutcome
}

class SocketTcpProber : TcpProber {
    override fun connect(host: String, port: Int, timeoutMs: Int): TcpOutcome = try {
        Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
        TcpOutcome.OPEN
    } catch (_: SocketTimeoutException) {
        TcpOutcome.TIMEOUT
    } catch (_: NoRouteToHostException) {
        TcpOutcome.UNREACHABLE
    } catch (e: ConnectException) {
        val m = e.message.orEmpty().lowercase()
        when {
            "refused" in m -> TcpOutcome.REFUSED
            "unreachable" in m || "no route" in m -> TcpOutcome.UNREACHABLE
            "timed out" in m -> TcpOutcome.TIMEOUT
            else -> TcpOutcome.ERROR
        }
    } catch (_: Exception) {
        TcpOutcome.ERROR
    }
}

data class PrinterTestInput(
    val host: String,
    val ippPort: Int = 631,
    val ippsPort: Int = 443,
    val rawPort: Int = 9100,
    val lpdPort: Int = 515,
    /** "stored" truth strings from the last discovery; blank when never read. */
    val identityKnown: Boolean,
    val capabilityTruth: String,
    val suppliesReported: Boolean,
    val traysReported: Boolean,
    /** When the stored values were read; 0 means the time was not recorded, and the UI says so. */
    val storedAtMs: Long,
)

data class PrinterTestResult(
    val id: String,
    val name: String,
    val status: TestStatus,
    val durationMs: Long,
    val result: String,
    val failureReason: String,
    val fault: FaultKind,
    val timestampMs: Long,
    /** "live" or "stored". The screen shows it so a stored value is never read as a fresh probe. */
    val source: String,
) {
    fun toMap(): Map<String, Any?> = mapOf(
        "id" to id, "name" to name, "status" to status.code, "durationMs" to durationMs,
        "result" to result, "failureReason" to failureReason, "fault" to fault.code,
        "timestampMs" to timestampMs, "source" to source,
    )
}

class PrinterTestRunner(
    private val tcp: TcpProber = SocketTcpProber(),
    private val reachable: (String, Int) -> Boolean? = { h, t ->
        try { InetAddress.getByName(h).isReachable(t) } catch (_: Exception) { null }
    },
    private val resolve: (String) -> Boolean? = { h ->
        try { InetAddress.getAllByName(h).isNotEmpty() } catch (_: UnknownHostException) { false } catch (_: Exception) { null }
    },
    private val clock: () -> Long = System::currentTimeMillis,
    private val timeoutMs: Int = 1500,
) {
    private fun <T> timed(block: () -> T): Pair<T, Long> {
        val t0 = clock()
        val v = block()
        return v to (clock() - t0)
    }

    private fun portTest(id: String, name: String, port: Int, host: String, needed: Boolean): PrinterTestResult {
        val (out, ms) = timed { tcp.connect(host, port, timeoutMs) }
        val at = clock()
        return when (out) {
            TcpOutcome.OPEN -> PrinterTestResult(id, name, TestStatus.HEALTHY, ms,
                "Port $port accepts connections. The protocol itself was not exercised.", "", FaultKind.NONE, at, "live")
            TcpOutcome.REFUSED -> PrinterTestResult(id, name,
                if (needed) TestStatus.WARNING else TestStatus.UNKNOWN, ms,
                "The printer answered and refused port $port.",
                "Port $port is closed. The printer is reachable, this service is not offered on it.",
                FaultKind.PORT_CLOSED, at, "live")
            TcpOutcome.TIMEOUT -> PrinterTestResult(id, name, TestStatus.UNKNOWN, ms,
                "No answer on port $port.",
                "No reply. A filter, a wrong address or a powered-off printer look the same from here.",
                FaultKind.NOT_DETERMINED, at, "live")
            TcpOutcome.UNREACHABLE -> PrinterTestResult(id, name, TestStatus.CRITICAL, ms,
                "No route to the printer's network.", "The phone has no route to this address.",
                FaultKind.NETWORK_UNREACHABLE, at, "live")
            TcpOutcome.ERROR -> PrinterTestResult(id, name, TestStatus.UNKNOWN, ms,
                "The check could not complete.", "Unexpected error while connecting.",
                FaultKind.NOT_DETERMINED, at, "live")
        }
    }

    fun run(input: PrinterTestInput): List<PrinterTestResult> {
        val host = input.host
        val out = mutableListOf<PrinterTestResult>()
        val ports = listOf(
            Triple("ipp", "IPP port", input.ippPort), Triple("ipps", "IPPS port", input.ippsPort),
            Triple("raw", "RAW port", input.rawPort), Triple("lpd", "LPD port", input.lpdPort),
        )
        val portResults = ports.map { (id, name, p) -> portTest(id, name, p, host, needed = false) }

        // Reachability: any TCP answer, accepted or refused, proves the host is up.
        val answered = portResults.any { it.fault == FaultKind.NONE || it.fault == FaultKind.PORT_CLOSED }
        val unreachable = portResults.any { it.fault == FaultKind.NETWORK_UNREACHABLE }
        val now = clock()
        out += when {
            answered -> PrinterTestResult("reachability", "Device reachability", TestStatus.HEALTHY, 0,
                "The printer answered at the network level.", "", FaultKind.NONE, now, "live")
            unreachable -> PrinterTestResult("reachability", "Device reachability", TestStatus.CRITICAL, 0,
                "No route to the printer.", "The phone cannot reach the printer's network.",
                FaultKind.NETWORK_UNREACHABLE, now, "live")
            else -> PrinterTestResult("reachability", "Device reachability", TestStatus.UNKNOWN, 0,
                "No answer from any checked port.",
                "Could be powered off, the wrong address or a filter. This test cannot tell which.",
                FaultKind.NOT_DETERMINED, now, "live")
        }

        val (ping, pingMs) = timed { reachable(host, timeoutMs) }
        out += if (ping == true)
            PrinterTestResult("ping", "Ping", TestStatus.HEALTHY, pingMs, "Echo reply received.", "", FaultKind.NONE, clock(), "live")
        else
            PrinterTestResult("ping", "Ping", TestStatus.UNKNOWN, pingMs, "No echo reply.",
                "Many printers and phones block ping, so a miss proves nothing.", FaultKind.NOT_DETERMINED, clock(), "live")

        val isLiteral = host.all { it.isDigit() || it == '.' || it == ':' } || host.contains(':')
        val (dns, dnsMs) = timed { if (isLiteral) null else resolve(host) }
        out += when {
            isLiteral -> PrinterTestResult("dns", "DNS", TestStatus.UNKNOWN, 0,
                "Not run: the address is an IP, there is no name to resolve.", "", FaultKind.NOT_DETERMINED, clock(), "live")
            dns == true -> PrinterTestResult("dns", "DNS", TestStatus.HEALTHY, dnsMs, "The name resolved.", "", FaultKind.NONE, clock(), "live")
            dns == false -> PrinterTestResult("dns", "DNS", TestStatus.CRITICAL, dnsMs, "The name did not resolve.",
                "No address for this name.", FaultKind.NETWORK_UNREACHABLE, clock(), "live")
            else -> PrinterTestResult("dns", "DNS", TestStatus.UNKNOWN, dnsMs, "The lookup could not finish.", "", FaultKind.NOT_DETERMINED, clock(), "live")
        }

        val open = portResults.filter { it.fault == FaultKind.NONE }.size
        out += PrinterTestResult("tcp_ports", "TCP ports", if (open > 0) TestStatus.HEALTHY else TestStatus.UNKNOWN,
            portResults.sumOf { it.durationMs },
            portResults.joinToString("; ") { "${it.name}: ${if (it.fault == FaultKind.NONE) "open" else if (it.fault == FaultKind.PORT_CLOSED) "closed" else "no answer"}" },
            if (open == 0) "No checked port accepted a connection." else "", if (open > 0) FaultKind.NONE else FaultKind.NOT_DETERMINED,
            clock(), "live")
        out += portResults

        for ((id, name) in listOf("snmp" to "SNMP", "pjl" to "PJL")) {
            out += PrinterTestResult(id, name, TestStatus.UNKNOWN, 0,
                "Not run from this screen.", "This check needs the network layer's $name client and was not run.",
                FaultKind.STATUS_NOT_REPORTED, clock(), "live")
        }

        val at = input.storedAtMs
        out += storedTest("identity", "Printer identity", input.identityKnown, at,
            "Identity was read at the last discovery.", "Identity has not been read for this printer.")
        val capKnown = input.capabilityTruth.isNotBlank() &&
            !input.capabilityTruth.equals("UNKNOWN", true) && !input.capabilityTruth.equals("NOT_REPORTED", true)
        out += storedTest("capability", "Capability query", capKnown, at,
            "Capabilities were confirmed at the last discovery.", "Capabilities are not confirmed.")
        out += storedTest("supplies", "Supplies query", input.suppliesReported, at,
            "Supplies were reported at the last check.", "The printer did not report supplies.")
        out += storedTest("trays", "Tray query", input.traysReported, at,
            "Trays were reported at the last check.", "The printer did not report trays.")
        return out
    }

    private fun storedTest(id: String, name: String, known: Boolean, at: Long, ok: String, miss: String) =
        if (known) PrinterTestResult(id, name, TestStatus.HEALTHY, 0, "$ok This is the stored value, not a fresh query.", "",
            FaultKind.NONE, at, "stored")
        else PrinterTestResult(id, name, TestStatus.UNKNOWN, 0, miss, "Not reported, which is not the same as a fault.",
            FaultKind.STATUS_NOT_REPORTED, at, "stored")
}
