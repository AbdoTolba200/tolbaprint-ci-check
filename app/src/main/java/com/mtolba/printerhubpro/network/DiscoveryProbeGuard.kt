package com.mtolba.printerhubpro.network

enum class ProbeKind { IPP_GET_PRINTER_ATTRIBUTES, SNMP_READ, HTTP_READ, TLS_CERT_READ, PJL_READ }

/** What the probe wants to send. [method] is the HTTP method for HTTP_READ. */
class ProbeRequest(val kind: ProbeKind, val payload: ByteArray = ByteArray(0), val method: String? = null)

sealed class ProbeVerdict {
    object Allowed : ProbeVerdict()
    data class Refused(val code: String) : ProbeVerdict()
}

/**
 * Spec 51.4 (rows 51.18, 51.19): during discovery verification only reads are allowed, and nothing may
 * carry a document or a print command, or change the device's state. This is a pure allow-list over the
 * bytes a probe is about to send. Anything it cannot recognise as a read is refused; it never guesses.
 */
object DiscoveryProbeGuard {
    const val MAX_PAYLOAD_BYTES = 2048
    private const val IPP_GET_PRINTER_ATTRIBUTES = 0x000B

    private val HTTP_READ_METHODS = setOf("GET", "HEAD")
    private val UEL = byteArrayOf(0x1B, 0x25, 0x2D, 0x31, 0x32, 0x33, 0x34, 0x35, 0x58) // ESC%-12345X
    private val PJL_ALLOWED = listOf(
        Regex("""@PJL INFO (ID|STATUS|CONFIG|MEMORY|PAGECOUNT|FILESYS)"""),
        Regex("""@PJL INQUIRE [A-Z0-9_]+"""),
        Regex("""@PJL DINQUIRE [A-Z0-9_]+""")
    )

    fun check(request: ProbeRequest): ProbeVerdict {
        if (request.payload.size > MAX_PAYLOAD_BYTES) return ProbeVerdict.Refused("PAYLOAD_TOO_LARGE")
        return when (request.kind) {
            ProbeKind.TLS_CERT_READ ->
                if (request.payload.isEmpty()) ProbeVerdict.Allowed else ProbeVerdict.Refused("TLS_PAYLOAD_NOT_ALLOWED")
            ProbeKind.HTTP_READ -> {
                val m = request.method?.uppercase()
                when {
                    m == null || m !in HTTP_READ_METHODS -> ProbeVerdict.Refused("HTTP_METHOD_NOT_READ")
                    request.payload.isNotEmpty() -> ProbeVerdict.Refused("HTTP_BODY_NOT_ALLOWED")
                    else -> ProbeVerdict.Allowed
                }
            }
            ProbeKind.IPP_GET_PRINTER_ATTRIBUTES -> checkIpp(request.payload)
            ProbeKind.SNMP_READ -> checkSnmp(request.payload)
            ProbeKind.PJL_READ -> checkPjl(request.payload)
        }
    }

    /** IPP header is version(2) + operation-id(2). Only Get-Printer-Attributes is a read of printer properties. */
    private fun checkIpp(p: ByteArray): ProbeVerdict {
        if (p.size < 8) return ProbeVerdict.Refused("IPP_TOO_SHORT")
        val op = ((p[2].toInt() and 0xFF) shl 8) or (p[3].toInt() and 0xFF)
        if (op != IPP_GET_PRINTER_ATTRIBUTES) return ProbeVerdict.Refused("IPP_OPERATION_NOT_READ")
        // The request ends with the end-of-attributes tag (0x03). A document would follow it.
        if ((p[p.size - 1].toInt() and 0xFF) != 0x03) return ProbeVerdict.Refused("IPP_TRAILING_DATA")
        return ProbeVerdict.Allowed
    }

    /** SNMPv1/v2c: SEQUENCE { INTEGER version, OCTET STRING community, PDU }. Only Get, GetNext and GetBulk. v3 is refused here. */
    private fun checkSnmp(p: ByteArray): ProbeVerdict {
        var i = 0
        fun readLen(): Int? {
            if (i >= p.size) return null
            val b = p[i++].toInt() and 0xFF
            if (b < 0x80) return b
            val n = b and 0x7F
            if (n == 0 || n > 2 || i + n > p.size) return null
            var len = 0
            repeat(n) { len = (len shl 8) or (p[i++].toInt() and 0xFF) }
            return len
        }
        if (p.isEmpty() || (p[i++].toInt() and 0xFF) != 0x30) return ProbeVerdict.Refused("SNMP_NOT_SEQUENCE")
        readLen() ?: return ProbeVerdict.Refused("SNMP_BAD_LENGTH")
        if (i >= p.size || (p[i++].toInt() and 0xFF) != 0x02) return ProbeVerdict.Refused("SNMP_NO_VERSION")
        val vLen = readLen() ?: return ProbeVerdict.Refused("SNMP_BAD_LENGTH")
        if (vLen != 1 || i >= p.size) return ProbeVerdict.Refused("SNMP_BAD_VERSION")
        val version = p[i++].toInt() and 0xFF
        if (version != 0 && version != 1) return ProbeVerdict.Refused("SNMP_VERSION_NOT_INSPECTABLE")
        if (i >= p.size || (p[i++].toInt() and 0xFF) != 0x04) return ProbeVerdict.Refused("SNMP_NO_COMMUNITY")
        val cLen = readLen() ?: return ProbeVerdict.Refused("SNMP_BAD_LENGTH")
        i += cLen
        if (i >= p.size) return ProbeVerdict.Refused("SNMP_NO_PDU")
        return when (p[i].toInt() and 0xFF) {
            0xA0, 0xA1, 0xA5 -> ProbeVerdict.Allowed
            0xA3 -> ProbeVerdict.Refused("SNMP_SET_REFUSED")
            else -> ProbeVerdict.Refused("SNMP_PDU_NOT_READ")
        }
    }

    /** Only UEL and the read-only INFO/INQUIRE commands, as printable ASCII lines. */
    private fun checkPjl(p: ByteArray): ProbeVerdict {
        if (p.isEmpty()) return ProbeVerdict.Refused("PJL_EMPTY")
        var start = 0
        while (p.size - start >= UEL.size && UEL.indices.all { p[start + it] == UEL[it] }) start += UEL.size
        var end = p.size
        while (end - start >= UEL.size && UEL.indices.all { p[end - UEL.size + it] == UEL[it] }) end -= UEL.size
        val rest = p.copyOfRange(start, end)
        if (rest.any { b -> val v = b.toInt() and 0xFF; !(v == 0x0A || v == 0x0D || v in 0x20..0x7E) }) {
            return ProbeVerdict.Refused("PJL_NON_TEXT_BYTES")
        }
        val lines = String(rest, Charsets.US_ASCII).split('\r', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ProbeVerdict.Refused("PJL_NO_COMMAND")
        for (line in lines) {
            if (PJL_ALLOWED.none { it.matches(line) }) return ProbeVerdict.Refused("PJL_COMMAND_NOT_READ")
        }
        return ProbeVerdict.Allowed
    }
}

sealed class ProbeOutcome<out T> {
    data class Ok<T>(val value: T) : ProbeOutcome<T>()
    data class Failed(val code: String, val retryable: Boolean) : ProbeOutcome<Nothing>()
}

data class ProbeRecord(
    val deviceKey: String,
    val kind: ProbeKind,
    val attempt: Int,
    val result: String,
    val durationMs: Long
)

/**
 * Spec 51.4 (row 51.20): every verification has a short timeout and a ceiling on attempts, and its result and
 * duration are recorded. The attempt itself runs inside [run]'s block, which must honour the timeout it is given.
 */
class ProbeRunner(
    private val nowMs: () -> Long,
    private val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS
) {
    val records = mutableListOf<ProbeRecord>()

    fun <T> run(
        deviceKey: String,
        request: ProbeRequest,
        timeoutMs: Int,
        block: (timeoutMs: Int) -> ProbeOutcome<T>
    ): ProbeOutcome<T> {
        val refusal = DiscoveryProbeGuard.check(request)
        if (refusal is ProbeVerdict.Refused) {
            records += ProbeRecord(deviceKey, request.kind, 0, "REFUSED_${refusal.code}", 0)
            return ProbeOutcome.Failed("REFUSED_${refusal.code}", retryable = false)
        }
        val timeout = timeoutMs.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        var last: ProbeOutcome<T> = ProbeOutcome.Failed("NOT_RUN", false)
        for (attempt in 1..maxAttempts.coerceAtLeast(1)) {
            val started = nowMs()
            val outcome = block(timeout)
            val took = nowMs() - started
            records += ProbeRecord(
                deviceKey, request.kind, attempt,
                when (outcome) { is ProbeOutcome.Ok -> "OK"; is ProbeOutcome.Failed -> outcome.code },
                took
            )
            last = outcome
            if (outcome is ProbeOutcome.Ok || (outcome is ProbeOutcome.Failed && !outcome.retryable)) break
        }
        return last
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS = 2
        const val MIN_TIMEOUT_MS = 300
        const val MAX_TIMEOUT_MS = 1500
    }
}
