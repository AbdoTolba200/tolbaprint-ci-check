package com.mtolba.printerhubpro.printing

/**
 * Batch 5 of slice B5: rows 34.16, 34.25, 29.8, 32.1 and 33.1. Pure Kotlin, no I/O.
 * Written, not compiled, not run.
 */

/** 34.16: the alternatives side by side, on ink, paper, time and cost. Unknown stays unknown. */
object PrintAlternativeComparison {
    data class Row(
        val printerId: String,
        val displayName: String,
        val score: Double,
        /** Worst verdict across the ink/toner channels the job needs; UNKNOWN when nothing was forecast. */
        val inkVerdict: PrintSupplyForecast.Verdict,
        val paperVerdict: PrintSupplyForecast.Verdict,
        /** Printer's own queue estimate in ms (30.7); null = nobody estimated it. */
        val waitMs: Long?,
        /** Cost total in [costCurrency]; null = not computable. */
        val cost: Double?,
        val costCurrency: String?,
        val costIncomplete: Boolean
    )

    data class Comparison(val rows: List<Row>, val rejected: List<String>, val summaryAr: List<String>)

    fun compare(
        needs: JobNeeds,
        printers: List<PrinterSnapshot>,
        policy: DecisionPolicy = DecisionPolicy(),
        printerModels: Map<String, String> = emptyMap(),
        assumptions: PrintSupplyForecast.Assumptions = PrintSupplyForecast.Assumptions(),
        costInputs: Map<String, PrintCostEstimator.Input> = emptyMap()
    ): Comparison {
        val decision = PrintDecisionEngine.decide(needs, printers, policy)
        val rows = decision.eligible.mapNotNull { eval ->
            val snap = printers.firstOrNull { it.printerId == eval.printerId } ?: return@mapNotNull null
            val f = PrintSupplyForecast.forecast(needs, snap, printerModels[snap.printerId], null, assumptions)
            val cost = costInputs[snap.printerId]?.let { PrintCostEstimator.estimate(it) }
            Row(
                printerId = snap.printerId,
                displayName = snap.displayName,
                score = eval.score,
                inkVerdict = worst(f.supplies.filter { it.required }.map { it.verdict }),
                paperVerdict = f.paper.verdict,
                waitMs = snap.expectedRemainingMs,
                cost = cost?.total,
                costCurrency = cost?.currency,
                costIncomplete = cost?.incomplete?.isNotEmpty() == true
            )
        }
        val rejected = decision.rejected.map { r ->
            "${r.displayName}: ${r.blockers.joinToString("؛ ") { it.textAr }}"
        }
        val summary = rows.map { r ->
            "${r.displayName}: حبر ${r.inkVerdict}، ورق ${r.paperVerdict}، انتظار " +
                (r.waitMs?.let { "${it / 60000} د" } ?: "غير معروف") + "، تكلفة " +
                (r.cost?.let { "$it ${r.costCurrency ?: ""}".trim() } ?: "غير معروفة")
        }
        return Comparison(rows, rejected, summary)
    }

    private fun worst(v: List<PrintSupplyForecast.Verdict>): PrintSupplyForecast.Verdict = when {
        v.isEmpty() -> PrintSupplyForecast.Verdict.UNKNOWN
        v.any { it == PrintSupplyForecast.Verdict.MAY_NOT_BE_ENOUGH } -> PrintSupplyForecast.Verdict.MAY_NOT_BE_ENOUGH
        v.any { it == PrintSupplyForecast.Verdict.UNKNOWN } -> PrintSupplyForecast.Verdict.UNKNOWN
        else -> PrintSupplyForecast.Verdict.ENOUGH
    }
}

/** 34.25: the approval and the alternate printer go into the recovery audit, as lines. */
object PrintRecoveryAudit {
    enum class Approval { NOT_ASKED, GRANTED, DECLINED }

    fun record(
        plan: PrintRecoveryPlanner.Plan,
        cause: String?,
        approval: Approval,
        alternatePrinterId: String? = plan.targetPrinterId
    ): PrintRecoveryPlanner.Plan = plan.copy(
        audit = plan.audit + listOf(
            "cause=${cause?.takeIf { it.isNotBlank() } ?: "unknown"}",
            "userApproval=$approval",
            "alternatePrinter=${alternatePrinterId ?: "none"}"
        )
    )
}

/** 32.1: DocumentNeeds (what the file says) joined to JobNeeds (what the engine decides on). */
object DocumentNeedsBridge {

    /**
     * 32.1: the bridge itself, document needs in, engine needs out. Every one of the four fields
     * lands somewhere named, and nothing is invented on the way:
     *
     *  - `paperSizes` becomes `pageSizes`, and becomes `mediaSize` only when it is a single size.
     *    A mixed or empty list leaves `mediaSize` null, which means "the printer's default", never A4.
     *  - `colourPages` becomes `colorContent`, and stays null when the reader could not count. A
     *    null colour is not "no colour": only a reader that counted zero may say false.
     *  - `duplexRelevant` becomes `wantsDuplex`. It is a document fact, so it overrides [base].
     *  - `pagesUnknown` decides `pages`: unknown means null even when [base] carries a count,
     *    because a number the file could not give is not a number this bridge may keep.
     */
    fun toJobNeeds(needs: DocumentNeeds, base: JobNeeds = JobNeeds()): JobNeeds = base.copy(
        pages = if (needs.pagesUnknown) null else base.pages,
        colorContent = needs.colourPages?.let { it > 0 },
        mediaSize = needs.paperSizes.singleOrNull(),
        pageSizes = needs.paperSizes,
        wantsDuplex = needs.duplexRelevant
    )

    /** What a round trip cannot carry, because [DocumentNeeds] has no field for it. */
    val NOT_CARRIED_BY_DOCUMENT_NEEDS: List<String> = listOf(
        "copies", "mediaType", "quality", "selectedPages", "collate", "orientation",
        "mediaWeightGsm", "finishing", "minDpi", "flipEdge", "fileType", "pageOrientations",
        "marginsMm", "scaling", "scalingPercent"
    )

    /**
     * 32.1: the other direction, and it says what it loses rather than losing it quietly.
     *
     * A boolean cannot become a count. `colorContent = false` is an exact zero colour pages, so it
     * becomes 0. `colorContent = true` means there is colour but the engine was never told how
     * much, so the count is null and the fact is listed in [RoundTrip.lostFromJobNeeds] - the alternative
     * would be inventing "1", and a made-up page count is worse than an absent one.
     *
     * Every other field with no home in [DocumentNeeds] is named in [RoundTrip.lostFromJobNeeds], so a
     * caller can say what the round trip dropped instead of assuming nothing was dropped.
     */
    data class RoundTrip(val needs: DocumentNeeds, val lostFromJobNeeds: List<String>)

    fun toDocumentNeeds(jobNeeds: JobNeeds): RoundTrip {
        val lost = NOT_CARRIED_BY_DOCUMENT_NEEDS.toMutableList()
        val colourPages = when (jobNeeds.colorContent) {
            false -> 0
            true -> {
                // There is colour; how many pages was never stated, so the count stays unknown.
                if ("colourPageCount" !in lost) lost += "colourPageCount"
                null
            }
            null -> null
        }
        return RoundTrip(
            needs = DocumentNeeds(
                paperSizes = jobNeeds.pageSizes.ifEmpty { listOfNotNull(jobNeeds.mediaSize) },
                colourPages = colourPages,
                duplexRelevant = jobNeeds.wantsDuplex,
                pagesUnknown = jobNeeds.pages == null
            ),
            lostFromJobNeeds = lost
        )
    }

    fun toJobNeeds(facts: DocumentFacts, base: JobNeeds = JobNeeds()): JobNeeds {
        val d = DocumentJobPlanner.needsOf(facts)
        val pages = facts.totalPages?.takeIf { it > 0 }
        return base.copy(
            pages = base.pages ?: pages,
            // Colour is known only when the reader counted; null stays null, never "no colour".
            colorContent = base.colorContent ?: d.colourPages?.let { it > 0 },
            // No-sizes rule: a mixed or unknown size leaves mediaSize null (printer default), never A4.
            mediaSize = base.mediaSize ?: d.paperSizes.singleOrNull(),
            pageSizes = if (base.pageSizes.isEmpty()) d.paperSizes else base.pageSizes,
            wantsDuplex = base.wantsDuplex
        )
    }
}

/** 29.8: the confirm sheet (PrintPlan) and the orchestrator's plan as one object. */
object PrintPlanJoin {
    data class Joined(
        val sheet: PrintPlan,
        val orchestrated: PrintOrchestrator.Plan,
        /** Settings the sheet says and the orchestrator contradicts, in the user's terms. */
        val conflicts: List<String>
    )

    fun join(sheet: PrintPlan, orchestrated: PrintOrchestrator.Plan): Joined {
        val conflicts = buildList {
            val chosen = orchestrated.decision.chosenPrinterName
            if (!sheet.printerName.isNullOrBlank() && chosen != null && sheet.printerName != chosen) {
                add("الطابعة في الخطة (${sheet.printerName}) تختلف عن المقررة ($chosen).")
            }
            if (sheet.duplex && !orchestrated.decision.duplex && orchestrated.decision.chosenPrinterId != null) {
                add("الوجهان مطلوب لكن الطابعة المقررة لن تطبعه.")
            }
        }
        return Joined(sheet, orchestrated, conflicts)
    }
}

/**
 * 33.1: queue row data for the UI. Data only; B6 renders it. Every field is a plain value.
 * Field names for B6: jobId, printerId, printerName, state, priority, createdAtMs, startedAtMs,
 * lastProgressAtMs, progressPercent (null = unknown), startsInMs, finishesInMs, estimateConfidence.
 */
data class QueueRowModel(
    val jobId: String,
    val printerId: String,
    val printerName: String?,
    val state: String,
    val priority: String,
    val createdAtMs: Long?,
    val startedAtMs: Long?,
    val lastProgressAtMs: Long?,
    val progressPercent: Int?,
    val startsInMs: Long?,
    val finishesInMs: Long?,
    val estimateConfidence: String
) {
    companion object {
        fun of(
            job: QueuedJob,
            printerName: String?,
            completedUnits: Int?,
            totalUnits: Int?,
            wait: PrintQueueScheduler.WaitEstimate?
        ): QueueRowModel = QueueRowModel(
            jobId = job.id,
            printerId = job.printerId,
            printerName = printerName,
            state = job.state.name,
            priority = job.priority.name,
            createdAtMs = job.enqueuedAtMs,
            startedAtMs = job.startedAtMs,
            lastProgressAtMs = job.lastProgressAtMs,
            progressPercent = if (completedUnits != null && totalUnits != null && totalUnits > 0)
                (completedUnits.coerceIn(0, totalUnits) * 100 / totalUnits) else null,
            startsInMs = wait?.startsInMs,
            finishesInMs = wait?.finishesInMs,
            estimateConfidence = (wait?.confidence ?: FactConfidence.UNKNOWN).name
        )
    }
}
