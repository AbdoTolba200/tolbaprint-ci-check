package com.mtolba.printerhubpro.printing

/**
 * Spec §31.2: what a job will consume, said as an estimate and never as a reading.
 *
 * The printer reports a level; it does not report "this job needs 12 percent". Anything this object
 * derives is arithmetic on a rated figure for a named model, with its assumptions written down, and
 * it is labelled ESTIMATED. When the model is unknown, or the rated figure belongs to a different
 * model, there is no estimate at all: the answer is UNKNOWN, because a number invented from a
 * similar model name is worse than no number.
 */
object PrintSupplyForecast {

    enum class Verdict { ENOUGH, MAY_NOT_BE_ENOUGH, UNKNOWN }

    /**
     * The figures an estimate is built from.
     *
     * [ratedYieldPages] and [ratedYieldModel] travel together: a yield figure is only meaningful for
     * the exact model it was published for. [allowMonochromeFallback] is the user's policy, not a
     * decision this object makes on its own.
     */
    data class Assumptions(
        val ratedYieldPages: Int? = null,
        val ratedYieldModel: String? = null,
        val trayCapacitySheets: Int? = null,
        val allowMonochromeFallback: Boolean = false,
        /**
         * 31.12: the installed options the yield figure was published for (a duplex unit, a finisher...).
         * null means the figure names none, which is not the same as "matches": nothing is checked then.
         */
        val ratedAccessories: Set<String>? = null
    )

    /**
     * 31.12: whether the installed options were checked, and what the check said.
     *
     * [NOT_CHECKED] is a first-class answer on purpose. It means one side never named its options, so
     * there was nothing to compare, and it must never be read as a match.
     */
    enum class AccessoriesCheck { MATCH, MISMATCH, NOT_CHECKED }

    data class SupplyForecast(
        val channel: String,
        val kind: SupplyKind,
        /** What the printer reported. Null means it did not report this channel. */
        val reportedPercent: Int?,
        /** An estimate, never a measurement. Null when no honest estimate exists. */
        val estimatedPagesRemaining: Int?,
        val verdict: Verdict,
        val confidence: FactConfidence,
        /** Whether this job actually depends on this consumable. */
        val required: Boolean
    )

    data class PaperForecast(
        val trayId: String?,
        val trayName: String?,
        val reportedPercent: Int?,
        val estimatedSheetsRemaining: Int?,
        val verdict: Verdict,
        val confidence: FactConfidence
    )

    data class Forecast(
        val pagesToPrint: Int?,
        val supplies: List<SupplyForecast>,
        val paper: PaperForecast,
        val verdict: Verdict,
        val warnings: List<Reason>,
        val monochromeSuggestion: Reason?,
        val assumptions: List<String>,
        /** 31.12: what the installed-options check said. NOT_CHECKED is not a match. */
        val accessoriesCheck: AccessoriesCheck = AccessoriesCheck.NOT_CHECKED
    )

    /**
     * [printerModel] is the model the printer itself reported. When it is unknown, or when it differs
     * from the model the yield figures belong to, the supply estimate is withheld (31.12).
     */
    fun forecast(
        needs: JobNeeds,
        snapshot: PrinterSnapshot,
        printerModel: String?,
        chosenTrayId: String? = null,
        assumptions: Assumptions = Assumptions()
    ): Forecast {
        val pages = needs.effectivePages
        val modelMatches = ratedYieldApplies(printerModel, assumptions.ratedYieldModel)
        // 31.12: installed options are checked only when both sides name them. A missing list on either
        // side is "not checked", which is reported as such and never counted as agreement.
        val accessoriesCheck = accessoriesVerdict(assumptions.ratedAccessories, snapshot.accessories)
        val yieldApplies = modelMatches && accessoriesCheck != AccessoriesCheck.MISMATCH
        val warnings = mutableListOf<Reason>()
        val notes = mutableListOf<String>()

        notes += "الصفحات المطلوبة: ${pages?.toString() ?: "غير معروفة"}."
        notes += if (yieldApplies) {
            "عائد الخرطوشة المعلن: ${assumptions.ratedYieldPages} صفحة عند تغطية 5%."
        } else if (modelMatches) {
            "لم أستخدم رقم العائد: الخيارات المركبة لا تطابق التي أُعلن عنها الرقم."
        } else {
            "لا يوجد رقم عائد موثوق لهذا الموديل؛ لم أفترض رقمًا من موديل مشابه."
        }
        notes += when (accessoriesCheck) {
            AccessoriesCheck.MATCH -> "الخيارات المركبة: مطابقة للتي أُعلن عنها رقم العائد."
            AccessoriesCheck.MISMATCH -> "الخيارات المركبة مختلفة عن التي أُعلن عنها رقم العائد؛ لم أستخدم الرقم."
            AccessoriesCheck.NOT_CHECKED -> "الخيارات المركبة: لم تُفحص؛ لا قائمة معلنة من الطابعة أو لا قائمة مع رقم العائد."
        }

        val colourJob = needs.colorContent == true
        val supplies = snapshot.supplies.map { supply ->
            forecastSupply(supply, pages, colourJob, yieldApplies, assumptions)
        }

        supplies.forEach { supply ->
            if (supply.verdict == Verdict.MAY_NOT_BE_ENOUGH) {
                warnings += Reason(
                    "SUPPLY_MAY_NOT_LAST_${supply.channel}",
                    "${supply.channel}: المتبقي المقدَّر ${supply.estimatedPagesRemaining ?: "؟"} صفحة، " +
                        "والمهمة تحتاج ${pages ?: "؟"}. تقدير لا قراءة.",
                    "estimate",
                    textEn = "${supply.channel}: an estimated ${supply.estimatedPagesRemaining ?: "?"} pages left, and the job needs ${pages ?: "?"}. An estimate, not a reading."
                )
            }
            if (supply.reportedPercent == null) {
                warnings += Reason(
                    "SUPPLY_UNREPORTED_${supply.channel}",
                    "${supply.channel}: الطابعة لم تبلغ عن مستواه.",
                    null,
                    textEn = "${supply.channel}: the printer did not report its level."
                )
            }
        }

        val paper = forecastPaper(snapshot, chosenTrayId, pages, assumptions)
        if (paper.verdict == Verdict.MAY_NOT_BE_ENOUGH) {
            warnings += Reason(
                "PAPER_MAY_NOT_LAST",
                "${paper.trayName ?: "الدرج"}: المتبقي المقدَّر ${paper.estimatedSheetsRemaining ?: "؟"} ورقة، " +
                    "والمهمة تحتاج ${pages ?: "؟"}.",
                "estimate",
                textEn = "${paper.trayName ?: "Tray"}: an estimated ${paper.estimatedSheetsRemaining ?: "?"} sheets left, and the job needs ${pages ?: "?"}."
            )
        }

        val colourShort = supplies.any {
            it.verdict == Verdict.MAY_NOT_BE_ENOUGH &&
            (it.kind == SupplyKind.INK || it.kind == SupplyKind.TONER) &&
            !isBlackChannel(it.channel)
        }
        // 31.11: the suggestion is only made when the document can survive without colour and the
        // user's policy allows it. Otherwise it is not a suggestion, it is a silent change.
        val monochromeSuggestion = if (colourJob && colourShort && assumptions.allowMonochromeFallback) {
            Reason(
                "MONO_FALLBACK",
                "لون واحد أو أكثر قد لا يكفي هذه المهمة. يمكن الطباعة بالأبيض والأسود إن كان المحتوى يسمح.",
                "estimate",
                textEn = "One or more colours may not be enough for this job. It can be printed in black and white if the content allows it."
            )
        } else {
            null
        }

        val required = supplies.filter { it.required }
        val verdict = when {
            pages == null -> Verdict.UNKNOWN
            required.any { it.verdict == Verdict.MAY_NOT_BE_ENOUGH } ||
                paper.verdict == Verdict.MAY_NOT_BE_ENOUGH -> Verdict.MAY_NOT_BE_ENOUGH
            required.isEmpty() || required.any { it.verdict == Verdict.UNKNOWN } ||
                paper.verdict == Verdict.UNKNOWN -> Verdict.UNKNOWN
            else -> Verdict.ENOUGH
        }

        return Forecast(
            pagesToPrint = pages,
            supplies = supplies,
            paper = paper,
            verdict = verdict,
            warnings = warnings,
            monochromeSuggestion = monochromeSuggestion,
            assumptions = notes,
            accessoriesCheck = accessoriesCheck
        )
    }

    private fun forecastSupply(
        supply: ReportedSupply,
        pages: Int?,
        colourJob: Boolean,
        yieldApplies: Boolean,
        assumptions: Assumptions
    ): SupplyForecast {
        val level = supply.levelPercent
        val needed = pages != null && (colourJob || isBlackChannel(supply.channel) || !isInk(supply))
        val yieldPages = assumptions.ratedYieldPages
        val remaining = if (level != null && yieldPages != null && yieldApplies && yieldPages > 0) {
            (level.toLong() * yieldPages / 100L).toInt()
        } else {
            null
        }
        val verdict = when {
            !needed || remaining == null || pages == null -> Verdict.UNKNOWN
            remaining >= pages -> Verdict.ENOUGH
            else -> Verdict.MAY_NOT_BE_ENOUGH
        }
        return SupplyForecast(
            channel = supply.channel,
            kind = supply.kind,
            reportedPercent = level,
            estimatedPagesRemaining = remaining,
            verdict = verdict,
            confidence = if (remaining != null) FactConfidence.ESTIMATED else FactConfidence.UNKNOWN,
            required = needed
        )
    }

    private fun forecastPaper(
        snapshot: PrinterSnapshot,
        chosenTrayId: String?,
        pages: Int?,
        assumptions: Assumptions
    ): PaperForecast {
        // Do not estimate another tray when the selected one disappeared. With several unselected
        // trays there is no single capacity/level pair to use honestly.
        val tray = if (chosenTrayId != null) snapshot.trays.firstOrNull { it.id == chosenTrayId }
            else snapshot.trays.singleOrNull()
        if (tray == null) {
            return PaperForecast(null, null, null, null, Verdict.UNKNOWN, FactConfidence.UNKNOWN)
        }
        val level = tray.levelPercent
        val capacity = assumptions.trayCapacitySheets
        val sheets = if (level != null && capacity != null && capacity > 0) {
            (level.toLong() * capacity / 100L).toInt()
        } else {
            null
        }
        val verdict = when {
            sheets == null || pages == null -> Verdict.UNKNOWN
            sheets >= pages -> Verdict.ENOUGH
            else -> Verdict.MAY_NOT_BE_ENOUGH
        }
        return PaperForecast(
            trayId = tray.id,
            trayName = tray.name,
            reportedPercent = level,
            estimatedSheetsRemaining = sheets,
            verdict = verdict,
            confidence = if (sheets != null) FactConfidence.ESTIMATED else FactConfidence.UNKNOWN
        )
    }

    /**
     * 31.12: a yield figure is used only for the exact model it was published for. No model reported
     * by the printer, or a different one, means the figure does not apply.
     */
    private fun ratedYieldApplies(printerModel: String?, ratedModel: String?): Boolean {
        if (ratedModel == null) return false
        if (printerModel == null) return false
        return printerModel.trim().equals(ratedModel.trim(), ignoreCase = true)
    }

    /**
     * 31.12: installed options. Only a list on both sides can be compared, and the comparison is exact:
     * a rated figure for a printer without a finisher does not carry over to one that has it, and the
     * other way round. Order, case and stray spaces are not meaningful, so the sets are normalised first.
     */
    private fun accessoriesVerdict(rated: Set<String>?, reported: List<String>?): AccessoriesCheck {
        if (rated == null || reported == null) return AccessoriesCheck.NOT_CHECKED
        val ratedSet = rated.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        val reportedSet = reported.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        if (ratedSet.isEmpty() || reportedSet.isEmpty()) return AccessoriesCheck.NOT_CHECKED
        return if (ratedSet == reportedSet) AccessoriesCheck.MATCH else AccessoriesCheck.MISMATCH
    }

    private fun isInk(supply: ReportedSupply): Boolean =
        supply.kind == SupplyKind.INK || supply.kind == SupplyKind.TONER

    private fun isBlackChannel(channel: String): Boolean {
        val key = channel.trim().lowercase()
        return key == "k" || key == "black" || key == "bk" || key == "photo black" || key == "photoblack"
    }
}
