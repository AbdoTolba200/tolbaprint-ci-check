package com.mtolba.printerhubpro.repo

/**
 * 4: how a freshly read capability list meets the list already stored for a printer.
 *
 * The old rule was `stored.ifBlank { incoming }`, so a stored list was never corrected: a printer
 * whose first read was poor kept that poor list forever, and a later read that named more paper,
 * more trays or more duplex modes was thrown away. That is how a printer stays described by the
 * worst thing it ever said.
 *
 * The rule now is "strictly better": the incoming list replaces the stored one only when it names
 * everything the stored list names and more. A narrower read, or a different one, keeps the stored
 * list, because it is not evidence that the stored capability was wrong - a printer that stops
 * advertising a tray may simply have stopped reporting it, and losing a capability the user can
 * still use is worse than keeping one the printer no longer mentions.
 *
 * Empty incoming means the printer said nothing this time, and silence never erases a capability.
 */
internal object CapabilityListMerge {
    fun merge(stored: String, incoming: List<String>): String {
        val incomingTokens = incoming.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (incomingTokens.isEmpty()) return stored
        val storedTokens = stored.split(',').map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (storedTokens.isEmpty()) return incomingTokens.joinToString(",")
        val storedSet = storedTokens.toSet()
        val incomingSet = incomingTokens.toSet()
        return if (incomingSet.containsAll(storedSet) && incomingSet.size > storedSet.size) {
            incomingTokens.joinToString(",")
        } else {
            stored
        }
    }
}
