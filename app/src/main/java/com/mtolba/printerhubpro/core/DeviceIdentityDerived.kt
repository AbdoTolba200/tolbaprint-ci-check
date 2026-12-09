package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice
import java.util.Locale

/**
 * §4.2: one identity fact about a device, with the evidence that produced it.
 *
 * [value] is a stable token the UI localises; [source] names the evidence in the device's own
 * words or the field it came from. Nothing is stored: this is derived at read time, so a new
 * discovery answer changes it without a schema change.
 */
data class DerivedField(val value: String, val source: String) {
    fun toMap(): Map<String, Any> = mapOf("value" to value, "source" to source)
}

/**
 * §4.2: the identity a device has proven about itself. A field with no evidence is null, never
 * a default and never a guess - an unknown technology stays unknown, and a device that has not
 * shown a scanning service is not called multifunction.
 */
data class DeviceIdentityDerived(
    val firmware: DerivedField? = null,
    val technology: DerivedField? = null,
    val colour: DerivedField? = null,
    val multifunction: DerivedField? = null,
    val deviceType: DerivedField? = null,
    // §4.2, the eight fields the app stored and never showed. Each one carries its own evidence
    // like the five above; none of them is ever filled from a name the app invented.
    val manufacturer: DerivedField? = null,
    val model: DerivedField? = null,
    val serial: DerivedField? = null,
    val description: DerivedField? = null,
    val macAddress: DerivedField? = null,
    val hostName: DerivedField? = null,
    val connectionType: DerivedField? = null,
    val ipAddress: DerivedField? = null
) {
    /** The thirteen fields, in the order the card shows them. */
    private val all: List<DerivedField?>
        get() = listOf(
            deviceType, technology, colour, multifunction, firmware,
            manufacturer, model, serial, description,
            macAddress, hostName, connectionType, ipAddress
        )

    /**
     * True when nothing at all is known about this device yet - not even the address the app
     * reached it on. Every one of the thirteen fields counts, because the card shows all thirteen.
     */
    val isEmpty: Boolean
        get() = all.all { it == null }

    /** Value plus evidence for the Flutter bridge. Never localised here. */
    fun toBridgeMap(): Map<String, Any?> = mapOf(
        "isEmpty" to isEmpty,
        "firmware" to firmware?.toMap(),
        "technology" to technology?.toMap(),
        "colour" to colour?.toMap(),
        "multifunction" to multifunction?.toMap(),
        "deviceType" to deviceType?.toMap(),
        "manufacturer" to manufacturer?.toMap(),
        "model" to model?.toMap(),
        "serial" to serial?.toMap(),
        "description" to description?.toMap(),
        "macAddress" to macAddress?.toMap(),
        "hostName" to hostName?.toMap(),
        "connectionType" to connectionType?.toMap(),
        "ipAddress" to ipAddress?.toMap()
    )
}

/**
 * §4.2: derives the thirteen identity fields from the evidence a [PrinterDevice] row already
 * holds. Every field is `{value, source}` or null; a null is shown as "not reported by this
 * device", never as a blank that reads like zero and never as a plausible guess.
 *
 * The rules only fire on evidence the device itself produced:
 * - firmware: the word "firmware" or "fw" plus a version in the device's own text;
 * - technology: a model family whose technology the vendor states in the name (LaserJet is
 *   laser, DeskJet is inkjet) - a model outside those families stays unknown;
 * - colour: the colour modes the device reports, else a colour marker in the model name;
 * - multifunction: a scan capability the device answered with - an eSCL or AirScan document it
 *   served - or a vendor model name that says MFP. §51.12: a _uscan service type is metadata the
 *   device advertised and "scanner" in a name is a word someone chose; neither is a capability the
 *   app observed, so neither is claimed (escl.rs:8 says the same thing from the engine side);
 * - device type: MFP only from that answer, printer only from a printing protocol that answered,
 *   otherwise unknown;
 * - manufacturer, model, serial, description: the IEEE 1284 device id the printer reported
 *   (MFG/MDL/SN/DESC), then the device's own SNMP serial, the model it reported about itself, or
 *   the title of its own page. An inferred model is never used for any of them;
 * - MAC: the address it answered with at the link layer, and only when it parses as one;
 * - host name: the mDNS service name it advertises, else the name the network has for it;
 * - connection type: the channel it was found on, and nothing when the row was typed by hand;
 * - IP: the address this app reached it on - the app's own observation, and the source says so.
 */
object DeviceIdentity {

    const val LASER = "LASER"
    const val INKJET = "INKJET"
    const val COLOUR = "COLOR"
    const val MONOCHROME = "MONOCHROME"
    const val MFP = "MFP"
    const val PRINTER = "PRINTER"

    /** Model families whose technology the vendor states in the family name itself. */
    private val LASER_FAMILIES = listOf(
        "laserjet", "imageclass", "imagerunner", "bizhub", "workcentre", "versalink", "ecosys", "laserwriter"
    )
    private val INKJET_FAMILIES = listOf(
        "deskjet", "officejet", "pagewide", "pixma", "ecotank", "workforce", "inkjet"
    )

    /**
     * §51.12: what the device answered with. "eSCL" and "airscan" reach this text only when a
     * capability document was served on a port that proved it speaks HTTP (the probe records
     * "eSCL <path>" in the port book), so a marker here is a reading, not a mention. Deliberately
     * absent: "_uscan", an mDNS service type the device advertised, and "scanner", a word in a
     * name. The engine calls _uscan informational and never lets it claim a print protocol
     * (mdns.rs INFORMATIONAL_SERVICE_TYPES), and escl.rs says metadata alone is not scanner
     * availability; a device carrying only those is not multifunction. Model letters like "fdw"
     * are never decoded either - they are a guess.
     */
    private val SCAN_PROOF_MARKERS = listOf("escl", "airscan")


    private val COLOUR_MARKERS = listOf("color", "colour", "rgb")
    private val MONO_MARKERS = listOf("monochrome", "grayscale", "greyscale")

    private val FIRMWARE_PATTERN = Regex(
        """(?:firmware|fw)\s*(?:version|ver\.?)?\s*[:=]?\s*([0-9][0-9A-Za-z._-]{1,19})""",
        RegexOption.IGNORE_CASE
    )

    fun from(device: PrinterDevice): DeviceIdentityDerived {
        // The model text is where a vendor states the family. Brand and catalog names are
        // included because a catalog entry is a resolved model, not a guess about capability.
        val modelText = listOf(
            device.brandHint,
            device.modelHint,
            device.modelHintInferred,
            device.catalogModelName
        ).filter { it.isNotBlank() }.joinToString(" ").lowercase(Locale.US)

        // The capability text is where a device states a service it offers; the model text is
        // included because a vendor model name ending in "MFP" is the vendor saying so.
        val serviceText = listOf(
            device.capabilitiesJson,
            device.lastStatusDetails,
            device.endpointServiceType,
            device.webTitle,
            device.diagnosticsJson,
            modelText
        ).filter { it.isNotBlank() }.joinToString(" ").lowercase(Locale.US)

        val firmwareText = listOf(
            device.lastStatusDetails,
            device.diagnosticsJson,
            device.capabilitiesJson,
            device.webServer,
            device.modelHint
        ).filter { it.isNotBlank() }.joinToString(" ")

        val firmware = firmwareFrom(firmwareText)
        val technology = technologyFrom(modelText)
        val colour = colourFrom(device, modelText)
        val multifunction = multifunctionFrom(serviceText)
        val deviceType = when {
            multifunction != null -> DerivedField(MFP, multifunction.source)
            device.rawSupported || device.ippSupported || device.lpdSupported ->
                DerivedField(PRINTER, "a printing protocol answered on this device")
            else -> null
        }
        // The eight remaining fields come from the printer's own answers, never from a name the
        // app resolved for itself: modelHintInferred and catalogModelName are deliberately absent
        // here, because a model read off a catalog page is the app's guess at what the box is.
        val deviceId = deviceIdFields(device.reportedDeviceId)
        return DeviceIdentityDerived(
            firmware = firmware,
            technology = technology,
            colour = colour,
            multifunction = multifunction,
            deviceType = deviceType,
            manufacturer = deviceId["MFG"]?.let {
                DerivedField(it, "the device id the printer reported: \"MFG:$it\"")
            },
            model = modelFrom(deviceId, device.modelHint),
            serial = serialFrom(deviceId, device.serialHint),
            description = descriptionFrom(deviceId, device.webTitle),
            macAddress = macFrom(device.macHint),
            hostName = hostNameFrom(device.mdnsName, device.hostName),
            connectionType = connectionTypeFrom(device.connectionType),
            ipAddress = ipFrom(device.ip)
        )
    }

    /**
     * The fields of an IEEE 1284 device id, as the printer itself reported it
     * ("MFG:HP;MDL:LaserJet Pro M404dn;CMD:...;"). Empty when the device id is blank or carries no
     * "KEY:value" pair - an unparsed id proves nothing, and must not be shown as a field.
     */
    internal fun deviceIdFields(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return raw.split(';')
            .mapNotNull { part ->
                val colon = part.indexOf(':')
                if (colon <= 0) return@mapNotNull null
                val key = part.substring(0, colon).trim().uppercase(Locale.US)
                val value = part.substring(colon + 1).trim()
                if (key.isEmpty() || value.isEmpty()) null else key to value
            }
            .toMap()
    }

    /**
     * The model the device stated. MDL in the device id first, then [modelHint], which Models.kt
     * defines as the device's own answer and never a catalog or web page. A row that only holds an
     * inferred model has no model here: "unknown" is the truth, and a plausible guess is not.
     */
    private fun modelFrom(deviceId: Map<String, String>, modelHint: String): DerivedField? {
        deviceId["MDL"]?.let { return DerivedField(it, "the device id the printer reported: \"MDL:$it\"") }
        val hint = modelHint.trim()
        if (hint.isEmpty()) return null
        return DerivedField(hint, "the model the device reported about itself")
    }

    /** The serial the device stated. SN in the device id, then the SNMP serial. Never derived. */
    private fun serialFrom(deviceId: Map<String, String>, serialHint: String): DerivedField? {
        deviceId["SN"]?.let { return DerivedField(it, "the device id the printer reported: \"SN:$it\"") }
        val hint = serialHint.trim()
        if (hint.isEmpty()) return null
        return DerivedField(hint, "the serial number the device answered over SNMP")
    }

    /** What the device calls itself: DESC in the device id, then the title of its own web page. */
    private fun descriptionFrom(deviceId: Map<String, String>, webTitle: String): DerivedField? {
        deviceId["DESC"]?.let { return DerivedField(it, "the device id the printer reported: \"DESC:$it\"") }
        val title = webTitle.trim()
        if (title.isEmpty()) return null
        return DerivedField(title, "the title of the page this device serves")
    }

    private val MAC_PATTERN = Regex("^[0-9A-Fa-f]{2}([:-][0-9A-Fa-f]{2}){5}$")

    /** The MAC the device answered with at the link layer. Anything that is not a MAC is not one. */
    private fun macFrom(macHint: String): DerivedField? {
        val raw = macHint.trim()
        if (!MAC_PATTERN.matches(raw)) return null
        val normalized = raw.replace('-', ':').uppercase(Locale.US)
        return DerivedField(normalized, "the MAC address this device answered with on the local network")
    }

    /**
     * The name to reach this device by. The mDNS service name is the device advertising itself;
     * [hostName] is second because it may be an SNMP sysName (the device's own) or a reverse-DNS
     * name the network made up, and the row does not say which - so the source line says both.
     */
    private fun hostNameFrom(mdnsName: String, hostName: String): DerivedField? {
        val mdns = mdnsName.trim()
        if (mdns.isNotEmpty()) return DerivedField(mdns, "the service name this device advertises over mDNS")
        val host = hostName.trim()
        if (host.isEmpty()) return null
        // Do not narrow this to "the printer's own name". PrinterNetworkTools.kt:485 and :1045 both
        // write hostName as snmp?.sysName.ifBlank { reverseHost }, so this one column holds either
        // the device's own sysName or a name DNS handed back for its address, and nothing in the
        // row records which writer won. Calling it the printer's name would be a guess the stored
        // bytes cannot support, so the line names both possibilities and stays that way.
        return DerivedField(host, "a host name the network has for this device (SNMP sysName or reverse DNS)")
    }

    /**
     * How this device is reached, and only when something other than the user said so: "يدوي" and
     * "Manual" mean the row was typed in by hand, which is not the device reporting anything.
     */
    private fun connectionTypeFrom(connectionType: String): DerivedField? {
        val raw = connectionType.trim()
        if (raw.isEmpty()) return null
        if (raw == "يدوي" || raw.equals("manual", ignoreCase = true)) return null
        return DerivedField(raw, "the channel this device was found on")
    }

    /** The address this app reached the device on. The app dialled it; the printer did not say it. */
    private fun ipFrom(ip: String): DerivedField? {
        val raw = ip.trim()
        if (raw.isEmpty()) return null
        return DerivedField(raw, "the address this app reached this device on")
    }

    private fun firmwareFrom(text: String): DerivedField? {
        if (text.isBlank()) return null
        val match = FIRMWARE_PATTERN.find(text) ?: return null
        val version = match.groupValues[1].trim().trimEnd('.', ',', ';', ')')
        if (version.isBlank()) return null
        return DerivedField(version, "the device's own text: \"${match.value.trim().take(40)}\"")
    }

    private fun technologyFrom(modelText: String): DerivedField? {
        if (modelText.isBlank()) return null
        val laser = LASER_FAMILIES.firstOrNull { modelText.contains(it) }
        val inkjet = INKJET_FAMILIES.firstOrNull { modelText.contains(it) }
        // A model that names both families (a vendor's cross-reference page) proves neither.
        if (laser != null && inkjet != null) return null
        if (laser != null) return DerivedField(LASER, "model family \"$laser\" is a laser family")
        if (inkjet != null) return DerivedField(INKJET, "model family \"$inkjet\" is an inkjet family")
        return null
    }

    private fun colourFrom(device: PrinterDevice, modelText: String): DerivedField? {
        val modes = device.supportedColorModes.lowercase(Locale.US)
        if (modes.isNotBlank()) {
            val source = "the colour modes the device reports: ${device.supportedColorModes.trim().take(40)}"
            if (COLOUR_MARKERS.any { modes.contains(it) }) return DerivedField(COLOUR, source)
            if (MONO_MARKERS.any { modes.contains(it) }) return DerivedField(MONOCHROME, source)
        }
        val marker = COLOUR_MARKERS.firstOrNull { modelText.contains(it) }
        if (marker != null) return DerivedField(COLOUR, "model name contains \"$marker\"")
        return null
    }

    private fun multifunctionFrom(serviceText: String): DerivedField? {
        if (serviceText.isBlank()) return null
        SCAN_PROOF_MARKERS.firstOrNull { serviceText.contains(it) }?.let { marker ->
            return DerivedField("true", "a scanning service answered: \"$marker\"")
        }
        // The one name-based claim left, and its source says so: a vendor model name that ends in
        // MFP is the vendor stating the model's class, not the app observing a capability.
        if (serviceText.contains("mfp")) return DerivedField("true", "the vendor model name says MFP")
        return null
    }
}
