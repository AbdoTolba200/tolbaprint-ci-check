package com.mtolba.printerhubpro.network

enum class ProbeKind { HTTP_READ, TLS_CERT_READ, PJL_READ }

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
 *
 * IPP and SNMP are not in this enum. Kotlin never builds either probe: both are built and written by the
 * engine, where native/printer_core/src/probe_guard.rs refuses everything but Get-Printer-Attributes and a
 * Get/GetNext/GetBulk PDU, with stricter rules than this class ever had. A Kotlin branch for them could only
 * be reached by sending engine-built bytes back across the bridge for a Kotlin decision about protocol
 * bytes, which the boundary ruling forbids. So the two kinds were dead code with a plausible story, and they
 * are deleted rather than kept as a mirror of the engine's vocabulary: a mirror with no sender is how a
 * reader concludes the app sends SNMP probes.
 */
object DiscoveryProbeGuard {
    const val MAX_PAYLOAD_BYTES = 2048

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
            ProbeKind.HTTP_READ -> checkHttp(request)
            ProbeKind.PJL_READ -> checkPjl(request.payload)
        }
    }

    /**
     * An HTTP read, judged from the bytes that would go out rather than from the caller's word.
     *
     * The engine's probe_guard reads the method out of the payload for exactly this reason: a caller
     * that passes "GET" and writes a POST is the mistake the list exists to catch, and a parameter
     * cannot catch it. The rules here are the engine's, at the strength the callers can give today:
     * the method must be written in the bytes, nothing may follow the blank line, and a Content-Length
     * that declares a body is refused whether or not the body is in the payload.
     *
     * The one hole left: a caller that sends no bytes at all can still only be judged on its parameter.
     * That is the discovery fetch today (PrinterNetworkTools.fetchWebIdentity builds its own request
     * inside the probe), and the file that would fix it is frozen until the print gate closes. The
     * empty-payload branch says so rather than pretending the check is complete.
     */
    private fun checkHttp(request: ProbeRequest): ProbeVerdict {
        val payload = request.payload
        val claimed = request.method?.uppercase()
        if (payload.isEmpty()) {
            return if (claimed != null && claimed in HTTP_READ_METHODS) {
                ProbeVerdict.Allowed
            } else {
                ProbeVerdict.Refused("HTTP_METHOD_NOT_READ")
            }
        }
        val text = String(payload, Charsets.ISO_8859_1)
        val method = text.trimStart().substringBefore(' ').uppercase()
        if (method.isEmpty() || method !in HTTP_READ_METHODS) {
            return ProbeVerdict.Refused("HTTP_METHOD_NOT_READ")
        }
        // A parameter that disagrees with the bytes is a caller lying to itself. The bytes win.
        if (claimed != null && claimed != method) {
            return ProbeVerdict.Refused("HTTP_METHOD_NOT_READ")
        }
        val blank = text.indexOf("\r\n\r\n")
        if (blank >= 0) {
            val head = text.substring(0, blank)
            val body = text.substring(blank + 4)
            if (body.isNotEmpty()) return ProbeVerdict.Refused("HTTP_BODY_NOT_ALLOWED")
            val declared = head.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.toIntOrNull()
            if (declared != null && declared != 0) {
                return ProbeVerdict.Refused("HTTP_BODY_NOT_ALLOWED")
            }
        }
        return ProbeVerdict.Allowed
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
 * duration are recorded. The bounds are ProbeBudget's (one attempt per stage, 300-2500 ms); this class does not
 * keep a second copy of them. The attempt itself runs inside [run]'s block, which must honour the timeout it is given.
 */
class ProbeRunner(
    private val nowMs: () -> Long,
    private val maxAttempts: Int = ProbeBudget.ATTEMPTS_PER_STAGE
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
        val timeout = ProbeBudget.clampTimeout(timeoutMs)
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
}
