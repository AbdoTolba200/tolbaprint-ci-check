package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * What a LOCAL catalog match writes onto a stored printer, and how to take it back.
 *
 * applyLocalCatalogEntry is the code that used to be OnlinePrinterIdentityResolver.applyCatalogEntry, moved here
 * unchanged except for `now` and shared note constants, so a test can run it. It stamps catalogSource =
 * "EXACT_MODEL" and the catalog's model name, image hint, product and driver links onto the saved row.
 *
 * Rows saved by the old fuzzy bestModelMatch carry those claims even when the model was wrong. A claim that is
 * stored stays until something overwrites it, and the online path reads it back as input
 * (catalogModelName feeds the online query), so a wrong value would be re-derived, not repaired.
 * clearStaleLocalCatalogClaims removes the claims, with the label, when the exact matcher no longer matches.
 */
const val LOCAL_CATALOG_MATCH_NOTE = "ØªÙ…Øª Ù…Ø·Ø§Ø¨Ù‚Ø© Ø§Ù„Ø·Ø§Ø¨Ø¹Ø© Ù…Ø¹ Ø§Ù„ÙƒØ§ØªØ§Ù„ÙˆØ¬ Ø§Ù„Ù…Ø­Ù„ÙŠ Ø¨Ø¯Ù‚Ø© Ø¹Ø§Ù„ÙŠØ©."
const val LOCAL_CATALOG_SOURCE_NOTE = "Catalog source: LOCAL_CATALOG"
const val EXACT_MODEL_TYPE_NOTE = "Catalog match type: EXACT_MODEL"
const val UNRESOLVED_SOURCE = "UNRESOLVED"
private const val GENERIC_VENDOR_PROFILE = "\u0639\u0627\u0645"

internal fun applyLocalCatalogEntry(printer: PrinterDevice, entry: PrinterKnowledgeCatalog.ModelEntry, now: Long): PrinterDevice {
    val confidence = maxOf(printer.compatibilityScore, 92)
    return printer.copy(
        catalogModelName = entry.canonicalName,
        modelHintInferred = if (printer.modelHintInferred.isBlank()) entry.canonicalName else printer.modelHintInferred,
        vendorProfile = entry.vendor.ifBlank { printer.vendorProfile },
        deviceKind = if (printer.deviceKind.contains("ØºÙŠØ± Ù…Ø¹Ø±ÙˆÙ") || printer.deviceKind.equals("Unknown", true)) entry.deviceKind else printer.deviceKind,
        deviceImageHint = entry.imageHint.ifBlank { printer.deviceImageHint },
        catalogProductUrl = entry.productUrl,
        catalogDriverUrl = entry.driverUrl,
        catalogSource = "EXACT_MODEL",
        catalogResolvedAt = now,
        compatibilityScore = confidence,
        smartRecommendation = listOf(
            printer.smartRecommendation,
            LOCAL_CATALOG_MATCH_NOTE
        ).filter { it.isNotBlank() }.distinct().joinToString(" | "),
        compatibilityNotes = listOf(
            printer.compatibilityNotes,
            entry.notes,
            LOCAL_CATALOG_SOURCE_NOTE,
            EXACT_MODEL_TYPE_NOTE
        ).filter { it.isNotBlank() }.distinct().joinToString(" | ")
    )
}

/** True only for a row whose catalog claims were written by applyLocalCatalogEntry (label AND the local-source note). */
internal fun hasLocalCatalogClaims(printer: PrinterDevice): Boolean =
    printer.catalogSource == "EXACT_MODEL" && printer.compatibilityNotes.contains(LOCAL_CATALOG_SOURCE_NOTE)

/**
 * Called by enrich when the exact matcher found NO local model. If the stored row carries a local-catalog claim,
 * remove it, including the "EXACT_MODEL" label (back to UNRESOLVED), so neither the screen nor the online path
 * (which reads catalogModelName) sees it. [staleEntry] is the catalog entry the stored catalogModelName names, if
 * the catalog still has it; it is used to drop that entry's own note and to tell whether vendorProfile came from it.
 *
 * NOT restored (the old value was overwritten and is unknown): deviceKind (only replaced when it was Unknown) and
 * compatibilityScore (raised to at least 92). modelHintInferred is cleared only when it equals the stale model name.
 */
internal fun clearStaleLocalCatalogClaims(printer: PrinterDevice, staleEntry: PrinterKnowledgeCatalog.ModelEntry?): PrinterDevice {
    if (!hasLocalCatalogClaims(printer)) return printer
    val staleName = printer.catalogModelName
    val dropNotes = setOfNotNull(LOCAL_CATALOG_SOURCE_NOTE, EXACT_MODEL_TYPE_NOTE, staleEntry?.notes?.takeIf { it.isNotBlank() })
    fun scrub(text: String): String = text.split(" | ")
        .map { it.trim() }
        .filter { it.isNotBlank() && it !in dropNotes && it != LOCAL_CATALOG_MATCH_NOTE }
        .joinToString(" | ")
    val vendorCameFromEntry = staleEntry != null && printer.vendorProfile == staleEntry.vendor &&
        !printer.vendorProfile.equals(printer.brandHint, ignoreCase = true)
    return printer.copy(
        catalogModelName = "",
        modelHintInferred = if (printer.modelHintInferred == staleName) "" else printer.modelHintInferred,
        catalogImageUrl = "",
        catalogProductUrl = "",
        catalogDriverUrl = "",
        deviceImageHint = "",
        vendorProfile = if (vendorCameFromEntry) printer.brandHint.ifBlank { GENERIC_VENDOR_PROFILE } else printer.vendorProfile,
        catalogSource = UNRESOLVED_SOURCE,
        catalogResolvedAt = 0,
        smartRecommendation = scrub(printer.smartRecommendation),
        compatibilityNotes = scrub(printer.compatibilityNotes)
    )
}
