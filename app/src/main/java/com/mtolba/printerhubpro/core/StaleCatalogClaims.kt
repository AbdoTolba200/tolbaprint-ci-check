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
/**
 * PrinterProfileEngine writes the score it computed into smartRecommendation ("Confidence: 70%") before enrich runs.
 * The clear sets compatibilityScore back to 0, so that note has to go with it: one row must not answer the same
 * question twice, and the note is the copy a person reads.
 */
private val CONFIDENCE_NOTE = Regex("""^Confidence: \d{1,3}%$""")
private const val GENERIC_VENDOR_PROFILE = "\u0639\u0627\u0645"

/**
 * Joins note segments, keeping the first occurrence of each. The notes are one " | "-joined string, so appending to it
 * with listOf(existing, new).distinct() compares whole strings: the second call writes "a | b | b" and the third
 * "a | b | b | b", which is how the stored notes grew on every enrich. Splitting both sides into segments and comparing
 * those makes the write idempotent, so re-enriching the same printer leaves its notes exactly as they were.
 */
internal fun mergeNoteSegments(existing: String, vararg extra: String): String =
    (listOf(existing) + extra.toList())
        .flatMap { it.split(" | ") }
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .joinToString(" | ")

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
        smartRecommendation = mergeNoteSegments(printer.smartRecommendation, LOCAL_CATALOG_MATCH_NOTE),
        compatibilityNotes = mergeNoteSegments(
            printer.compatibilityNotes,
            entry.notes,
            LOCAL_CATALOG_SOURCE_NOTE,
            EXACT_MODEL_TYPE_NOTE
        )
    )
}

/**
 * Which catalog claim a stored row carries.
 *
 * The app writes the source note in two places, and therefore in two spellings. applyLocalCatalogEntry writes
 * [LOCAL_CATALOG_SOURCE_NOTE] for a catalog match made on the device; the online path writes
 * "Catalog source: ${entry.source}" (OnlinePrinterIdentityResolver), whose only value built today is "ONLINE". Both
 * are code constants, so no note wording comes from the catalog asset. This is the one place that reads the
 * vocabulary, so a row's provenance does not decide by accident whether it can ever be corrected.
 */
internal enum class CatalogClaimKind { LOCAL, ONLINE, NONE }

private val CATALOG_SOURCE_NOTE_SEGMENT = Regex("""^Catalog source: (\S+)$""")

internal fun catalogClaimKind(printer: PrinterDevice): CatalogClaimKind {
    if (printer.catalogSource != "EXACT_MODEL") return CatalogClaimKind.NONE
    if (printer.compatibilityNotes.contains(LOCAL_CATALOG_SOURCE_NOTE)) return CatalogClaimKind.LOCAL
    val onlineSource = printer.compatibilityNotes.split(" | ").any { segment ->
        val source = CATALOG_SOURCE_NOTE_SEGMENT.find(segment.trim())?.groupValues?.get(1) ?: return@any false
        source != "LOCAL_CATALOG"
    }
    return if (onlineSource) CatalogClaimKind.ONLINE else CatalogClaimKind.NONE
}

/** True only for a row whose catalog claims were written by applyLocalCatalogEntry (label AND the local-source note). */
internal fun hasLocalCatalogClaims(printer: PrinterDevice): Boolean =
    catalogClaimKind(printer) == CatalogClaimKind.LOCAL

/**
 * Called by enrich when the exact matcher found NO local model. If the stored row carries a local-catalog claim,
 * remove it, including the "EXACT_MODEL" label (back to UNRESOLVED), so neither the screen nor the online path
 * (which reads catalogModelName) sees it. [staleEntry] is the catalog entry the stored catalogModelName names, if
 * the catalog still has it; it is used to drop that entry's own note and to tell whether vendorProfile came from it.
 *
 * Restored: everything the entry wrote is removed, the label goes back to UNRESOLVED and the row is marked
 * catalogClaimsCleared so savePrinter does not merge the stored copy back in.
 * What cannot be restored, and is left unknown instead of guessed: compatibilityScore. The entry raised it to at least
 * 92 and the value it replaced was never recorded, so it becomes 0, and the "Confidence: N%" note that went with the
 * old score is dropped in the same pass. modelHintInferred is cleared only when it equals
 * the stale model name; the printer's own modelHint, which the device reported, is never touched.
 * deviceKind is deliberately NOT touched. applyLocalCatalogEntry only writes it when the stored kind looks unknown, and
 * that guard compares against a mojibake literal that the entity's Arabic default never contains, so the catalog has
 * never actually written deviceKind. Resetting it here would erase the kind discovery put there, which is the printer's
 * own evidence, not the catalog's claim. If that guard is ever revived, the catalog may only write deviceKind on an
 * EXACT_MODEL match.
 *
 * An ONLINE claim is not withdrawn here, and that is a decision rather than an oversight (see [catalogClaimKind]). The
 * local matcher runs on every enrich against a catalog that sits on disk, so "the exact matcher no longer matches this
 * device" is a stable answer that costs nothing to re-check, which is what makes withdrawing a LOCAL claim safe. An
 * ONLINE claim can only be re-checked over the network, and this pass runs before that lookup, so clearing here would
 * withdraw a good claim every time the printer is seen while the network is down and put it back on the next
 * successful lookup. An ONLINE claim is therefore replaced by a later online resolution and left alone by this pass.
 * What that leaves open, deliberately: an ONLINE claim on a printer that never gets online again stays on the row
 * until something else replaces it. Withdrawing that one needs the online lookup to run and answer "not this model",
 * which is a different change.
 */
internal fun clearStaleLocalCatalogClaims(printer: PrinterDevice, staleEntry: PrinterKnowledgeCatalog.ModelEntry?): PrinterDevice {
    if (!hasLocalCatalogClaims(printer)) return printer
    val staleName = printer.catalogModelName
    val dropNotes = setOfNotNull(LOCAL_CATALOG_SOURCE_NOTE, EXACT_MODEL_TYPE_NOTE, staleEntry?.notes?.takeIf { it.isNotBlank() })
    fun scrub(text: String): String = text.split(" | ")
        .map { it.trim() }
        .filter { it.isNotBlank() && it !in dropNotes && it != LOCAL_CATALOG_MATCH_NOTE }
        .filter { !CONFIDENCE_NOTE.matches(it) }
        .joinToString(" | ")
    val vendorCameFromEntry = staleEntry != null && printer.vendorProfile == staleEntry.vendor &&
        !printer.vendorProfile.equals(printer.brandHint, ignoreCase = true)
    val cleared = printer.copy(
        catalogModelName = "",
        modelHintInferred = if (printer.modelHintInferred == staleName) "" else printer.modelHintInferred,
        catalogImageUrl = "",
        catalogProductUrl = "",
        catalogDriverUrl = "",
        deviceImageHint = "",
        vendorProfile = if (vendorCameFromEntry) printer.brandHint.ifBlank { GENERIC_VENDOR_PROFILE } else printer.vendorProfile,
        catalogSource = UNRESOLVED_SOURCE,
        catalogResolvedAt = 0,
        // The score was the catalog's claim (at least 92), not evidence the printer reported. With the claim gone the
        // score is unknown, and 0 is the entity's own "not scored" value. The pass that clears also drops a keyword
        // profile score, because PrinterProfileEngine runs before enrich; the next probe scores the row again.
        compatibilityScore = 0,
        smartRecommendation = scrub(printer.smartRecommendation),
        compatibilityNotes = scrub(printer.compatibilityNotes)
    )
    // savePrinter keeps the stored value whenever the incoming one is blank, which would put the cleared name, links
    // and hint straight back. This marks the row in memory so the save knows the blanks are deliberate. Not a column,
    // and copy() does not carry it, so every copy between here and the save has to hand it on.
    cleared.catalogClaimsCleared = true
    return cleared
}
