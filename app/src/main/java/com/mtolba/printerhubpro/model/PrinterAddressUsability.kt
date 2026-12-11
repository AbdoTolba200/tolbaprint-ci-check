package com.mtolba.printerhubpro.model

/**
 * Whether a printer row has an address a print job could be aimed at, decided here so it can be tested without
 * the send around it.
 *
 * The check this replaces asked three things and was dead for the one kind of row it was written for: a Wi-Fi
 * Direct peer has no protocol flag and sits on `0.0.0.0`, so the first two clauses matched, but the third asked
 * whether `connectionAddress` was blank - and for a peer that field holds the MAC, which is never blank. The
 * guard therefore never fired, and the job went on to fail later, at a point that told the user the printer had
 * reported no protocol when the app had never asked it anything.
 *
 * The rule: a row is usable when it has a real protocol endpoint, or when either of its address fields holds
 * something that could actually be dialled. A MAC is not one of those. It is what the platform is called with to
 * form a group, and it is not a place a page or a job can be sent to - so it does not make a row usable, however
 * non-blank it is.
 */
object PrinterAddressUsability {

    /** Six groups of two hex digits, colon or dash separated. A MAC is an identifier, never an address. */
    private val MAC = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")

    /** Addresses that are shaped like a host and are still not a place: the unspecified address in each family. */
    private val UNSPECIFIED = setOf("0.0.0.0", "::", "[::]", "0:0:0:0:0:0:0:0")

    /**
     * True when [address] could be dialled as it stands.
     *
     * Deliberately not [HostShape.isHostShaped] alone, for two reasons it does not cover: `0.0.0.0` is
     * host-shaped and is nowhere, and a MAC is an identifier rather than an address, so it is refused here on
     * its own terms. (Row 51.73: this used to say a MAC was host-shaped because `HostShape.urlHost` read five
     * colons as an IPv6 literal candidate. That is no longer true - the parser refuses a MAC - and the MAC
     * clause stays because the rule should not depend on another function's answer about a token it can
     * recognise itself.)
     */
    fun isDialable(address: String): Boolean {
        val token = address.trim()
        if (token.isEmpty() || token in UNSPECIFIED) return false
        if (MAC.matches(token)) return false
        return HostShape.isHostShaped(token)
    }

    /** What the app knows about a protocol it could speak, unchanged from the check this replaces. */
    fun hasRealEndpoint(printer: PrinterDevice): Boolean =
        printer.rawSupported || printer.ippSupported || printer.lpdSupported ||
            printer.resolvedIppUrl().isNotBlank() ||
            printer.endpointPortResolved() > 0 ||
            printer.endpointServiceType.isNotBlank() ||
            printer.connectionType.contains("USB", true) ||
            printer.connectionType.contains("Bluetooth", true)

    /** The guard's decision: false means refuse before anything is sent, because there is nowhere to send it. */
    fun hasUsableAddress(printer: PrinterDevice): Boolean =
        hasRealEndpoint(printer) ||
            isDialable(printer.ip) ||
            isDialable(printer.connectionAddress)

    /**
     * Why this row cannot be sent to, in words that are true of it.
     *
     * A refusal that arrives earlier but says the wrong thing is not an improvement, so the two cases are
     * kept apart: a device the app knows only by its MAC is a different situation from a row that reported
     * nothing at all, and the person can act on the first ("connect again, it will report an address")
     * while the second is a printer that is off or on another network.
     */
    fun refusalMessage(printer: PrinterDevice): String {
        val mac = listOf(printer.connectionAddress, printer.ip)
            .map { it.trim() }
            .firstOrNull { MAC.matches(it) }
        return if (mac != null) {
            "This printer (${printer.name}) has no address to send to: it is known only by its MAC " +
                "address ($mac), which identifies the device but is not a place a print job can be sent. " +
                "Connect to it again so it reports an address, then try the print."
        } else {
            "This printer (${printer.name}) has no address to send to: it reported no IPP, RAW or LPD " +
                "endpoint, and neither of its address fields could be dialled. Check that it is switched " +
                "on and on the same network, then try again."
        }
    }
}
