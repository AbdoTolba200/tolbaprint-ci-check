package com.mtolba.printerhubpro.printing

import kotlin.math.max

/**
 * Honest cost model for the optional cost-estimation feature (spec §18).
 *
 * No default currency or price is invented: a result is emitted only when a
 * user-defined paper/page price exists. Toner/ink data can refine the estimate
 * when real consumption telemetry and a user price-per-percent are available.
 */
object PrintCostEstimator {
    enum class Basis { ACTUAL, ESTIMATED, USER_DEFINED }

    data class Input(
        val pages: Int,
        val copies: Int,
        val colorPages: Int = 0,
        val paperCostPerSheet: Double? = null,
        val pageCost: Double? = null,
        val colorSurchargePerPage: Double? = null,
        val tonerCostPerPercent: Double? = null,
        val measuredTonerPercentPerPage: Double? = null,
        val actualConsumptionMeasured: Boolean = false,
        val currency: String = ""
    )

    data class Result(
        val currency: String,
        val sheets: Int,
        val total: Double,
        val basis: Basis,
        val breakdown: Map<String, Double>,
        val explanation: String
    )

    fun estimate(input: Input): Result? {
        val pages = input.pages.coerceAtLeast(0)
        val copies = input.copies.coerceIn(1, 999)
        val sheets = pages * copies
        val colorPages = input.colorPages.coerceIn(0, pages) * copies
        val paper = input.paperCostPerSheet?.takeIf { it >= 0.0 }?.let { it * sheets } ?: 0.0
        val base = input.pageCost?.takeIf { it >= 0.0 }?.let { it * sheets } ?: 0.0
        val color = input.colorSurchargePerPage?.takeIf { it >= 0.0 }?.let { it * colorPages } ?: 0.0
        val toner = if (input.tonerCostPerPercent != null && input.measuredTonerPercentPerPage != null) {
            val price = input.tonerCostPerPercent.takeIf { it >= 0.0 } ?: return null
            val usage = input.measuredTonerPercentPerPage.takeIf { it >= 0.0 } ?: return null
            price * usage * sheets
        } else 0.0
        if (input.paperCostPerSheet == null && input.pageCost == null &&
            input.colorSurchargePerPage == null && toner == 0.0) return null
        val basis = when {
            input.actualConsumptionMeasured && toner > 0.0 -> Basis.ACTUAL
            input.tonerCostPerPercent != null && input.measuredTonerPercentPerPage != null -> Basis.ESTIMATED
            input.paperCostPerSheet != null || input.pageCost != null || input.colorSurchargePerPage != null -> Basis.USER_DEFINED
            else -> Basis.ESTIMATED
        }
        val breakdown = linkedMapOf<String, Double>()
        if (paper > 0.0) breakdown["paper"] = paper
        if (base > 0.0) breakdown["page"] = base
        if (color > 0.0) breakdown["color"] = color
        if (toner > 0.0) breakdown["toner"] = toner
        return Result(
            currency = input.currency.trim(),
            sheets = sheets,
            total = max(0.0, paper + base + color + toner),
            basis = basis,
            breakdown = breakdown,
            explanation = when (basis) {
                Basis.ACTUAL -> "Actual cost from measured consumption."
                Basis.ESTIMATED -> "Estimated cost; actual output may differ."
                Basis.USER_DEFINED -> "User-defined price model; not a printer-confirmed cost."
            }
        )
    }
}
