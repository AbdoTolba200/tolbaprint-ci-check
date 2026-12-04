package com.mtolba.printerhubpro.network

import java.net.InetSocketAddress
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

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
 * Kept free of android.* so the DN parsing can be unit-tested on the JVM.
 */
object TlsIdentityReader {

    data class TlsIdentity(
        val commonName: String = "",
        val organization: String = ""
    ) {
        val isUsable: Boolean get() = commonName.isNotBlank() || organization.isNotBlank()
    }

    /** Reads CN and O out of a subject DN, tolerating the usual "CN=x, O=y, C=z" order. */
    fun parseSubject(subjectDn: String): TlsIdentity {
        if (subjectDn.isBlank()) return TlsIdentity()
        return TlsIdentity(
            commonName = valueOf("CN", subjectDn),
            organization = valueOf("O", subjectDn)
        )
    }

    private fun valueOf(attribute: String, dn: String): String {
        // The attribute must start a component, so "O=" inside a value is not a match.
        // A value may contain an escaped separator (\, or \;), so the value pattern allows
        // a backslash and the character after it before it will stop at a real separator.
        val regex = Regex(
            "(?:^|[,;])\\s*" + attribute + "\\s*=\\s*((?:[^,;\\\\]|\\\\.)+)",
            RegexOption.IGNORE_CASE
        )
        val raw = regex.find(dn)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        return unescape(raw)
    }

    private fun unescape(raw: String): String {
        var text = raw
        if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            text = text.substring(1, text.length - 1)
        }
        text = text.replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")
        return text.trim().take(120)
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

    fun read(host: String, port: Int = 443, timeoutMs: Int = 1200): TlsIdentity {
        if (host.isBlank()) return TlsIdentity()
        return runCatching {
            val context = SSLContext.getInstance("TLS")
            context.init(null, arrayOf<X509TrustManager>(AcceptAnyCertificate), null)
            (context.socketFactory.createSocket() as SSLSocket).use { socket ->
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                socket.soTimeout = timeoutMs
                socket.startHandshake()
                val certificate = socket.session.peerCertificates.firstOrNull() as? X509Certificate
                    ?: return@use TlsIdentity()
                parseSubject(certificate.subjectDN.name)
            }
        }.getOrDefault(TlsIdentity())
    }

    /** Accepts any certificate: this reads identity, it does not establish trust. */
    private object AcceptAnyCertificate : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
