package com.mtolba.printerhubpro.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address

/**
 * The raw facts about the phone's current IPv4 network, from ConnectivityManager. The decision is made in the
 * engine (native/printer_core/src/discovery/network_trust.rs, through RustNetBridge.evaluateNetworkTrust); this
 * only gathers. [hasIpv4Lan] is false when there is no active network, no IPv4 address, or the only transport is
 * cellular (nothing local to scan).
 */
object ActiveNetworkInfo {
    data class Facts(val hasIpv4Lan: Boolean, val localAddress: String, val prefixLength: Int, val gateway: String)

    private val NONE = Facts(false, "", 0, "")

    fun read(context: Context): Facts = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return NONE
        val network = cm.activeNetwork ?: return NONE
        val caps = cm.getNetworkCapabilities(network)
        val local = caps != null && (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))
        if (!local) return NONE
        val props = cm.getLinkProperties(network) ?: return NONE
        val addr = props.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return NONE
        val gateway = props.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway?.hostAddress.orEmpty()
        Facts(true, addr.address.hostAddress.orEmpty(), addr.prefixLength, gateway)
    }.getOrDefault(NONE)
}
