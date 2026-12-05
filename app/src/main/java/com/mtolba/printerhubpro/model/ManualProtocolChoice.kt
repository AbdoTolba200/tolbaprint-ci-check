package com.mtolba.printerhubpro.model

import java.util.Locale

/**
 * How the protocol typed in the manual add form is stored on the printer.
 *
 * PrinterProtocol only knows AUTO, RAW, IPP and LPD, and safeProtocol() maps
 * anything outside that enum to AUTO. That is how an IPPS entry used to become
 * AUTO: the form accepted it, the printer was saved, and nothing ever attempted
 * TLS. IPPS is not a different protocol, it is IPP over TLS, so the protocol
 * stays IPP and the TLS fact is kept in endpointProtocolGuess, which
 * resolvedIppUrl() reads to choose the https scheme and port 443 (Models.kt).
 *
 * The certificate policy is untouched here: ipp.rs performs the handshake and
 * verifies the chain; whether to pin a fingerprint is row 42.2 and is not part
 * of this choice.
 */
data class ManualProtocolChoice(
    val defaultProtocol: String,
    val endpointProtocolGuess: String,
    val endpointPort: Int,
) {
    companion object {
        const val AUTO = "AUTO"
        const val RAW = "RAW"
        const val IPP = "IPP"
        const val LPD = "LPD"
        const val IPPS = "IPPS"
        const val HTTPS = "HTTPS"
        const val IPPS_PORT = 443

        /** Every value the manual add form may send. IPPS and HTTPS mean the same thing. */
        val accepted = setOf(AUTO, IPP, IPPS, HTTPS, RAW, LPD)

        fun fromInput(raw: String?): ManualProtocolChoice {
            return when (val value = raw?.trim()?.uppercase(Locale.US).orEmpty()) {
                IPPS, HTTPS -> ManualProtocolChoice(
                    defaultProtocol = IPP,
                    endpointProtocolGuess = IPPS,
                    endpointPort = IPPS_PORT,
                )
                IPP -> ManualProtocolChoice(IPP, IPP, 0)
                RAW -> ManualProtocolChoice(RAW, "", 0)
                LPD -> ManualProtocolChoice(LPD, "", 0)
                else -> ManualProtocolChoice(AUTO, "", 0)
            }
        }
    }
}
