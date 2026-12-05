package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.PrinterDevice

/**
 * The catalog-derived fields savePrinter writes, decided together because they are one claim about one physical model.
 */
internal data class CatalogClaims(
    val catalogModelName: String,
    val catalogImageUrl: String,
    val catalogProductUrl: String,
    val catalogDriverUrl: String,
    val catalogSource: String,
    val catalogResolvedAt: Long,
    val deviceImageHint: String,
    val compatibilityNotes: String,
    val smartRecommendation: String
)

/**
 * savePrinter keeps a stored value whenever the incoming one is blank (printer.X.ifBlank { currentByIp?.X }). That is
 * right for a field the caller simply did not know. It is wrong for a row whose catalog claims were just withdrawn:
 * there, blank means the claim is gone, and the blank-means-unknown rule would put the stale name, links and image hint
 * back on the row being saved, so the clear would never reach the database.
 *
 * [cleared] comes from PrinterDevice.catalogClaimsCleared, which only clearStaleLocalCatalogClaims sets, on the
 * in-memory row the resolver hands back, so it cannot be confused with a discovery row that never carried a claim. It
 * is a parameter rather than a read of [incoming] because a data class copy() does not carry that property, and the
 * merge has to be told, not guess. For a cleared row the incoming values win; every other row keeps the old merge.
 */
internal fun mergeCatalogClaims(
    incoming: PrinterDevice,
    stored: PrinterDevice?,
    cleared: Boolean,
    defaultNotes: () -> String,
    defaultRecommendation: () -> String
): CatalogClaims {
    if (cleared) {
        return CatalogClaims(
            catalogModelName = incoming.catalogModelName,
            catalogImageUrl = incoming.catalogImageUrl,
            catalogProductUrl = incoming.catalogProductUrl,
            catalogDriverUrl = incoming.catalogDriverUrl,
            catalogSource = incoming.catalogSource.ifBlank { UNRESOLVED_SOURCE },
            catalogResolvedAt = incoming.catalogResolvedAt,
            deviceImageHint = incoming.deviceImageHint,
            compatibilityNotes = incoming.compatibilityNotes.ifBlank(defaultNotes),
            smartRecommendation = incoming.smartRecommendation.ifBlank(defaultRecommendation)
        )
    }
    return CatalogClaims(
        catalogModelName = incoming.catalogModelName.ifBlank { stored?.catalogModelName.orEmpty() },
        catalogImageUrl = incoming.catalogImageUrl.ifBlank { stored?.catalogImageUrl.orEmpty() },
        catalogProductUrl = incoming.catalogProductUrl.ifBlank { stored?.catalogProductUrl.orEmpty() },
        catalogDriverUrl = incoming.catalogDriverUrl.ifBlank { stored?.catalogDriverUrl.orEmpty() },
        catalogSource = incoming.catalogSource.ifBlank { stored?.catalogSource.orEmpty().ifBlank { UNRESOLVED_SOURCE } },
        catalogResolvedAt = maxOf(incoming.catalogResolvedAt, stored?.catalogResolvedAt ?: 0L),
        deviceImageHint = incoming.deviceImageHint.ifBlank { stored?.deviceImageHint.orEmpty() },
        compatibilityNotes = incoming.compatibilityNotes.ifBlank { stored?.compatibilityNotes ?: defaultNotes() },
        smartRecommendation = incoming.smartRecommendation.ifBlank { stored?.smartRecommendation ?: defaultRecommendation() }
    )
}
