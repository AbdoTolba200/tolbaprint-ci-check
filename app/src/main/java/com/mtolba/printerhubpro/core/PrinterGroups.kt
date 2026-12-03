package com.mtolba.printerhubpro.core

import java.util.Locale

/**
 * §15.2: the standard groups a printer can be shown under. The spec names six and leaves a
 * seventh open ("Other Custom Groups"), which is [PrinterGroups.customKey].
 *
 * A group is a view over evidence, not a claim about the device. Two of these can never be
 * derived - see [PrinterGroups.derive].
 */
enum class PrinterGroup(val key: String, val arabicLabel: String) {
    OFFICE("office", "مكتب"),
    HOME("home", "منزل"),
    NETWORK("network", "شبكة"),
    USB("usb", "USB"),
    COLOR("color", "ملونة"),
    MONOCHROME("monochrome", "أحادية اللون");

    companion object {
        fun fromKey(key: String): PrinterGroup? {
            val wanted = key.trim().lowercase(Locale.US)
            return entries.firstOrNull { it.key == wanted }
        }
    }
}

/** One group a printer is shown under, and whether the app worked it out or the user set it. */
data class PrinterGroupMembership(
    val key: String,
    val label: String,
    val derived: Boolean
)

/**
 * Everything the group list is allowed to look at. Plain values, so the rules can be tested
 * without Android and so a caller passes exactly the fields it means to.
 *
 * [colorSupported] is null when the device did not say. It is never filled with false as a
 * stand-in: "did not say" and "said no" are different answers.
 */
data class PrinterGroupEvidence(
    val connectionType: String = "",
    val endpointServiceType: String = "",
    val ippUrl: String = "",
    val webUrl: String = "",
    val colorSupported: Boolean? = null,
    val capabilitiesRead: Boolean = false,
    val userGroups: List<String> = emptyList()
)

/**
 * §15.2: which groups a printer belongs to.
 *
 * Derivation uses only what the device and the app's own connection record say:
 *  * Network - the connection is a network one, a network service was found on it, or it has an
 *    IPP/web endpoint.
 *  * USB - the connection is USB.
 *  * Colour - the device reported colour support.
 *  * Monochrome - the device's capabilities were actually read and colour support was absent.
 *
 * Office and Home are never derived. Nothing in a device's answers says where it stands, so
 * those two are only ever what the user assigns - an app that guesses "office" from a model
 * name is inventing a fact about a room.
 *
 * A printer with no transport evidence gets no transport group. It is still listed; it just is
 * not filed under a group it cannot be shown to belong to.
 */
object PrinterGroups {

    /** The standard groups in the order the spec lists them. */
    fun standard(): List<PrinterGroup> = PrinterGroup.entries

    /** §15.2: the groups the evidence supports, in spec order. Never includes Office or Home. */
    fun derive(evidence: PrinterGroupEvidence): List<PrinterGroup> {
        val connection = evidence.connectionType.trim().lowercase(Locale.US)
        val service = evidence.endpointServiceType.trim().lowercase(Locale.US)
        val out = ArrayList<PrinterGroup>(3)

        val network = connection.hasAny(NETWORK_CONNECTIONS) ||
            service.startsWithAny(NETWORK_SERVICES) ||
            evidence.ippUrl.isNotBlank() ||
            evidence.webUrl.isNotBlank()
        if (network) out += PrinterGroup.NETWORK

        if (connection.hasAny(USB_CONNECTIONS)) out += PrinterGroup.USB

        when (evidence.colorSupported) {
            true -> out += PrinterGroup.COLOR
            false -> if (evidence.capabilitiesRead) out += PrinterGroup.MONOCHROME
            null -> Unit
        }
        return out
    }

    /**
     * §15.2: every group this printer is shown under - derived first, then the user's own, with
     * the user's assignment winning when both name the same group. Duplicates collapse.
     */
    fun memberships(evidence: PrinterGroupEvidence): List<PrinterGroupMembership> {
        val derived = derive(evidence).map { PrinterGroupMembership(it.key, it.arabicLabel, derived = true) }
        val seen = derived.map { it.key }.toMutableSet()
        val assigned = ArrayList<PrinterGroupMembership>()
        for (raw in evidence.userGroups) {
            // A label the app already knows is the standard group, not a second one.
            val key = canonicalKey(raw)
            if (key.isBlank() || !seen.add(key)) continue
            val standard = PrinterGroup.fromKey(key)
            assigned += PrinterGroupMembership(key, standard?.arabicLabel ?: raw.trim(), derived = false)
        }
        return derived + assigned
    }

    /** §15.2: whether a printer belongs under [groupKey] - a standard key or a custom one. */
    fun matches(evidence: PrinterGroupEvidence, groupKey: String): Boolean {
        val key = canonicalKey(groupKey)
        if (key.isBlank()) return false
        return memberships(evidence).any { it.key == key }
    }

    /** §15.2: a group's key from whatever the caller holds: its key, its Arabic label, or a custom name. */
    fun canonicalKey(label: String): String {
        val key = customKey(label)
        val standard = PrinterGroup.entries.firstOrNull { it.key == key || customKey(it.arabicLabel) == key }
        return standard?.key ?: key
    }

    /** §15.2: the printers under [groupKey], in the order they were given. */
    fun filter(all: List<PrinterGroupEvidence>, groupKey: String): List<PrinterGroupEvidence> =
        all.filter { matches(it, groupKey) }

    /** §15.2: a custom group's key. Case and spacing are the user's; the key is not. */
    fun customKey(label: String): String =
        label.trim().lowercase(Locale.US).replace(Regex("""\s+"""), " ")

    /**
     * §15.2: reads a stored group list. The app has no room column for groups, so a printer's
     * assigned groups travel as one delimited string; blank entries and repeats collapse.
     */
    fun parseStored(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        for (part in raw.split(',', ';', '|')) {
            val key = customKey(part)
            if (key.isNotBlank()) seen += key
        }
        return seen.toList()
    }

    /** §15.2: the inverse of [parseStored]. An empty list stores as an empty string. */
    fun serializeStored(keys: List<String>): String =
        parseStored(keys.joinToString(",")).joinToString(",")

    private val NETWORK_CONNECTIONS = listOf("شبكة", "network", "wifi", "wi-fi", "ethernet", "lan", "discovered")
    private val USB_CONNECTIONS = listOf("usb", "otg")
    private val NETWORK_SERVICES = listOf("_ipp", "_ipps", "_printer", "_pdl-datastream", "_scanner", "_http")

    private fun String.hasAny(needles: List<String>): Boolean = needles.any { contains(it) }
    private fun String.startsWithAny(prefixes: List<String>): Boolean = prefixes.any { startsWith(it) }
}
