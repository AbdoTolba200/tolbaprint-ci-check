package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterProtocol

/** Why the app is using an unencrypted transport, or that the user picked it. Absent when neither is known. */
enum class TransportReason { ONLY_OFFERED, USER_CHOSE }

/**
 * REPORTING layer, not a defence layer. [TransportDecisionPolicy.decide] returns a nullable
 * [TransportDecision] with an optional `encrypted` flag and no refuse value, the submit path never
 * calls it, and `encrypted` absent means "not claimed", never "refused". Refusal to send a document
 * over an unchecked certificate lives only in the native IPP layer (print_job_tls_gate, patch 64b)
 * and nowhere in Kotlin.
 *
 * The transport a job will use, for the print setup payload. Built from [TransportPreview], which the
 * repository builds from the same fallbackSequence the submit loop walks, so it cannot be computed
 * anywhere else. [protocol] is never AUTO. [encrypted] and [reason] are null when they cannot be
 * known; null is unknown, never a guess.
 */
data class TransportDecision(
    val protocol: PrinterProtocol,
    val encrypted: Boolean?,
    val reason: TransportReason?
) {
    /** Unknown fields are left out of the map, never sent empty. */
    fun toBridgeMap(): Map<String, Any> = buildMap {
        put("protocol", protocol.name)
        encrypted?.let { put("encrypted", it) }
        reason?.let { put("reason", it.name) }
    }
}

object TransportDecisionPolicy {
    /**
     * @param requestedByUser true only when the requested protocol is something the user picked.
     * @param encryptedOffered true when the printer is recorded with an encrypted endpoint, false when
     *   it is recorded with protocols and none is encrypted, null when that cannot be said.
     * @param certificateTrustable for an https/ipps IPP endpoint: true when the certificate will be
     *   checked against a pin or the system roots, false when a print would be refused for lack of a
     *   pin, null when not applicable or unknown.
     * Returns null when the preview has no concrete first protocol: the caller emits nothing.
     */
    fun decide(
        preview: TransportPreview,
        requestedByUser: Boolean,
        encryptedOffered: Boolean?,
        certificateTrustable: Boolean?
    ): TransportDecision? {
        val protocol = preview.resolved
        if (protocol == PrinterProtocol.AUTO || preview.sequence.isEmpty()) return null
        val encrypted: Boolean? = when (preview.transportEncrypted) {
            false -> false
            true -> if (certificateTrustable == true) true else null
            null -> null
        }
        val reason: TransportReason? = when {
            requestedByUser && protocol == preview.requested -> TransportReason.USER_CHOSE
            !requestedByUser && encrypted == false && encryptedOffered == false -> TransportReason.ONLY_OFFERED
            else -> null
        }
        return TransportDecision(protocol, encrypted, reason)
    }

    /**
     * The preview a caller sees: the sequence and fallback flag from [raw], but encrypted and reason
     * from the decision only. [raw] knows the endpoint is https and nothing about whether the
     * certificate would be checked, so its own encrypted value is never passed on.
     */
    fun merge(raw: TransportPreview, decision: TransportDecision?): TransportPreview =
        raw.copy(transportEncrypted = decision?.encrypted, reason = decision?.reason)
}
