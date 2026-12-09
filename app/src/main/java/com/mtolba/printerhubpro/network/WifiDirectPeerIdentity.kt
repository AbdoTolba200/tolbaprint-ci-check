package com.mtolba.printerhubpro.network

import java.util.Locale

/**
 * What a Wi-Fi Direct peer's name is worth, before anything is looked up from it.
 *
 * A P2P peer reports a device name and nothing else: no model field, no make field, no capability. Android
 * writes that name as `DIRECT-<two hex>-<the name the device chose>`, and the chosen part is whatever the
 * device's owner typed: a model on a printer, a person's name on a phone, "AndroidShare_4321" on a file
 * transfer. So the name can be **ruled out** cheaply and it can never be **proven** cheaply, and the
 * difference decides whether a catalogue lookup is worth running.
 *
 * The rule here is the conservative half only:
 *  - a name carrying a known printer vendor word is a model name, and the vendor is read from it;
 *  - a name carrying an Android or generic marker is not, whatever else it holds;
 *  - anything else that looks like a product name (a digit and a word) is treated as a candidate model,
 *    with no vendor claimed, because a desktop called DESKTOP-9F2K1A looks exactly the same;
 *  - anything else is generic, and nothing is looked up from it.
 *
 * Being a candidate is permission to ask, never a claim that the peer is a printer. Only the probe decides
 * that, which is why [claimFor] refuses a candidate until the group has actually formed and given an address.
 */
object WifiDirectPeerIdentity {

    sealed class Name {
        /** A name that reads like a product: [make] is set only when a known vendor word was in it. */
        data class Model(val name: String, val make: String?) : Name()
        /** A name that says what kind of thing it is and not which one: "AndroidShare_4321", "Wi-Fi Direct Printer". */
        object Generic : Name()
        /** No name at all. */
        object Absent : Name()
    }

    /** A peer worth probing: the name it reported, and the address the formed group gave it. */
    data class Claim(val name: String, val make: String?, val webAddress: String)

    private val DIRECT_PREFIX = Regex("^DIRECT-[0-9A-Za-z]{2}-")

    /** Vendor words that appear in a printer's own device name. Lower case, matched as whole tokens. */
    private val VENDOR_WORDS = setOf(
        "hp", "hewlett", "brother", "canon", "epson", "xerox", "kyocera", "ricoh", "samsung",
        "lexmark", "dell", "konica", "minolta", "oki", "okidata", "sharp", "toshiba", "panasonic",
        "zebra", "citizen", "star", "riso", "xante"
    )

    /** Words that say "a device", never "which device". */
    private val GENERIC_WORDS = setOf(
        "wifi", "wi", "fi", "direct", "p2p", "printer", "device", "phone", "tablet", "unknown", "none", "peer"
    )

    private fun tokens(text: String): List<String> =
        text.lowercase(Locale.ROOT).split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }

    fun classify(rawDeviceName: String?): Name {
        val stripped = (rawDeviceName ?: "").trim().replace(DIRECT_PREFIX, "").trim()
        if (stripped.isEmpty()) return Name.Absent
        val t = tokens(stripped)
        if (t.isEmpty()) return Name.Absent
        val vendor = t.firstOrNull { it in VENDOR_WORDS }
        if (vendor != null) return Name.Model(stripped, vendor)
        // An Android or generic marker rules the name out even when it also carries digits: AndroidShare_4321
        // is a file transfer, and "Wi-Fi Direct Printer" is the app's own placeholder read back to it.
        if (t.any { it.startsWith("android") || it in GENERIC_WORDS }) return Name.Generic
        val hasDigit = t.any { tok -> tok.any { it.isDigit() } }
        val hasWord = t.any { tok -> tok.length >= 3 && tok.all { it.isLetter() } }
        return if (hasDigit && hasWord) Name.Model(stripped, null) else Name.Generic
    }

    /**
     * The peer to probe, or null when there is nothing honest to probe.
     *
     * Null for a generic name, and null until the group has given an address - a peer that is still a
     * notice keeps being a notice. [webAddress] is the printer's own page over the group's address, which
     * is the one route that can end in the printer's picture.
     */
    fun claimFor(rawDeviceName: String?, groupOwnerAddress: String?): Claim? {
        val model = classify(rawDeviceName) as? Name.Model ?: return null
        val address = (groupOwnerAddress ?: "").trim()
        if (address.isEmpty() || address == "0.0.0.0" || address == "::") return null
        val host = if (address.startsWith("[")) address else address.substringBefore('%')
        return Claim(name = model.name, make = model.make, webAddress = "http://$host/")
    }

    /**
     * What a peer's row may say once its page has been asked. [webSupported] has exactly one route to true:
     * a page that answered as a printer. Null means no page was asked, and it says that rather than borrowing
     * the wording of an answer that never came.
     */
    data class PeerPage(val webSupported: Boolean, val deviceKind: String, val details: String)

    fun pageOutcome(verdict: PageVerdict?): PeerPage = when (verdict) {
        null -> PeerPage(false, "(page not checked)", "No page has been asked at this peer's address.")
        is PageVerdict.Printer -> PeerPage(
            true,
            "(page answered as a printer)",
            "The peer's own page answered and named ${verdict.evidence}."
        )
        is PageVerdict.NotAPrinter -> PeerPage(
            false,
            "(page answered, not a printer)",
            "A page answered at the peer's address and it is not a printer: ${verdict.reason}"
        )
        PageVerdict.Nothing -> PeerPage(
            false,
            "(page answered, no printer evidence)",
            "A page answered at the peer's address and said nothing about printing."
        )
        is PageVerdict.NoAnswer -> PeerPage(
            false,
            "(page did not answer)",
            "No page answered at the peer's address: ${verdict.reason}"
        )
    }
}
