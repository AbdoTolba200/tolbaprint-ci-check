package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.printing.withStoredVerdictIfMissing
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import java.util.Locale
import java.util.UUID

/**
 * Pure (android-free) mDNS result model and parsing helpers for the NsdManager-based
 * discovery channel in [MdnsDiscovery]. Kept free of android.* imports so the parsing,
 * TXT handling, service-type-to-protocol mapping and cross-type merging can be unit
 * tested on the JVM without instrumentation. The NsdManager callbacks themselves cannot
 * be unit tested without an instrumented device/emulator.
 */

/** One resolved mDNS service (after NsdManager.resolveService succeeded). */
data class MdnsResolvedService(
    val serviceName: String = "",
    val serviceType: String = "",
    val hostAddress: String = "",
    val port: Int = 0,
    val txtAttributes: Map<String, String> = emptyMap()
)

/** Protocol support derived ONLY from which service types actually answered. */
data class MdnsProtocolFlags(
    val ippSupported: Boolean = false,
    val rawSupported: Boolean = false,
    val lpdSupported: Boolean = false,
    val webSupported: Boolean = false,
    val printsDocuments: Boolean = false
)

/** Multiple resolved services for the same mDNS instance name, merged across service types. */
data class MdnsMergedService(
    val serviceName: String = "",
    val hostAddress: String = "",
    val port: Int = 0,
    val serviceTypes: List<String> = emptyList(),
    val txtAttributes: Map<String, String> = emptyMap()
)

object MdnsParsing {

    /** Printing-related service types that get a real NsdManager discovery session each. */
    val PRINT_SERVICE_TYPES = listOf(
        "_ipp._tcp.",
        "_ipps._tcp.",
        "_printer._tcp.",
        "_pdl-datastream._tcp.",
        "_scanner._tcp."
    )

    /** eSCL scan type: discovered for information only, never claims any print protocol. */
    val INFORMATIONAL_SERVICE_TYPES = listOf("_uscan._tcp.")

    private const val IPP_MARKER = "_ipp._tcp"
    private const val IPPS_MARKER = "_ipps._tcp"
    private const val PDL_MARKER = "_pdl-datastream._tcp"
    private const val LPD_MARKER = "_printer._tcp"

    private val typePriority = PRINT_SERVICE_TYPES + INFORMATIONAL_SERVICE_TYPES

    /** Lowercase + guaranteed single trailing dot so advertised variants compare equal. */
    fun normalizeServiceType(raw: String): String {
        val cleaned = raw.trim().lowercase(Locale.US)
        if (cleaned.isBlank()) return ""
        return if (cleaned.endsWith(".")) cleaned else "$cleaned."
    }

    fun isIppType(serviceType: String): Boolean {
        val type = normalizeServiceType(serviceType)
        return type.contains(IPPS_MARKER) || type.contains(IPP_MARKER)
    }

    /**
     * Protocol support strictly from the answered service types. Scanner types
     * (_scanner/_uscan) never claim printing support. webSupported stays false because
     * no HTTP service type is queried in this channel — a web UI must be confirmed by
     * a real probe, not assumed from mDNS.
     */
    fun protocolFlagsFor(serviceTypes: Collection<String>): MdnsProtocolFlags {
        val normalized = serviceTypes.map { normalizeServiceType(it) }
        val ipp = normalized.any { it.contains(IPPS_MARKER) || it.contains(IPP_MARKER) }
        val raw = normalized.any { it.contains(PDL_MARKER) }
        val lpd = normalized.any { it.contains(LPD_MARKER) }
        return MdnsProtocolFlags(
            ippSupported = ipp,
            rawSupported = raw,
            lpdSupported = lpd,
            webSupported = false,
            printsDocuments = ipp || raw || lpd
        )
    }

    /**
     * Preferred protocol guess for an endpoint, matching the tokens already used by
     * PrinterNetworkTools.parseMdnsProtocolGuess (IPPS/IPP/RAW/LEGACY). Empty string when
     * no printing-related type answered (scanner-only results stay guess-free).
     */
    fun protocolGuessFor(serviceTypes: Collection<String>): String {
        val normalized = serviceTypes.map { normalizeServiceType(it) }
        return when {
            normalized.any { it.contains(IPPS_MARKER) } -> "IPPS"
            normalized.any { it.contains(IPP_MARKER) } -> "IPP"
            normalized.any { it.contains(PDL_MARKER) } -> "RAW"
            normalized.any { it.contains(LPD_MARKER) } -> "LEGACY"
            else -> ""
        }
    }

    /**
     * Endpoint path from the TXT "rp" attribute:
     * - rp absent/blank -> "" (no path is guessed without evidence)
     * - rp absolute (starts with "/") -> used as-is
     * - rp relative -> "/ipp/print" for IPP types, "/rp" otherwise
     */
    fun endpointPathFor(serviceTypes: Collection<String>, rp: String?): String {
        val value = rp?.trim().orEmpty()
        if (value.isBlank()) return ""
        if (value.startsWith("/")) return value
        return if (serviceTypes.any { isIppType(it) }) "/ipp/print" else "/$value"
    }

    /**
     * TXT attributes serialized as the "k=v;k2=v2" string stored in PrinterDevice
     * .endpointTxtRecords (keys sorted for deterministic output; empty map -> "").
     */
    fun txtRecordsJson(attributes: Map<String, String>): String {
        return attributes.entries
            .filter { it.key.isNotBlank() }
            .sortedBy { it.key.lowercase(Locale.US) }
            .joinToString(";") { "${it.key}=${it.value}" }
    }

    /**
     * Merge resolved services by mDNS instance name so a printer advertising several
     * types (e.g. _ipp and _pdl-datastream) ends up with BOTH protocol flags. First
     * non-blank host/port wins; TXT attributes merge with first-wins per key in service
     * type priority order; unknown/extra types are kept after the known ones.
     */
    fun mergeByServiceName(services: List<MdnsResolvedService>): List<MdnsMergedService> {
        return services
            .filter { it.serviceName.isNotBlank() }
            .groupBy { it.serviceName }
            .map { (name, entries) ->
                val orderedEntries = entries.sortedBy { typePriorityIndex(it.serviceType) }
                val orderedTypes = orderedEntries
                    .map { normalizeServiceType(it.serviceType) }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sortedBy { typePriorityIndex(it) }
                val attributes = linkedMapOf<String, String>()
                orderedEntries.forEach { entry ->
                    entry.txtAttributes.forEach { (key, value) ->
                        if (key.isNotBlank() && !attributes.containsKey(key) && value.isNotBlank()) {
                            attributes[key] = value
                        }
                    }
                }
                MdnsMergedService(
                    serviceName = name,
                    hostAddress = orderedEntries.firstOrNull { it.hostAddress.isNotBlank() }?.hostAddress.orEmpty(),
                    port = orderedEntries.firstOrNull { it.port > 0 }?.port ?: 0,
                    serviceTypes = orderedTypes,
                    txtAttributes = attributes
                )
            }
            .sortedBy { it.serviceName.lowercase(Locale.US) }
    }

    private fun typePriorityIndex(serviceType: String): Int {
        val type = normalizeServiceType(serviceType)
        val exact = typePriority.indexOfFirst { normalizeServiceType(it) == type }
        if (exact >= 0) return exact
        val marker = typePriority.indexOfFirst { known -> type.contains(known.removeSuffix(".")) }
        if (marker >= 0) return marker
        return typePriority.size
    }

    /**
     * Build the discovery-channel PrinterDevice for a merged mDNS service. Honesty rules:
     * - protocol flags come ONLY from answered service types (see [protocolFlagsFor])
     * - reachabilityTruth/onlineTruth stay UNKNOWN: discovery never confirms online state
     * - scanner-only services are recorded with all print flags false
     */
    fun toPrinterDevice(merged: MdnsMergedService): PrinterDevice {
        val flags = protocolFlagsFor(merged.serviceTypes)
        val guess = protocolGuessFor(merged.serviceTypes)
        val rp = merged.txtAttributes["rp"] ?: merged.txtAttributes["path"]
        val endpointPath = endpointPathFor(merged.serviceTypes, rp)
        val serviceName = merged.serviceName.ifBlank { "mDNS Printer" }
        val host = merged.hostAddress
        val port = merged.port
        val typesText = merged.serviceTypes.joinToString(" | ")
        val summary = when {
            flags.ippSupported && flags.rawSupported -> "IPP + RAW (mDNS)"
            flags.ippSupported -> "IPP (mDNS)"
            flags.rawSupported -> "RAW (mDNS)"
            flags.lpdSupported -> "LEGACY (mDNS)"
            else -> "Scanner (mDNS)"
        }
        // §51.29: an advertised service is a sign of life, not proof - the row carries the
        // verdict its own announcement and stored fields support, and none when they support none.
        return PrinterDevice(
            id = UUID.randomUUID().toString(),
            name = serviceName,
            customName = "MDNS: $serviceName",
            ip = host,
            category = "Discovered",
            connectionType = "شبكة",
            connectionAddress = if (port > 0) "$host:$port$endpointPath" else host,
            deviceKind = if (flags.printsDocuments) "Printer candidate" else "Scanner candidate",
            serviceSummary = summary,
            rawSupported = flags.rawSupported,
            ippSupported = flags.ippSupported,
            lpdSupported = flags.lpdSupported,
            webSupported = flags.webSupported,
            mdnsName = merged.serviceName,
            endpointHost = host,
            endpointPort = if (port > 0) port else 0,
            endpointPath = endpointPath,
            endpointServiceType = typesText,
            endpointProtocolGuess = guess,
            endpointTxtRecords = txtRecordsJson(merged.txtAttributes),
            reachabilityTruth = ReachabilityTruth.UNKNOWN.name,
            onlineTruth = PrinterOnlineState.UNKNOWN.name,
            discoveryChannels = "MDNS",
            healthSummary = "Discovered via mDNS",
            lastStatusDetails = buildString {
                append("mDNS service: $serviceName")
                if (typesText.isNotBlank()) append(" | Types: $typesText")
                if (host.isNotBlank()) append(" | Endpoint: $host:${if (port > 0) port.toString() else "-"}$endpointPath")
                append(" | Reachability pending: mDNS advertisement is not an online confirmation")
            }
        ).withStoredVerdictIfMissing()
    }
}
