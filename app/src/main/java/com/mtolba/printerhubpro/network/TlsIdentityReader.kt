package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONObject

/**
 * 51.8: the CN and O of the certificate a device presents. A printer's certificate is almost
 * always self-signed and carries the vendor and model in those two fields, which makes it an
 * identity signal even when nothing else answers.
 *
 * The connection is never trusted for anything: this reads the certificate and closes. The
 * trust manager accepts any certificate on purpose, because rejecting a self-signed printer
 * certificate would throw away the only signal on the device - the same reason the Rust
 * adaptive probe reads the certificate before validating it. Nothing is sent after the
 * handshake, so no request and no document data reaches the device (51.18/51.19).
 *
 * Kept free of android.* so the socket read can be unit-tested on the JVM; the DN is parsed in
 * the engine (protocol_readers).
 */
object TlsIdentityReader {

    data class TlsIdentity(
        val commonName: String = "",
        val organization: String = ""
    ) {
        val isUsable: Boolean get() = commonName.isNotBlank() || organization.isNotBlank()
    }

    /**
     * 51.40, the TLS half: what the certificate read established, one case per thing that happened.
     *
     * A closed 443 is the normal state of most hosts on a /24 and occurs once per host per sweep, so an
     * error per host would be a failure line the user cannot act on. Nothing here is shown on a card,
     * and that is the screen's rule, not the record's: the record says which of these happened,
     * because "the device answered and named nothing" and "nothing was there to ask" are different
     * facts about the network. The PJL identity read learned this first (PjlIdentityReader.IdentityRead)
     * and this is the same shape, the same words, and the same codes.
     */
    sealed interface TlsIdentityRead {
        /** The device answered and presented a subject that names something. */
        data class Identity(val identity: TlsIdentity) : TlsIdentityRead

        /** The device answered and presented no usable subject. Not a failure. */
        object NamedNothing : TlsIdentityRead

        /** The port answered and the handshake produced no certificate. */
        object NoAnswer : TlsIdentityRead

        /** The connection was refused, or it closed before a certificate arrived. */
        object Unreachable : TlsIdentityRead

        /** There was no host to ask, or the name did not resolve. */
        object NoHost : TlsIdentityRead

        /** The handshake bytes could not be processed. Our limit, not the device's failure. */
        data class NotDecodable(val reason: String) : TlsIdentityRead
    }

    /** The engine's `notRead` kinds, spelled as they are in its JSON. */
    internal enum class NotReadKind {
        NO_ANSWER,
        UNDECODABLE,
        UNREACHABLE,
        NO_HOST;

        companion object {
            fun fromJson(value: String): NotReadKind = when (value) {
                "noAnswer" -> NO_ANSWER
                "undecodable" -> UNDECODABLE
                "unreachable" -> UNREACHABLE
                "noHost" -> NO_HOST
                // A kind this app has not been taught is a contract break, not a read that failed.
                // Folding it into a generic "could not read" would turn the distinction the engine
                // just made back into the silence this row exists to remove.
                else -> throw IllegalArgumentException(
                    "the engine reported a notRead kind this app does not know: \"$value\""
                )
            }
        }
    }

    /**
     * 51.40: the engine's JSON answer as a case. Throws on a state or a kind this app does not know, so
     * a contract change is loud here instead of turning into a blank identity that reads like a device
     * which answered and named nothing.
     */
    fun parse(json: String): TlsIdentityRead {
        val answer = JSONObject(json)
        return when (val state = answer.getString("state")) {
            "read" -> TlsIdentityRead.Identity(
                TlsIdentity(
                    commonName = answer.optString("commonName"),
                    organization = answer.optString("organization")
                )
            )
            "namedNothing" -> TlsIdentityRead.NamedNothing
            "notRead" -> when (NotReadKind.fromJson(answer.getString("kind"))) {
                NotReadKind.NO_ANSWER -> TlsIdentityRead.NoAnswer
                NotReadKind.UNDECODABLE -> TlsIdentityRead.NotDecodable(answer.optString("reason"))
                NotReadKind.UNREACHABLE -> TlsIdentityRead.Unreachable
                NotReadKind.NO_HOST -> TlsIdentityRead.NoHost
            }
            else -> throw IllegalArgumentException(
                "the engine reported an identity state this app does not know: \"$state\""
            )
        }
    }

    /**
     * Reads CN and O out of a subject DN, tolerating the usual "CN=x, O=y, C=z" order. The parse is
     * a decision (51.8), so it is the engine's: protocol_readers::tls_subject_identity. A blank DN
     * answers blank without a round trip.
     */
    fun parseSubject(subjectDn: String): TlsIdentity {
        if (subjectDn.isBlank()) return TlsIdentity()
        val (commonName, organization) = RustNetBridge.tlsSubjectIdentity(subjectDn)
        return TlsIdentity(commonName = commonName, organization = organization)
    }

    /**
     * 51.18-51.20: the handshake read, run through DiscoveryProbeGuard (TLS_CERT_READ allows no
     * payload) and recorded in [runner], one code per thing that happened.
     *
     * 51.40, the reason this exists in this shape: a refused port used to be recorded as NO_IDENTITY,
     * the same code as a device that answered and named nothing. NO_IDENTITY now means only what it
     * says, and a port nobody was listening on says UNREACHABLE.
     *
     * retryable is false for all of them, and that is not a claim that a second attempt would fail: the
     * only reader of the flag is the loop in ProbeRunner.run, which runs ATTEMPTS_PER_STAGE = 1 time by
     * design (ProbeBudget.kt:30). A later scan asks again regardless, which is the retry that matters.
     */
    fun readRecorded(runner: ProbeRunner, host: String, port: Int = 443, timeoutMs: Int = 1200): TlsIdentity {
        val outcome = runner.run(host, ProbeRequest(ProbeKind.TLS_CERT_READ), timeoutMs) { t ->
            when (val read = readStatus(host, port, t)) {
                is TlsIdentityRead.Identity ->
                    if (read.identity.isUsable) ProbeOutcome.Ok(read.identity)
                    else ProbeOutcome.Failed("NO_IDENTITY", retryable = false)
                TlsIdentityRead.NamedNothing -> ProbeOutcome.Failed("NO_IDENTITY", retryable = false)
                TlsIdentityRead.NoAnswer -> ProbeOutcome.Failed("NO_ANSWER", retryable = false)
                TlsIdentityRead.Unreachable -> ProbeOutcome.Failed("UNREACHABLE", retryable = false)
                TlsIdentityRead.NoHost -> ProbeOutcome.Failed("NO_HOST", retryable = false)
                is TlsIdentityRead.NotDecodable -> ProbeOutcome.Failed("NOT_DECODABLE", retryable = false)
            }
        }
        return (outcome as? ProbeOutcome.Ok)?.value ?: TlsIdentity()
    }

    /**
     * 51.40: what the read established, as a case. This is the accessor for a caller that has to say
     * why; [read] is the old one and folds every not-read into a blank.
     */
    fun readStatus(host: String, port: Int = 443, timeoutMs: Int = 1200): TlsIdentityRead {
        if (host.isBlank()) return TlsIdentityRead.NoHost
        return parse(RustNetBridge.tlsIdentityRead(host, port, timeoutMs))
    }

    /**
     * Reads the certificate the device on [port] presents. The socket, the handshake and the subject
     * walk are the engine's (discovery::tls_identity); this is the bridge and nothing else. A closed
     * port, a failed handshake or a certificate with no usable subject all answer an empty identity -
     * never a default name, and never a partial one.
     */
    fun read(host: String, port: Int = 443, timeoutMs: Int = 1200): TlsIdentity =
        (readStatus(host, port, timeoutMs) as? TlsIdentityRead.Identity)?.identity ?: TlsIdentity()
}
