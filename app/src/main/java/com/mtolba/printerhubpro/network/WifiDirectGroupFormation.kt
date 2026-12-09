package com.mtolba.printerhubpro.network

/**
 * The group half of Wi-Fi Direct: what has to happen between "a peer appeared in the list" and "there is an
 * address a page could be asked at".
 *
 * Discovery alone never gives an address. A P2P peer reports a device name and a MAC; the address only exists
 * once a group has formed, and then it is the group owner's. That is three platform calls - connect, then
 * requestConnectionInfo, then the connection-info callback - and none of them can run on an emulator, so the
 * decision they feed is separated from them here: this file holds no Android type, and the calls are behind
 * [WifiDirectGroupManager] so the decision can be driven by a fake.
 *
 * The rule it enforces is the one the rest of this lane keeps: a formed group with a model name is a claim,
 * and a claim is permission to ask. Nothing here says a printer answered.
 */
object WifiDirectGroupFormation {

    /** What the platform reports about the group, mirrored so a fake can produce it. */
    data class GroupInfo(
        val formed: Boolean,
        val groupOwnerAddress: String?,
        val isGroupOwner: Boolean
    )

    /** The peer the group would be formed with. A name and a MAC, which is all discovery gives. */
    data class Peer(val deviceName: String?, val deviceAddress: String?)

    /**
     * The claim to probe, or null when there is nothing honest to probe.
     *
     * Null for no group, for a group with no owner address, and for a peer whose name is worth nothing -
     * [WifiDirectPeerIdentity.claimFor] decides the last one. A group that has not formed is not a printer
     * with an unreachable page; it is nothing at all, and the row says so.
     */
    fun claimFor(group: GroupInfo?, peer: Peer?): WifiDirectPeerIdentity.Claim? {
        if (group == null || !group.formed) return null
        return WifiDirectPeerIdentity.claimFor(peer?.deviceName, group.groupOwnerAddress)
    }
}

/**
 * The three platform calls, behind an interface.
 *
 * This is the whole of what the app needs from `WifiP2pManager` for a group, and nothing else: no discovery,
 * no group creation as owner, no removal. [connect] asks the platform to form a group with one peer;
 * [requestGroupInfo] asks what the group state is once it has.
 */
interface WifiDirectGroupManager {
    fun connect(deviceAddress: String, onResult: (Boolean) -> Unit)
    fun requestGroupInfo(onInfo: (WifiDirectGroupFormation.GroupInfo?) -> Unit)
}

/**
 * Connect to a peer, read the group, and say what may be asked.
 *
 * [open] runs the sequence once and hands back the claim and the verdict: no claim means no verdict was
 * taken, and that is a different state from a claim whose page said nothing. Both halves are returned so the
 * caller cannot mistake one for the other.
 */
class WifiDirectPeerSession(
    private val manager: WifiDirectGroupManager,
    private val probe: PrinterPageProbe
) {
    fun open(
        peer: WifiDirectGroupFormation.Peer,
        onResult: (claim: WifiDirectPeerIdentity.Claim?, verdict: PageVerdict?) -> Unit
    ) {
        val address = peer.deviceAddress.orEmpty()
        if (address.isBlank()) {
            onResult(null, null)
            return
        }
        manager.connect(address) { connected ->
            if (!connected) {
                onResult(null, null)
                return@connect
            }
            manager.requestGroupInfo { info ->
                val claim = WifiDirectGroupFormation.claimFor(info, peer)
                onResult(claim, probeClaim(claim, probe))
            }
        }
    }
}
