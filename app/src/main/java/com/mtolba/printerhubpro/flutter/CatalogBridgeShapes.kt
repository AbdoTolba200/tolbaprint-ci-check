package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.core.catalog.CatalogIdentityInput
import com.mtolba.printerhubpro.core.catalog.CatalogKey
import com.mtolba.printerhubpro.core.catalog.CatalogLookup
import com.mtolba.printerhubpro.core.catalog.CatalogProfile
import com.mtolba.printerhubpro.core.catalog.CatalogState
import com.mtolba.printerhubpro.core.catalog.CatalogTier
import com.mtolba.printerhubpro.core.catalog.LiveObservation
import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import java.util.Locale

/**
 * The method [METHOD_GET_CATALOG_PROFILE]: what the model catalog says about one printer, labelled as catalog data.
 *
 * Rule for this file: a catalog value is never presented as read from the printer. Every field map carries
 * origin "catalog" and fromDevice false, the top level says fromDevice false, and nothing here is merged into the
 * derived identity (getDerivedIdentity), which stays the only "what the device proved" payload. A printer with no
 * usable profile gets state "generic" and no fields: it works from live data alone.
 */
object CatalogBridgeShapes {
    const val METHOD_GET_CATALOG_PROFILE = "getCatalogProfile"
    const val SOURCE_LABEL = "OpenPrinting foomatic-db"

    fun handles(method: String): Boolean = method == METHOD_GET_CATALOG_PROFILE

    /** Only identities the printer reported itself. Not modelHintInferred, not catalogModelName, not web page text. */
    fun inputsFrom(printer: PrinterDevice): List<CatalogIdentityInput> = buildList {
        val txt = parseTxt(printer.endpointTxtRecords)
        val usbMfg = txt["usb_mfg"].orEmpty()
        val usbMdl = txt["usb_mdl"].orEmpty()
        if (usbMdl.isNotBlank()) add(CatalogIdentityInput(CatalogTier.DNS_SD_TXT, usbMfg, usbMdl))
        txt["ty"]?.takeIf { it.isNotBlank() }?.let { add(CatalogIdentityInput(CatalogTier.DNS_SD_TXT, usbMfg, it)) }
        txt["product"]?.takeIf { it.isNotBlank() }?.let { add(CatalogIdentityInput(CatalogTier.DNS_SD_TXT, usbMfg, CatalogKey.unbracket(it))) }
        if (printer.modelHint.isNotBlank()) add(CatalogIdentityInput(CatalogTier.DEVICE_REPORTED_MODEL, printer.brandHint, printer.modelHint))
    }

    /** What the printer reported about colour, duplex and trays. Unknown when capabilities were not read. */
    fun observedFrom(printer: PrinterDevice): LiveObservation {
        val read = printer.capabilityTruth == CapabilityAvailability.AVAILABLE.name ||
            printer.capabilityTruth == CapabilityAvailability.LIMITED.name
        if (!read) return LiveObservation(null, null, null)
        val colorTokens = tokens(printer.supportedColorModes)
        val duplexTokens = tokens(printer.supportedDuplexModes)
        val colour = when {
            colorTokens.any { it == "COLOR" || it == "ألوان" } -> true
            colorTokens.any { it == "MONO" || it == "أبيض وأسود" } -> false
            else -> null
        }
        val duplex = when {
            duplexTokens.any { it.startsWith("DUPLEX") } -> true
            duplexTokens.any { it == "SIMPLEX" } -> false
            else -> null
        }
        val trays = com.mtolba.printerhubpro.printing.parseCapabilityArray(
            printer.capabilitiesJson, "trays", "media-source-supported", "mediaSourceSupported"
        ).takeIf { it.isNotEmpty() }
        return LiveObservation(colour, duplex, trays)
    }

    fun payload(lookup: CatalogLookup): Map<String, Any?> {
        val profile = lookup.profile
        val identity = lookup.identity
        val state = when (lookup.state) {
            CatalogState.MODEL_PROFILE -> "model_profile"
            CatalogState.VERIFIED_PROFILE -> "verified"
            CatalogState.IDENTITY_ONLY -> "identity_only"
            else -> "generic"
        }
        return mapOf(
            "state" to state,
            "fromDevice" to false,
            "source" to if (profile != null || identity != null) SOURCE_LABEL else null,
            "licenceNote" to profile?.licenceNote,
            "profileId" to profile?.id,
            // The bundled index named the model; no profile behind it, so no fields and no tray map.
            "identity" to identity?.let {
                mapOf("make" to it.make, "model" to it.model, "origin" to "catalog", "fromDevice" to false)
            },
            "trayMapAllowed" to lookup.trayMapAllowed,
            "fields" to (profile?.let { fields(it) } ?: emptyList())
        )
    }

    internal fun fields(p: CatalogProfile): List<Map<String, Any?>> = buildList {
        fun add(key: String, value: String?) {
            if (!value.isNullOrBlank()) add(mapOf("key" to key, "value" to value, "origin" to "catalog", "fromDevice" to false))
        }
        add("technology", p.technology)
        add("colour", p.colour?.let { if (it) "yes" else "no" })
        add("duplex", p.duplex?.let { if (it) "yes" else "no" })
        add("paperSizes", p.paperSizes.joinToString(", "))
        add("trays", p.trays.joinToString(", "))
        add("mediaTypes", p.mediaTypes.joinToString(", "))
        add("resolutions", p.resolutionsDpi.joinToString(", "))
        add("speed", p.ppm)
        add("drivers", p.drivers.joinToString(", "))
    }

    /** "k=v;k2=v2" as stored in PrinterDevice.endpointTxtRecords; keys lower-cased, first value wins. */
    internal fun parseTxt(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        raw.split(';').forEach { part ->
            val i = part.indexOf('=')
            if (i <= 0) return@forEach
            val k = part.substring(0, i).trim().lowercase(Locale.US)
            val v = part.substring(i + 1).trim()
            if (k.isNotBlank() && v.isNotBlank() && k !in out) out[k] = v
        }
        return out
    }

    private fun tokens(s: String): List<String> =
        s.split(',', ';', '|').map { it.trim().uppercase(Locale.ROOT) }.filter { it.isNotBlank() }
}
