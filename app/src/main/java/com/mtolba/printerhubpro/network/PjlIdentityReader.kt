package com.mtolba.printerhubpro.network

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
 * Kept free of android.* so the parsing can be unit-tested on the JVM.
 */
object PjlIdentityReader {

    private const val UEL = "\u001B%-12345X"
    private const val QUERY = "@PJL INFO ID"
    private const val MAX_RESPONSE_BYTES = 4096
    private const val MAX_MODEL_CHARS = 120

    /** The model the device reported, or "" when the reply carries no model. */
    fun parseInfoId(response: String): String {
        if (response.isBlank()) return ""
        val lines = response.replace("\r", "\n").split('\n')
        val queryLine = lines.indexOfFirst { it.trim().startsWith(QUERY, ignoreCase = true) }
        val candidate = if (queryLine >= 0) {
            // The answer follows the echoed query; a device that only echoes leaves it empty.
            lines.drop(queryLine + 1).firstOrNull { it.isNotBlank() }.orEmpty()
        } else {
            lines.firstOrNull { it.isNotBlank() && !it.trimStart('\u001B').startsWith("%-12345X") }.orEmpty()
        }
        return clean(candidate)
    }

    private fun clean(raw: String): String {
        var text = raw.trim()
        text = text.removePrefix(UEL).trim()
        if (text.startsWith(QUERY, ignoreCase = true)) return ""
        if (text.startsWith("\"") && text.endsWith("\"") && text.length >= 2) {
            text = text.substring(1, text.length - 1).trim()
        }
        if (text.startsWith("@PJL", ignoreCase = true)) return ""
        // A bare status or page count is not a model name.
        if (text.isEmpty() || text.all { it.isDigit() || it.isWhitespace() }) return ""
        return if (text.length > MAX_MODEL_CHARS) text.substring(0, MAX_MODEL_CHARS).trim() else text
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
