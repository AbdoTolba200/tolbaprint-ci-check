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
        /** Colour impressions in ONE copy. null = unknown, which makes the colour cost incomplete. */
        val colorPages: Int? = null,
        /** Physical sheets from the engine (duplex and odd pages counted). null = unknown. */
        val sheets: Int? = null,
        val paperCostPerSheet: Double? = null,
        /** 18.1: the paper type of the job (e.g. "Glossy"); used only to pick a user-entered price below. */
        val paperType: String? = null,
        /** 18.1: user-entered price per sheet by paper type. A type with no entry falls back to [paperCostPerSheet]. */
        val paperCostByType: Map<String, Double> = emptyMap(),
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
        val explanation: String,
        /** Cost parts that could not be computed ("paper", "color"). Non-empty means total is a lower bound. */
        val incomplete: List<String> = emptyList()
    )

    private fun badPrice(value: Double?): Boolean = value != null && (!value.isFinite() || value < 0.0)

    fun estimate(input: Input): Result? {
        // Unknown or invalid inputs give no estimate. A silent clamp (copies 0 -> 1, 5000 -> 999) or a
        // negative or NaN price read as "free" presents a made-up total.
        if (input.pages <= 0 || input.copies !in 1..999) return null
        if (input.currency.isBlank()) return null
        if (listOf(
                input.paperCostPerSheet, input.pageCost, input.colorSurchargePerPage,
                input.tonerCostPerPercent, input.measuredTonerPercentPerPage
            ).plus(input.paperCostByType.values).any(::badPrice)
        ) return null
        // 18.1: the price for this job's paper type when the user entered one, otherwise the generic
        // price. Another type's price is never borrowed.
        val sheetPrice: Double? = input.paperType
            ?.let { type -> input.paperCostByType.entries.firstOrNull { it.key.equals(type.trim(), ignoreCase = true) }?.value }
            ?: input.paperCostPerSheet
        val pages = input.pages
        val copies = input.copies
        // Impressions: right for per-page prices, wrong for paper (duplex puts two on a sheet).
        val impressions = pages.toLong() * copies
        val incomplete = mutableListOf<String>()
        val sheets = input.sheets?.takeIf { it > 0 }
        val paper = when {
            sheetPrice == null -> 0.0
            sheets == null -> { incomplete += "paper"; 0.0 }
            else -> sheetPrice * sheets
        }
        val base = input.pageCost?.let { it * impressions } ?: 0.0
        val color = when {
            input.colorSurchargePerPage == null -> 0.0
            input.colorPages == null -> { incomplete += "color"; 0.0 }
            else -> input.colorSurchargePerPage * (input.colorPages.coerceIn(0, pages).toLong() * copies)
        }
        val toner = if (input.tonerCostPerPercent != null && input.measuredTonerPercentPerPage != null) {
            input.tonerCostPerPercent * input.measuredTonerPercentPerPage * impressions
        } else 0.0
        if (sheetPrice == null && input.pageCost == null &&
            input.colorSurchargePerPage == null && toner == 0.0) return null
        val total = paper + base + color + toner
        // A total with nothing computable in it is not an estimate.
        if (!total.isFinite() || (total <= 0.0 && incomplete.isNotEmpty())) return null
        val basis = when {
            // ACTUAL only when nothing in the total is a user-entered price.
            input.actualConsumptionMeasured && toner > 0.0 && paper == 0.0 && base == 0.0 && color == 0.0 -> Basis.ACTUAL
            input.tonerCostPerPercent != null && input.measuredTonerPercentPerPage != null -> Basis.ESTIMATED
            sheetPrice != null || input.pageCost != null || input.colorSurchargePerPage != null -> Basis.USER_DEFINED
            else -> Basis.ESTIMATED
        }
        val breakdown = linkedMapOf<String, Double>()
        if (paper > 0.0) breakdown["paper"] = paper
        if (base > 0.0) breakdown["page"] = base
        if (color > 0.0) breakdown["color"] = color
        if (toner > 0.0) breakdown["toner"] = toner
        return Result(
            currency = input.currency.trim(),
            sheets = sheets ?: 0,
            total = max(0.0, total),
            basis = basis,
            breakdown = breakdown,
            incomplete = incomplete.toList(),
            explanation = when (basis) {
                Basis.ACTUAL -> "Actual cost from measured consumption."
                Basis.ESTIMATED -> "Estimated cost; actual output may differ."
                Basis.USER_DEFINED -> "User-defined price model; not a printer-confirmed cost."
            }
        )
    }
}
