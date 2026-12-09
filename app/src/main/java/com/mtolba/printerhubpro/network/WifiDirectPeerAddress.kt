package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * The one place a Wi-Fi Direct row turns into an address, and the three states that come out of it.
 *
 * Two surfaces need this and neither may invent its own words for it: the print setup screen needs an address
 * before the user commits, and the details screen needs one before it can ask a peer for its capabilities. So
 * the question is asked once, of the row, and answered in three states that both surfaces show unchanged.
 *
 * The states are the row's own words, in the vocabulary the rest of this lane already uses: a state names what
 * was established and nothing more. [Forming] is not an address. [Failed] is a refusal with a reason, and it is
 * a Notice: the app never asked, so nothing may say a printer reported anything. [Formed] carries the address
 * the group owner gave, and it still does not say a printer answered - only [PageVerdict.Printer] does that,
 * through [WifiDirectPeerIdentity.pageOutcome], which is the single route to `webSupported = true`.
 *
 * No Android type appears here. The three platform calls live behind [WifiDirectGroupManager], so this file is
 * decided by a fake and the calls it drives are the ones that stay on hardware.
 */
object WifiDirectPeerAddress {

    /** Why a peer has no address. Both are refusals the app made, never answers a printer gave. */
    enum class Refusal {
        /** The peer row itself carries no address to connect to, so the platform was never asked. */
        PEER_GAVE_NO_ADDRESS,

        /** The platform was asked and the group did not form, or formed without an address this app can use. */
        GROUP_GAVE_NO_ADDRESS
    }

    /**
     * What a peer's row may say. [address] is non-null only when a group formed and gave one, and it is never
     * the peer's MAC: a MAC is what the platform is called with, not a place a page can be asked at.
     */
    sealed class State {
        abstract val deviceKind: String
        abstract val details: String
        abstract val webSupported: Boolean

        /** The address a page could be asked at, or null. Only [Formed] has one. */
        open val address: String? get() = null

        /** The peer's page verdict, or null when no page was asked. */
        open val verdict: PageVerdict? get() = null

        /** The claim the group made, or null. Only [Formed] has one. */
        open val claim: WifiDirectPeerIdentity.Claim? get() = null

        /** Asked, no answer yet: the row says it is forming and offers no address. */
        data class Forming(val peerName: String) : State() {
            override val deviceKind: String get() = "(group forming)"
            override val details: String
                get() = "The group with $peerName has not formed yet, so this peer has no address to ask."
            override val webSupported: Boolean get() = false
        }

        /** Refused before the user committed: no address, a reason, and nothing said on the printer's behalf. */
        data class Failed(val peerName: String, val reason: Refusal) : State() {
            override val deviceKind: String get() = when (reason) {
                Refusal.PEER_GAVE_NO_ADDRESS -> "(no address to connect to)"
                Refusal.GROUP_GAVE_NO_ADDRESS -> "(group gave no address)"
            }

            override val details: String get() = when (reason) {
                Refusal.PEER_GAVE_NO_ADDRESS ->
                    "This peer gave no address to connect to, so no group was formed and no page was asked."
                Refusal.GROUP_GAVE_NO_ADDRESS ->
                    "The group with $peerName did not form, or formed without an address this app can use. " +
                        "No page was asked."
            }

            override val webSupported: Boolean get() = false
        }

        /** A group formed and gave an address. [verdict] is the page's answer, or null when none was taken. */
        data class Formed(
            val peer: WifiDirectPeerIdentity.Claim,
            override val verdict: PageVerdict?
        ) : State() {
            override val address: String get() = peer.webAddress
            override val claim: WifiDirectPeerIdentity.Claim get() = peer

            private val page: WifiDirectPeerIdentity.PeerPage
                get() = WifiDirectPeerIdentity.pageOutcome(verdict)

            override val deviceKind: String get() = page.deviceKind
            override val details: String get() = page.details
            override val webSupported: Boolean get() = page.webSupported
        }
    }

    /**
     * Ask for the row's address: [State.Forming] first, then exactly one of the other two.
     *
     * The forming state is handed out before the platform is asked, so a screen shows it while the group forms
     * rather than showing an address that does not exist yet.
     */
    fun resolve(
        row: PrinterDevice,
        session: WifiDirectPeerSession,
        onState: (State) -> Unit
    ) {
        val peer = WifiDirectGroupFormation.Peer(
            deviceName = row.name.ifBlank { null },
            deviceAddress = row.connectionAddress.ifBlank { null }
        )
        val peerName = peer.deviceName ?: "this peer"
        onState(State.Forming(peerName))
        if (peer.deviceAddress == null) {
            onState(State.Failed(peerName, Refusal.PEER_GAVE_NO_ADDRESS))
            return
        }
        session.open(peer) { claim, verdict ->
            onState(
                if (claim == null) {
                    State.Failed(peerName, Refusal.GROUP_GAVE_NO_ADDRESS)
                } else {
                    State.Formed(claim, verdict)
                }
            )
        }
    }

    /**
     * The row as it may be shown after [state]. Same row, same id.
     *
     * A row with no address keeps the address it had - which for a peer is `0.0.0.0`, never its MAC - and its
     * `webUrl` stays empty, so nothing downstream can read a place to ask out of a refusal.
     */
    fun apply(row: PrinterDevice, state: State): PrinterDevice {
        val address = state.address
        return row.copy(
            ip = address?.removePrefix("http://")?.trimEnd('/') ?: row.ip,
            category = if (address != null) "Discovered" else "Notice",
            deviceKind = "Wi-Fi Direct peer ${state.deviceKind}",
            webSupported = state.webSupported,
            webUrl = address.orEmpty()
        )
    }
}
