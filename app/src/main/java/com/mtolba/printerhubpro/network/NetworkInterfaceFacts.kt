package com.mtolba.printerhubpro.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.json.JSONArray
import org.json.JSONObject

/** One address as Android reported it, with the netmask's prefix length (a /24 arrives as 24). */
data class InterfaceAddressFact(val address: String, val prefixLength: Int)

/**
 * One interface as Android reported it. [isDefault] marks the one carrying the active network.
 * [transport] is what kind of network it carries - "wifi", "ethernet", "cellular", "vpn",
 * "tethered" or "unknown" - and it is only ever set from a platform fact, never from a name.
 */
data class InterfaceFact(
    val name: String,
    val isUp: Boolean,
    val isDefault: Boolean,
    val addresses: List<InterfaceAddressFact>,
    val transport: String = TRANSPORT_UNKNOWN
)

/** The platform did not say, or said something this build does not know. */
const val TRANSPORT_UNKNOWN: String = "unknown"

/** An interface as the platform enumeration returned it, before the active-network fact is applied. */
data class RawInterface(
    val name: String,
    val isUp: Boolean,
    val addresses: List<InterfaceAddressFact>,
    val transport: String = TRANSPORT_UNKNOWN
)

/**
 * Android's interface list, and nothing else: the enumeration, the active network's interface name from
 * `LinkProperties`, and the JSON the engine reads.
 *
 * No range arithmetic happens here. The rule that turns this list into a sweep range lives in
 * native/printer_core/src/discovery/subnet_choice.rs, and Kotlin must not carry a second answer to
 * "which range": two answers is the defect that shipped `192.168.1` on every network.
 */
object NetworkInterfaceFacts {

    fun read(context: Context): List<InterfaceFact> =
        build(enumerate(), activeInterfaceName(context), transportsByName(context))

    /**
     * What kind of network each interface carries, from the platform's own network list.
     *
     * Only networks Android lists are typed. An interface it does not list - the hotspot this
     * phone is providing, an adapter with no network yet - stays unknown, which the engine sweeps
     * like a physical one. That is deliberate: a label read off a name like `ap0` would be a guess,
     * and a guess that may be wrong is worse than no label.
     */
    fun transportsByName(context: Context): Map<String, String> = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        cm.allNetworks.forEach { network ->
            val name = cm.getLinkProperties(network)?.interfaceName?.takeIf { it.isNotBlank() }
                ?: return@forEach
            val capabilities = cm.getNetworkCapabilities(network) ?: return@forEach
            out[name] = when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> TRANSPORT_UNKNOWN
            }
        }
        out
    }.getOrDefault(emptyMap())

    fun enumerate(): List<RawInterface> = runCatching {
        java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().map { nif ->
            RawInterface(
                name = nif.name.orEmpty(),
                isUp = runCatching { nif.isUp }.getOrDefault(false),
                addresses = runCatching {
                    nif.interfaceAddresses.mapNotNull { address ->
                        val host = address.address?.hostAddress ?: return@mapNotNull null
                        InterfaceAddressFact(host, address.networkPrefixLength.toInt())
                    }
                }.getOrDefault(emptyList())
            )
        }
    }.getOrDefault(emptyList())

    /**
     * `LinkProperties.getInterfaceName` of the active network, or null when Android cannot say. Null is a
     * fact to pass on, not a reason to guess: the engine answers "no active interface" and the sweep does
     * not start, which is different from sweeping whichever interface enumerates first.
     */
    fun activeInterfaceName(context: Context): String? = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        val network = cm.activeNetwork ?: return null
        cm.getLinkProperties(network)?.interfaceName?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * Marks exactly the interface the platform named.
     *
     * A null name, or a name that is not in the enumeration, marks nothing. The engine then answers
     * "no active interface" rather than falling through to enumeration order, because the interface that
     * sorts first is not the one the phone is using: a VPN's tun0 sorts before wlan0.
     */
    fun build(
        raw: List<RawInterface>,
        activeName: String?,
        transports: Map<String, String> = emptyMap()
    ): List<InterfaceFact> {
        val active = activeName?.takeIf { it.isNotBlank() }
        return raw.map { nic ->
            InterfaceFact(
                name = nic.name,
                isUp = nic.isUp,
                isDefault = active != null && nic.name == active,
                addresses = nic.addresses,
                // The platform's word for the interface wins; the enumeration's own is the fallback.
                transport = transports[nic.name] ?: nic.transport
            )
        }
    }

    /**
     * The addresses a listener can be started on, one per interface, in the order they are tried:
     * the interface carrying the active network first, then the rest by name.
     *
     * A listener joins a multicast group on one interface, so a phone on two networks needs two
     * listeners; the caller starts one per address here. Down interfaces and IPv6-only interfaces
     * are left out: a down interface has nothing to hear, and this engine's records are IPv4.
     */
    fun listenAddresses(facts: List<InterfaceFact>): List<String> = facts
        .asSequence()
        .filter { it.isUp }
        .sortedWith(compareByDescending<InterfaceFact> { it.isDefault }.thenBy { it.name })
        .flatMap { it.addresses.asSequence() }
        .map { it.address.trim() }
        .filter { isIpv4Literal(it) }
        .distinct()
        .toList()

    /** Four dotted octets, each 0..255. A scoped IPv6 host address ("fe80::1%wlan0") is not one. */
    fun isIpv4Literal(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.length <= 3 && part.all { it in '0'..'9' } &&
                (part.toIntOrNull() ?: return false) in 0..255
        }
    }

    /**
     * The wire shape the engine parses. `isDefault` is always written: it is required there, so an
     * omission would come back as a bad request instead of quietly meaning "no active interface".
     */
    fun toJson(facts: List<InterfaceFact>): String {
        val array = JSONArray()
        facts.forEach { fact ->
            val addresses = JSONArray()
            fact.addresses.forEach { address ->
                addresses.put(
                    JSONObject()
                        .put("address", address.address)
                        .put("prefixLen", address.prefixLength)
                )
            }
            array.put(
                JSONObject()
                    .put("name", fact.name)
                    .put("isUp", fact.isUp)
                    .put("isDefault", fact.isDefault)
                    // Beside isDefault, and always written. The engine parses this as a defaulted
                    // String (NetworkInterface.transport) and does not read it: whether an address
                    // may be swept is decided from the address itself. It is written so the link's
                    // transport shows in a log instead of being implied by absence - and it is not
                    // an unknown field there, which with deny_unknown_fields would fail the list.
                    .put("transport", fact.transport)
                    .put("addresses", addresses)
            )
        }
        return array.toString()
    }
}
