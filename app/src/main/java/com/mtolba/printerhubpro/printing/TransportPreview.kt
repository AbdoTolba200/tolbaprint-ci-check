package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol

/**
 * What the confirm screen can show BEFORE the user commits: which transport the job will try first,
 * whether that transport is encrypted, and what comes next if it fails.
 *
 * [transportEncrypted] is null when it cannot be known (no protocol resolves, or IPP with an
 * endpoint that could not be resolved). It is never guessed. RAW 9100 and LPD 515 are plain TCP and
 * are always false. [sequence] is the list the submit loop can really walk: it already applies the
 * fallback rule, so it never shows a plaintext protocol after an encrypted one.
 */
data class TransportPreview(
    val requested: PrinterProtocol,
    val resolved: PrinterProtocol,
    val sequence: List<PrinterProtocol>,
    val transportEncrypted: Boolean?,
    val fallbackAllowed: Boolean,
    /** Why an unencrypted transport is used, or that the user chose it. Null when not known. */
    val reason: TransportReason? = null
)

object TransportPreviewPolicy {
    /**
     * [rawSequence] is the protocol order before the rule (what fallbackSequence returns).
     * [ippEndpointEncrypted] is true for https/ipps, false for http, null when the IPP endpoint
     * could not be resolved. Null counts as encrypted for the rule, the same way the submit loop
     * treats it, so the preview cannot promise a fallback the loop would refuse.
     */
    fun build(
        requested: PrinterProtocol,
        rawSequence: List<PrinterProtocol>,
        ippEndpointEncrypted: Boolean?
    ): TransportPreview {
        val sequence = applyFallbackRule(rawSequence, ippEndpointEncrypted)
        val first = sequence.firstOrNull()
        val encrypted: Boolean? = when {
            first == null || first == PrinterProtocol.AUTO -> null
            TransportFallbackPolicy.isPlaintextTransport(first) -> false
            else -> ippEndpointEncrypted
        }
        return TransportPreview(
            requested = requested,
            resolved = first ?: PrinterProtocol.AUTO,
            sequence = sequence,
            transportEncrypted = encrypted,
            fallbackAllowed = sequence.size > 1
        )
    }

    /**
     * Walks the sequence and stops where the submit loop would stop. The step is asked of the real
     * policy ([TransportFallbackPolicy.mayFallback]) with a pre-send ConnectException, the one error
     * that otherwise permits a fallback, so this list cannot drift from the rule.
     */
    internal fun applyFallbackRule(
        rawSequence: List<PrinterProtocol>,
        ippEndpointEncrypted: Boolean?
    ): List<PrinterProtocol> {
        val out = mutableListOf<PrinterProtocol>()
        for (protocol in rawSequence) {
            val previous = out.lastOrNull()
            if (previous != null) {
                val previousWasEncrypted = previous == PrinterProtocol.IPP && (ippEndpointEncrypted ?: true)
                val allowed = TransportFallbackPolicy.mayFallback(
                    failedWasEncrypted = previousWasEncrypted,
                    next = protocol,
                    error = java.net.ConnectException("preview")
                )
                if (!allowed) break
            }
            out += protocol
        }
        return out
    }
}
