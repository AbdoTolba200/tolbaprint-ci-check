package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket

/**
 * 51.6: the read-only half of the PJL identity check - `@PJL INFO ID` on the raw channel,
 * which reports the model and prints nothing.
 *
 * 51.19 forbids sending document data or any PJL command that changes device state, so this
 * writes the UEL escape and one query, reads a bounded reply, and closes. Nothing else is
 * ever written on this channel, and no bytes of a document are involved.
 *
 * Kept free of android.* so the socket read can be unit-tested on the JVM; what the reply
 * means is parsed in the engine (protocol_readers).
 */
object PjlIdentityReader {

    private const val UEL = "\u001B%-12345X"
    private const val QUERY = "@PJL INFO ID"
    private const val MAX_RESPONSE_BYTES = 4096

    /**
     * The model the device reported, or "" when the reply carries no model. What a reply means is a
     * decision (51.6), so the parse is the engine's: protocol_readers::pjl_model_from_reply. Blank
     * in, blank out without a round trip, the same identity rule the other bridged readers follow.
     */
    fun parseInfoId(response: String): String {
        if (response.isBlank()) return ""
        return RustNetBridge.pjlModelFromReply(response)
    }

    /**
     * Asks the device on [port] (9100 by default) for its model. Returns "" when the port is
     * closed, the device stays silent, or the reply carries no model - never throws, so a
     * probe of a device that does not speak PJL costs one timeout and nothing else.
     */
    /** The exact bytes [readInfoId] writes. Exposed so the probe guard checks what is really sent. */
    fun requestBytes(): ByteArray = (UEL + QUERY + "\r\n" + UEL).toByteArray(Charsets.US_ASCII)

    /**
     * 51.18-51.20: the same read, run through [DiscoveryProbeGuard] and recorded (result and duration)
     * in [runner]. A refused request is never sent. Returns "" when refused, silent or without a model.
     */
    fun readInfoIdRecorded(runner: ProbeRunner, host: String, port: Int = 9100, timeoutMs: Int = 800): String {
        val outcome = runner.run(host, ProbeRequest(ProbeKind.PJL_READ, requestBytes()), timeoutMs) { t ->
            val model = readInfoId(host, port, t)
            if (model.isNotBlank()) ProbeOutcome.Ok(model) else ProbeOutcome.Failed("NO_MODEL", retryable = false)
        }
        return (outcome as? ProbeOutcome.Ok)?.value.orEmpty()
    }

    fun readInfoId(host: String, port: Int = 9100, timeoutMs: Int = 800): String {
        if (host.isBlank()) return ""
        // Even a direct caller cannot send anything the guard would refuse.
        if (DiscoveryProbeGuard.check(ProbeRequest(ProbeKind.PJL_READ, requestBytes())) is ProbeVerdict.Refused) return ""
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                socket.soTimeout = timeoutMs
                socket.getOutputStream().apply {
                    write(requestBytes())
                    flush()
                }
                parseInfoId(readBounded(socket.getInputStream()))
            }
        }.getOrDefault("")
    }

    private fun readBounded(stream: InputStream): String {
        val buffer = ByteArray(MAX_RESPONSE_BYTES)
        val read = runCatching { stream.read(buffer) }.getOrDefault(-1)
        if (read <= 0) return ""
        return String(buffer, 0, read, Charsets.US_ASCII)
    }
}
