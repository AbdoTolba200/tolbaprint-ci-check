package com.mtolba.printerhubpro.network

import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.model.PrinterDevice
import java.util.Locale

/**
 * §3.2 Printer Identity Matching / Duplicate Printer Detection, for the case an address
 * cannot settle.
 *
 * [AndroidDiscoveryTools.mergeByIdentity] keys a candidate on its address, which is right
 * for two channels describing one host and wrong for one host that moved: a new DHCP lease,
 * or an mDNS advertisement whose resolved address differs from the LAN sweep. Those arrive
 * as two rows for one physical device, and saving both leaves the user with a phantom.
 *
 * The match here is on identity the device itself reported, never on its name (§4.5): the
 * MAC read from the ARP table first (§51.4 calls it the strongest signal because it exists
 * even when the device answers nothing), then the serial from SNMP. Two rows collapse only
 * when they carry the same non-empty identity. A row that reported none is left alone,
 * because "unknown" is not a value two devices can share.
 *
 * The surviving row keeps its own address and the stronger §51 band, and takes the other
 * row's channels, ports and any field it left blank. The superseded address is dropped
 * rather than kept as a second endpoint: one device does not answer on two addresses at
 * once, and keeping both would let a later probe talk to a stale one.
 */
object DiscoveryIdentityMerge {

    /** Collapses rows that reported the same MAC or serial. First-seen order is preserved. */
    fun collapseSameDevice(items: List<PrinterDevice>): List<PrinterDevice> {
        if (items.size < 2) return items
        val indexByIdentity = HashMap<String, Int>()
        val out = ArrayList<PrinterDevice>(items.size)
        items.forEach { item ->
            val key = identityKey(item)
            if (key == null) {
                out.add(item)
            } else {
                val at = indexByIdentity[key]
                if (at == null) {
                    indexByIdentity[key] = out.size
                    out.add(item)
                } else {
                    out[at] = merge(out[at], item)
                }
            }
        }
        return out
    }

    /**
     * The identity a row can be matched on, or null when it reported none.
     * A notice is never an identity claim about a device on the network.
     */
    fun identityKey(printer: PrinterDevice): String? {
        if (printer.category.equals("Notice", true)) return null
        val mac = normalizeMac(printer.macHint)
        if (mac.isNotBlank()) return "mac:$mac"
        val serial = normalizeSerial(printer.serialHint)
        if (serial.isNotBlank()) return "serial:$serial"
        return null
    }

    /**
     * Six octets separated by ':', '-' or '.', lower-case hex. Anything else is not a MAC,
     * and neither is the all-zero placeholder an ARP table reports for an unresolved entry.
     */
    fun normalizeMac(raw: String): String {
        val parts = raw.trim().split(':', '-', '.')
        if (parts.size != 6) return ""
        val wellFormed = parts.all { part ->
            part.length == 2 && part.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        }
        if (!wellFormed) return ""
        val joined = parts.joinToString("").lowercase(Locale.US)
        return if (joined == "000000000000") "" else joined
    }

    /** A serial is only an identity when it carries something to compare. */
    fun normalizeSerial(raw: String): String {
        val cleaned = raw.trim().lowercase(Locale.US)
        if (cleaned.length < 4) return ""
        if (cleaned.none { it.isLetterOrDigit() }) return ""
        if (cleaned in NON_IDENTITIES) return ""
        return cleaned
    }

    private val NON_IDENTITIES = setOf("unknown", "none", "n/a", "na", "null", "default", "0000")

    private fun merge(base: PrinterDevice, other: PrinterDevice): PrinterDevice {
        val primary = if (bandRank(other) > bandRank(base)) other else base
        val secondary = if (primary === other) base else other
        return primary.copy(
            discoveryChannels = unionCsv(primary.discoveryChannels, secondary.discoveryChannels),
            lastOpenPorts = unionCsv(primary.lastOpenPorts, secondary.lastOpenPorts),
            macHint = primary.macHint.ifBlank { secondary.macHint },
            serialHint = primary.serialHint.ifBlank { secondary.serialHint },
            brandHint = primary.brandHint.ifBlank { secondary.brandHint },
            modelHint = primary.modelHint.ifBlank { secondary.modelHint },
            hostName = primary.hostName.ifBlank { secondary.hostName },
            mdnsName = primary.mdnsName.ifBlank { secondary.mdnsName },
            webTitle = primary.webTitle.ifBlank { secondary.webTitle },
            webServer = primary.webServer.ifBlank { secondary.webServer },
            endpointHost = primary.endpointHost.ifBlank { secondary.endpointHost },
            endpointPort = if (primary.endpointPort > 0) primary.endpointPort else secondary.endpointPort,
            endpointPath = primary.endpointPath.ifBlank { secondary.endpointPath },
            endpointServiceType = listOf(primary.endpointServiceType, secondary.endpointServiceType)
                .flatMap { it.split('|') }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" | "),
            endpointProtocolGuess = primary.endpointProtocolGuess.ifBlank { secondary.endpointProtocolGuess },
            endpointTxtRecords = listOf(primary.endpointTxtRecords, secondary.endpointTxtRecords)
                .flatMap { it.split('\n') }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString("\n"),
            connectionAddress = primary.connectionAddress.ifBlank { secondary.connectionAddress },
            webUrl = primary.webUrl.ifBlank { secondary.webUrl },
            ippUrl = primary.ippUrl.ifBlank { secondary.ippUrl },
            rawSupported = primary.rawSupported || secondary.rawSupported,
            ippSupported = primary.ippSupported || secondary.ippSupported,
            lpdSupported = primary.lpdSupported || secondary.lpdSupported,
            webSupported = primary.webSupported || secondary.webSupported,
            snmpSupported = primary.snmpSupported || secondary.snmpSupported,
            lastPingOk = primary.lastPingOk || secondary.lastPingOk,
            serviceSummary = primary.serviceSummary.ifBlank { secondary.serviceSummary },
            healthSummary = primary.healthSummary.ifBlank { secondary.healthSummary },
            compatibilityNotes = listOf(primary.compatibilityNotes, secondary.compatibilityNotes)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" | ")
        )
    }

    /** §51.14-§51.16 band strength, so the surviving row keeps the better verdict. */
    private fun bandRank(printer: PrinterDevice): Int =
        when (DiscoveryFingerprint.bandOf(printer.diagnosticsJson)) {
            DeviceBand.CONFIRMED_PRINTER -> 3
            DeviceBand.PRINTER_CANDIDATE -> 2
            DeviceBand.UNKNOWN_DEVICE -> 1
            null -> 0
        }

    private fun unionCsv(first: String, second: String): String =
        (first.split(',') + second.split(','))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(",")
}
