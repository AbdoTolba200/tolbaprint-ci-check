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
    val deviceType: DerivedField? = null
) {
    /** True when this device has proven nothing about its identity yet. */
    val isEmpty: Boolean
        get() = firmware == null && technology == null && colour == null &&
            multifunction == null && deviceType == null

    /** Stable tokens plus their evidence, for the Flutter bridge. Never localised here. */
    fun toBridgeMap(): Map<String, Any?> = mapOf(
        "isEmpty" to isEmpty,
        "firmware" to firmware?.toMap(),
        "technology" to technology?.toMap(),
        "colour" to colour?.toMap(),
        "multifunction" to multifunction?.toMap(),
        "deviceType" to deviceType?.toMap()
    )
}

/**
 * §4.2: derives firmware, print technology, colour, multifunction and device type from the
 * evidence a [PrinterDevice] row already holds.
 *
 * The rules only fire on evidence the device itself produced:
 * - firmware: the word "firmware" or "fw" plus a version in the device's own text;
 * - technology: a model family whose technology the vendor states in the name (LaserJet is
 *   laser, DeskJet is inkjet) - a model outside those families stays unknown;
 * - colour: the colour modes the device reports, else a colour marker in the model name;
 * - multifunction: a scanning service (eSCL, AirScan, _uscan, a scanner page) actually seen;
 * - device type: MFP only from a scanning service, printer only from a printing protocol that
 *   answered, otherwise unknown.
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
     * A scanning service, or a vendor model name that says MFP, is the only thing that makes a
     * device multifunction. Model letters like "fdw" are never decoded - they are a guess.
     */
    private val SCAN_MARKERS = listOf("escl", "airscan", "uscan", "scanner", "scan service", "mfp")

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
        return DeviceIdentityDerived(
            firmware = firmware,
            technology = technology,
            colour = colour,
            multifunction = multifunction,
            deviceType = deviceType
        )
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
        val marker = SCAN_MARKERS.firstOrNull { serviceText.contains(it) } ?: return null
        val source = if (marker == "mfp") {
            "the vendor model name says MFP"
        } else {
            "a scanning service was seen: \"$marker\""
        }
        return DerivedField("true", source)
    }
}
