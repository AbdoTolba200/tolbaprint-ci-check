package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.nativecore.RustNetBridge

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
     * Reads the certificate the device on [port] presents. Returns an empty identity when the
     * port is closed, the handshake fails, or there is no certificate - never throws.
     */
    /**
     * 51.18-51.20: the same handshake read, run through [DiscoveryProbeGuard] (TLS_CERT_READ allows no payload)
     * and recorded in [runner]. A blank result is recorded as NO_IDENTITY.
     */
    fun readRecorded(runner: ProbeRunner, host: String, port: Int = 443, timeoutMs: Int = 1200): TlsIdentity {
        val outcome = runner.run(host, ProbeRequest(ProbeKind.TLS_CERT_READ), timeoutMs) { t ->
            val identity = read(host, port, t)
            if (identity.isUsable) ProbeOutcome.Ok(identity) else ProbeOutcome.Failed("NO_IDENTITY", retryable = false)
        }
        return (outcome as? ProbeOutcome.Ok)?.value ?: TlsIdentity()
    }

    /**
     * Reads the certificate the device on [port] presents. The socket, the handshake and the subject
     * walk are the engine's (discovery::tls_identity); this is the bridge and nothing else. A closed
     * port, a failed handshake or a certificate with no usable subject all answer an empty identity -
     * never a default name, and never a partial one.
     */
    fun read(host: String, port: Int = 443, timeoutMs: Int = 1200): TlsIdentity {
        if (host.isBlank()) return TlsIdentity()
        val (commonName, organization) = RustNetBridge.tlsIdentityOf(host, port, timeoutMs)
        return TlsIdentity(commonName = commonName, organization = organization)
    }
}
