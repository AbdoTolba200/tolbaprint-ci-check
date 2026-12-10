package com.mtolba.printerhubpro.printing

/**
 * Spec §29 and §30: the orchestrator that turns a document's needs and every known printer into one
 * print plan, with the reasons written down.
 *
 * [PrintDecisionEngine] scores and filters; this decides what the app does with that answer. Three
 * rules shape it, and each is a test:
 *
 *  - the default printer is never used because it is the default (30.1): it is used because it won
 *    the evaluation, and if it did not win it is not chosen;
 *  - a printer or setting the user picked is never silently replaced (29.1, 30.6). If the user's
 *    choice is still valid the plan keeps it and says what the evaluation preferred; if it is not
 *    valid the plan stops and shows why instead of choosing for them;
 *  - automatic movement happens only under the user's own policy, and never when the plan already
 *    needs confirmation (30.9).
 *
 * Pure Kotlin: no Android, no I/O, no sending. The result is a plan plus its evidence, so the same
 * inputs can be stored with the job and read back later (29.11).
 */
object PrintOrchestrator {

    /** Why this printer ended up in the plan. */
    enum class Selection {
        /** The evaluation produced a clear winner and no user choice competed with it. */
        AUTO_CLEAR_WINNER,
        /** The user picked this printer and it is still valid. */
        USER_CHOICE,
        /** Nothing can be chosen without the user: no eligible printer, a tie, or an invalid choice. */
        NEEDS_USER
    }

    /** One eligible printer that did not win, and the reason in the user's terms. */
    data class Alternative(
        val printerId: String,
        val displayName: String,
        val score: Double,
        val whyNotChosen: String,
        /** 30.8: the printer's own wait estimate, when it reported one. null is unknown, never "no wait". */
        val estimatedWaitMs: Long? = null,
        /** 30.8: the printer is processing or has jobs waiting. */
        val busy: Boolean = false
    )

    /** 30.11: a group of printers used as shared capacity, each keeping its own identity and state. */
    data class Pool(val id: String, val members: List<PrinterSnapshot>)

    data class Plan(
        val decision: PrintDecision,
        val selection: Selection,
        /** Eligible printers, best first, with their scores. */
        val ranked: List<PrinterEvaluation>,
        val alternatives: List<Alternative>,
        /** What the chosen printer is estimated to consume, when an estimate is honest. */
        val resources: PrintSupplyForecast.Forecast?,
        val explanation: List<String>,
        /** 29.11: the plan and the facts it was built on, for the record next to the job. */
        val record: List<String>,
        val canSwitchAutomatically: Boolean,
        val warnings: List<Reason>
    )

    /**
     * Builds the plan.
     *
     * [userChosenPrinterId] is what the user tapped, if anything. It is honoured when that printer is
     * still eligible, and it is never quietly swapped for the evaluation's favourite.
     */
    fun plan(
        needs: JobNeeds,
        printers: List<PrinterSnapshot>,
        policy: DecisionPolicy = DecisionPolicy(),
        userChosenPrinterId: String? = null,
        printerModels: Map<String, String> = emptyMap(),
        forecastAssumptions: PrintSupplyForecast.Assumptions = PrintSupplyForecast.Assumptions()
    ): Plan {
        val decision = PrintDecisionEngine.decide(needs, printers, policy)
        val warnings = decision.warnings.toMutableList()

        val chosenByUser = userChosenPrinterId?.let { id -> printers.firstOrNull { it.printerId == id } }
        if (chosenByUser != null && decision.chosenPrinterId != null && chosenByUser.printerId != decision.chosenPrinterId) {
            warnings += Reason(
                "USER_CHOICE_DIFFERS",
                "اختيارك ${chosenByUser.displayName}؛ التقييم كان يفضّل ${decision.chosenPrinterName ?: "طابعة أخرى"}.",
                null,
                textEn = "Your choice is ${chosenByUser.displayName}; the evaluation preferred ${decision.chosenPrinterName ?: "another printer"}."
            )
        }

        val ranked = decision.eligible
        val alternatives = ranked.drop(1).map { evaluation ->
            Alternative(
                printerId = evaluation.printerId,
                displayName = evaluation.displayName,
                score = evaluation.score,
                whyNotChosen = evaluation.reasons.firstOrNull()?.textAr ?: "درجة أقل من الطابعة المختارة.",
                estimatedWaitMs = printers.firstOrNull { it.printerId == evaluation.printerId }?.expectedRemainingMs,
                busy = printers.firstOrNull { it.printerId == evaluation.printerId }?.let { p ->
                    p.operationalState.trim().uppercase() in setOf("PROCESSING", "BUSY") || (p.queuedJobs ?: 0) > 0
                } ?: false
            )
        }

        // The printer the plan actually uses: the user's choice when it survived the hard constraints,
        // otherwise the evaluation's winner.
        val chosenSnapshot = when {
            chosenByUser != null && ranked.any { it.printerId == chosenByUser.printerId } -> chosenByUser
            else -> printers.firstOrNull { it.printerId == decision.chosenPrinterId }
        }

        if (chosenByUser != null && ranked.none { it.printerId == chosenByUser.printerId }) {
            val blockers = decision.rejected.firstOrNull { it.printerId == chosenByUser.printerId }?.blockers
            warnings += Reason(
                "USER_CHOICE_INVALID",
                "الطابعة التي اخترتها لم تعد صالحة: " +
                    (blockers?.joinToString("؛ ") { it.textAr } ?: "لم تعد من الطابعات المؤهلة."),
                null,
                textEn = "The printer you chose is no longer valid: " + (blockers?.joinToString("; ") { it.textEn } ?: "it is no longer one of the eligible printers.")
            )
        }

        val selection = when {
            chosenSnapshot == null -> Selection.NEEDS_USER
            chosenByUser != null && chosenSnapshot.printerId == chosenByUser.printerId -> Selection.USER_CHOICE
            // The user asked for a printer that cannot take this job: ask them, never swap it silently.
            chosenByUser != null -> Selection.NEEDS_USER
            !decision.autoPickAllowed || decision.needsUserConfirmation -> Selection.NEEDS_USER
            else -> Selection.AUTO_CLEAR_WINNER
        }

        val effectiveDecision = if (chosenSnapshot != null && chosenSnapshot.printerId != decision.chosenPrinterId) {
            // The user kept a valid printer the evaluation did not prefer: re-plan that printer alone so
            // the tray and settings in the plan belong to the printer that will print, not to another one.
            PrintDecisionEngine.decide(needs, listOf(chosenSnapshot), policy)
        } else {
            decision
        }

        val resources = chosenSnapshot?.let { snapshot ->
            PrintSupplyForecast.forecast(
                needs = needs,
                snapshot = snapshot,
                printerModel = printerModels[snapshot.printerId],
                chosenTrayId = effectiveDecision.tray.trayId,
                assumptions = forecastAssumptions
            )
        }

        val explanation = buildList {
            addAll(effectiveDecision.explanation)
            when (selection) {
                Selection.USER_CHOICE -> add("الطابعة التي اخترتها صالحة لهذه المهمة، فبقيت كما هي.")
                Selection.AUTO_CLEAR_WINNER -> add("اخترتها لأنها الأعلى تقييمًا بين الطابعات المؤهلة.")
                Selection.NEEDS_USER -> add("تحتاج اختيارك: التقييم لم يحسم الأمر أو أن الاختيار غير صالح الآن.")
            }
            alternatives.take(2).forEach { add("بديل: ${it.displayName} (${it.score}) - ${it.whyNotChosen}") }
            resources?.let { forecast ->
                if (forecast.verdict == PrintSupplyForecast.Verdict.MAY_NOT_BE_ENOUGH) {
                    add("تقدير: قد لا تكفي المستهلكات أو الورق لهذه المهمة.")
                }
            }
        }

        val record = buildList {
            add("plan: needs(pages=${needs.pages ?: "?"}, copies=${needs.copies}, color=${needs.colorContent ?: "?"}, duplex=${needs.wantsDuplex}, size=${needs.mediaSize ?: "?"}, orientation=${needs.orientation ?: "?"}, pageSizes=${needs.pageSizes.joinToString("/").ifEmpty { "?" }}, collate=${needs.collate ?: "?"}, finishing=${needs.finishing ?: "-"}, weight=${needs.mediaWeightGsm ?: "-"})")
            addAll(effectiveDecision.snapshotFacts)
            add("selection=$selection chosen=${chosenSnapshot?.printerId ?: "none"} ranked=${ranked.joinToString(",") { "${it.printerId}:${it.score}" }}")
            add("alternatives=${alternatives.joinToString(",") { it.printerId }}")
            add("confidence=${effectiveDecision.confidence}")
        }

        return Plan(
            decision = effectiveDecision,
            selection = selection,
            ranked = ranked,
            alternatives = alternatives,
            resources = resources,
            explanation = explanation,
            record = record,
            canSwitchAutomatically = policy.allowAutoSwitchWhenBusy &&
                selection != Selection.NEEDS_USER &&
                !effectiveDecision.needsUserConfirmation,
            warnings = warnings
        )
    }

    // 30.6 lives in [plan], not in a separate override call: a user choice that passed the hard
    // constraints becomes Selection.USER_CHOICE and the difference from the evaluation's favourite is
    // stated (USER_CHOICE_DIFFERS); a choice that did not pass is never swapped silently, it becomes
    // Selection.NEEDS_USER with the blockers named (USER_CHOICE_INVALID). A second function returning
    // allowed/refused for the same question had no production caller, so it was a second truth about
    // the same decision rather than the one the app acts on. The send path deliberately does not
    // re-refuse eligibility either: a printer that went offline fails at the transport and records the
    // failure (see PrintDecisionRevalidation.compareSend).

    /**
     * 30.9: a plan may move a job to another printer on its own only when the user chose that policy
     * AND the journal shows the job was prepared and never sent. No journal entry is not "never
     * sent": it is unknown, so it stays with the user. Returns null when moving is allowed, or the
     * reason it is not.
     */
    fun mayMoveAutomatically(plan: Plan, journal: JobCheckpointJournal, key: String): Reason? {
        if (!plan.canSwitchAutomatically) {
            return Reason("AUTO_SWITCH_NOT_ALLOWED", "لم تختر سياسة التحويل التلقائي أو الخطة تحتاج قرارك.", null, textEn = "Automatic switching is not the chosen policy, or the plan needs your decision.")
        }
        val checkpoint = journal.get(key)
            ?: return Reason("JOB_NOT_RECORDED", "لا سجل لهذه المهمة، فلا أستطيع التأكد أنها لم تُرسل.", null, textEn = "There is no record of this job, so I cannot confirm it was not sent.")
        if (checkpoint.stage != CheckpointStage.PREPARED) {
            return Reason(
                "JOB_ALREADY_SENT",
                "المهمة وصلت مرحلة ${checkpoint.stage.name}؛ قد تكون طُبعت أو تُطبع الآن، فلا تحويل تلقائي.",
                null,
                textEn = "The job reached the ${checkpoint.stage.name} stage; it may have printed or be printing now, so there is no automatic switch."
            )
        }
        return null
    }

    /** 30.11: the pool as shared capacity, with each member still its own printer. */
    fun pool(id: String, printers: List<PrinterSnapshot>): Pool = Pool(id, printers)

    /**
     * 30.11: which pool members could take this job, without merging them into one device. The answer
     * keeps every member's own identity and its own blockers.
     */
    fun poolCandidates(pool: Pool, needs: JobNeeds, policy: DecisionPolicy = DecisionPolicy()): List<PrinterEvaluation> =
        PrintDecisionEngine.decide(needs, pool.members, policy).let { it.eligible + it.rejected }
}
