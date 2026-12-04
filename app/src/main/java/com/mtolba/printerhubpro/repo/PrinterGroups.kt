package com.mtolba.printerhubpro.repo

import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * 15.2: the groups a printer is in. Office, Home and any custom name are the user's choice and live in the
 * printer's category field. Network, USB, Color and Monochrome are derived from what the printer reported and
 * are never typed in: a printer that reported no colour modes is in neither Color nor Monochrome.
 * Written, not compiled, not run.
 */
object PrinterGroups {
    const val OFFICE = "Office"
    const val HOME = "Home"
    const val NETWORK = "Network"
    const val USB = "USB"
    const val COLOR = "Color"
    const val MONOCHROME = "Monochrome"

    val named: List<String> = listOf(OFFICE, HOME, NETWORK, USB, COLOR, MONOCHROME)
    private val derivedNames = setOf(NETWORK, USB, COLOR, MONOCHROME)
    /** Values that mean "no user group" (the stored defaults). */
    private val unset = setOf("", "general", "عام", "discovered")
    const val MAX_LEN = 40

    /** A user group name to store, "" to clear, or null when it is a derived group name or too long. */
    fun normalizeUserGroup(raw: String): String? {
        if (raw.contains('\n') || raw.contains('\r')) return null
        val t = raw.trim().replace(Regex("\\s+"), " ")
        if (t.length > MAX_LEN) return null
        if (derivedNames.any { it.equals(t, ignoreCase = true) }) return null
        if (t.lowercase() in unset) return ""
        // Office and Home keep their canonical spelling whatever the user typed.
        return listOf(OFFICE, HOME).firstOrNull { it.equals(t, ignoreCase = true) } ?: t
    }

    /** groupKeys column format: one user group per line. Names never contain a line break (normalizeUserGroup). */
    fun serializeStored(groups: List<String>): String =
        groups.mapNotNull { normalizeUserGroup(it)?.takeIf { g -> g.isNotEmpty() } }
            .distinctBy { it.lowercase() }.joinToString("\n")

    fun parseStored(stored: String): List<String> =
        stored.split('\n').mapNotNull { normalizeUserGroup(it)?.takeIf { g -> g.isNotEmpty() } }
            .distinctBy { it.lowercase() }

    /** The user's groups: the stored list; the old single category only counts while the list is empty. */
    fun userGroupsOf(groupKeys: String, category: String): List<String> =
        parseStored(groupKeys).ifEmpty { listOfNotNull(userGroupOf(category)) }

    fun userGroupOf(category: String): String? = category.trim().takeIf { it.lowercase() !in unset }

    fun groupsOf(p: PrinterDevice): List<String> = groupsOf(
        category = p.groupKeys.takeIf { it.isNotBlank() } ?: p.category,
        connectionType = p.connectionType,
        discoveryChannels = p.discoveryChannels,
        supportedColorModes = p.supportedColorModes,
        hasNetworkAddress = p.ip.isNotBlank()
    )

    fun groupsOf(
        category: String,
        connectionType: String,
        discoveryChannels: String,
        supportedColorModes: String,
        hasNetworkAddress: Boolean
    ): List<String> {
        val out = linkedSetOf<String>()
        // category may carry the stored list (one group per line) or the legacy single category
        category.split('\n').forEach { c -> userGroupOf(c)?.let { out += it } }
        val usb = connectionType.contains("USB", true) || discoveryChannels.contains("USB", true)
        if (usb) out += USB
        val lan = discoveryChannels.contains("LAN", true) || discoveryChannels.contains("WIFI", true) ||
            discoveryChannels.contains("WI-FI", true) || connectionType.contains("network", true) ||
            connectionType.contains("wifi", true) || connectionType.contains("lan", true)
        if (lan || (hasNetworkAddress && !usb)) out += NETWORK
        val modes = supportedColorModes.lowercase()
        val color = Regex("(^|[^a-z])colou?r([^a-z]|$)").containsMatchIn(modes)
        val mono = modes.contains("mono") || modes.contains("gray") || modes.contains("grey") ||
            modes.contains("black")
        if (color) out += COLOR
        if (mono) out += MONOCHROME
        return out.toList()
    }

    fun members(printers: List<PrinterDevice>, group: String): List<PrinterDevice> =
        printers.filter { p -> groupsOf(p).any { it.equals(group, ignoreCase = true) } }

    /** Every group that has at least one printer, fixed names first, then custom names A-Z. */
    fun available(printers: List<PrinterDevice>): List<String> {
        val present = printers.flatMap { groupsOf(it) }.toSet()
        val fixed = named.filter { it in present }
        val custom = present.filter { it !in named }.sortedBy { it.lowercase() }
        return fixed + custom
    }
}
