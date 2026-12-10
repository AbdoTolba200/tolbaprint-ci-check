package com.mtolba.printerhubpro.core

/**
 * §51.16: below 50 the device is listed among the devices on the network and never offered as a printer.
 *
 * The listing half is the engine's ([DiscoveryFingerprint.listingFor]): a host that answered at all appears,
 * in the state its evidence supports. This is the other half, and it has to be applied where the row is built,
 * because that is where the row gets the flags that make it printable. A host that answered on 9100 with no
 * printer evidence is a device on the network - it is not a printer, and an open port is not a protocol.
 *
 * The rule is one predicate, taken from the verdict rather than restated here: [FingerprintVerdict.mayBeOfferedForPrinting]
 * is false for an unknown device and for anything that looks like something other than a printer. A row built
 * for a verdict that says no carries no protocol at all, so no picker, no submit and no button can offer it.
 */
object DeviceOffer {

    /**
     * The protocol flags a row may carry, given the verdict and what the ports looked like.
     *
     * A device that may not be offered keeps none of them: [observedRaw], [observedIpp] and [observedLpd] are
     * what the scan saw on the wire, and they stay out of the row. They are not lost - the probe's own record
     * of which ports answered is in the row's diagnostics - but they are not permission.
     */
    fun protocolFlags(
        verdict: FingerprintVerdict,
        observedRaw: Boolean,
        observedIpp: Boolean,
        observedLpd: Boolean
    ): ProtocolFlags =
        if (!verdict.mayBeOfferedForPrinting) {
            ProtocolFlags(raw = false, ipp = false, lpd = false)
        } else {
            ProtocolFlags(raw = observedRaw, ipp = observedIpp, lpd = observedLpd)
        }

    /** True only when this verdict allows the device to be presented as a printer at all. */
    fun offeredAsPrinter(verdict: FingerprintVerdict): Boolean = verdict.mayBeOfferedForPrinting

    /** What a row may say about the protocols it supports. */
    data class ProtocolFlags(val raw: Boolean, val ipp: Boolean, val lpd: Boolean) {
        val any: Boolean get() = raw || ipp || lpd
    }
}
