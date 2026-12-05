package com.mtolba.printerhubpro.flutter

import java.util.Locale

/**
 * The stored catalog source as the one match type the UI shows.
 *
 * A stored source is a claim about how a model was matched, so each value maps on its own and nothing is inferred
 * from a word inside a name: "PAPER_FALLBACK" is not a catalog fallback, and a source this build has never heard of
 * is not a match of some kind. [KNOWN_CATALOG_SOURCES] is every value the app writes to
 * `PrinterDevice.catalogSource`; anything else, including blank and an older spelling, reads "unresolved".
 *
 * The web-service payload is translated by the same rule in Dart (`lib/src/models/catalog_match_type.dart`); the two
 * lists must stay identical.
 */
internal object CatalogMatchType {
    const val UNRESOLVED = "unresolved"
    const val EXACT_MODEL = "exact_model"
    const val FAMILY_MATCH = "family_match"
    const val VENDOR_CLASS_MATCH = "vendor_class_match"
    const val GENERIC_FALLBACK = "generic_fallback"

    /**
     * Stored source to displayed type. Written by:
     * - UNRESOLVED: the PrinterDevice default, CatalogClaimMerge, StaleCatalogClaims.UNRESOLVED_SOURCE
     * - EXACT_MODEL: OnlinePrinterIdentityResolver (confidence 90+), applyLocalCatalogEntry
     * - FAMILY_MATCH: OnlinePrinterIdentityResolver (78+)
     * - VENDOR_CLASS_MATCH: OnlinePrinterIdentityResolver (62+)
     * - GENERIC_FALLBACK: OnlinePrinterIdentityResolver (below 62)
     * - FALLBACK: PrinterRepository enrich, when the stored source is blank
     */
    val KNOWN_CATALOG_SOURCES: Map<String, String> = mapOf(
        "UNRESOLVED" to UNRESOLVED,
        "EXACT_MODEL" to EXACT_MODEL,
        "FAMILY_MATCH" to FAMILY_MATCH,
        "VENDOR_CLASS_MATCH" to VENDOR_CLASS_MATCH,
        "GENERIC_FALLBACK" to GENERIC_FALLBACK,
        "FALLBACK" to GENERIC_FALLBACK
    )

    fun of(catalogSource: String): String =
        KNOWN_CATALOG_SOURCES[catalogSource.trim().uppercase(Locale.US)] ?: UNRESOLVED
}
