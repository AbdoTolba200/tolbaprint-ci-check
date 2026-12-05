package com.mtolba.printerhubpro.network

import android.content.Context
import android.net.ConnectivityManager
import org.json.JSONArray
import org.json.JSONObject

/** One address as Android reported it, with the netmask's prefix length (a /24 arrives as 24). */
data class InterfaceAddressFact(val address: String, val prefixLength: Int)

/** One interface as Android reported it. [isDefault] marks the one carrying the active network. */
data class InterfaceFact(
    val name: String,
    val isUp: Boolean,
    val isDefault: Boolean,
    val addresses: List<InterfaceAddressFact>
)

/** An interface as the platform enumeration returned it, before the active-network fact is applied. */
data class RawInterface(
    val name: String,
    val isUp: Boolean,
    val addresses: List<InterfaceAddressFact>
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

    fun read(context: Context): List<InterfaceFact> = build(enumerate(), activeInterfaceName(context))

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
    fun build(raw: List<RawInterface>, activeName: String?): List<InterfaceFact> {
        val active = activeName?.takeIf { it.isNotBlank() }
        return raw.map { interface ->
            InterfaceFact(
                name = interface.name,
                isUp = interface.isUp,
                isDefault = active != null && interface.name == active,
                addresses = interface.addresses
            )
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
                    .put("addresses", addresses)
            )
        }
        return array.toString()
    }
}
