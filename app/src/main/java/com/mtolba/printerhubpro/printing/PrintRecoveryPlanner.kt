package com.mtolba.printerhubpro.printing

/**
 * Spec §34: what to do after a job stops part-way.
 *
 * One rule decides everything here. Only a unit the printer confirmed is skipped. A unit that was
 * submitted or accepted but never confirmed may already be on paper, so it is never resent
 * automatically, never counted as printed, and never used to promise a duplicate-free continuation.
 *
 * A "unit" is one side of one sheet of one copy, so a 20 page document printed 5 times with duplex
 * has 100 units and the plan can say exactly which of them are done. Units carry three indexes the
 * spec asks for by name: the copy, the page, and the position in the order the job was sent.
 *
 * Pure Kotlin: no Android, no Room, no clock of its own. The caller supplies the recorded progress
 * and the printer snapshots, so the same plan can be stored next to the job and explained later.
 */
object PrintRecoveryPlanner {

    /**
     * What the evidence says about one unit.
     *
     * [SUBMITTED] and [ACCEPTED] are not progress: they say the app handed the job over and the
     * printer took it, nothing about paper. [CONFIRMED] is the only state that means printed.
     * [FAILED] is a refusal the printer reported for that unit, so the unit did not print.
     */
    enum class UnitState {
        NOT_STARTED,
        SUBMITTED,
        ACCEPTED,
        CONFIRMED,
        FAILED,
        UNKNOWN
    }

    /** How fine the printer's own reporting was, so the plan never claims more than it can see. */
    enum class EvidenceLevel { PAGE, JOB, NONE }

    data class UnitKey(
        val copyIndex: Int,
        val pageIndex: Int,
        val sequenceIndex: Int,
        val side: Int = 1
    ) {
        /**
         * 34.20: a stable id for this unit across retries. It names the unit, not the attempt, so a
         * resend of the same unit carries the same key and the backend can refuse a duplicate.
         */
        fun stableKey(jobId: String): String = "$jobId:$copyIndex:$pageIndex:$side"
    }

    data class UnitProgress(
        val key: UnitKey,
        val state: UnitState,
        /** Where this state came from: an IPP job state, a job sheet, a vendor API, the user. */
        val evidence: String = "",
        val updatedAtMs: Long = 0L,
        /**
         * The submission key this unit came from, never inferred by the planner and never a row id.
         * A record with a different key belongs to another job and cannot authorize this one.
         */
        val originJobId: String? = null
    )

    /** One setting the replacement printer cannot match. [material] means the result would differ. */
    data class Mismatch(
        val setting: String,
        val original: String,
        val replacement: String,
        val material: Boolean
    )

    data class Policy(
        /**
         * 34.18: recovery asks the user by default. Automatic continuation exists only for a user
         * who turned it on, and even then it is refused whenever anything below is unresolved.
         */
        val allowAutoContinue: Boolean = false,
        /**
         * 34.12: a copy that is already half printed on the original printer is not continued on a
         * second one unless the user said that is acceptable. Collation and finishing depend on it.
         */
        val allowSplitAcrossPrinters: Boolean = false,
        /** 34.6: evidence older than this is reported as stale rather than used as current truth. */
        val maxEvidenceAgeMs: Long = 15 * 60 * 1000L
    )

    data class Plan(
        val jobId: String,
        val targetPrinterId: String?,
        val targetPrinterName: String?,
        /** Units that certainly did not print: safe to send. */
        val toResend: List<UnitKey>,
        /** Units the printer confirmed. Never resent. */
        val confirmed: List<UnitKey>,
        /** Units that may already be on paper. Never resent without the user saying so. */
        val unknown: List<UnitKey>,
        val copiesCompleted: Int,
        val copiesUntouched: List<Int>,
        val duplicateRisk: Boolean,
        val needsUserApproval: Boolean,
        val autoContinueAllowed: Boolean,
        val orderPreserved: Boolean,
        val evidenceLevel: EvidenceLevel,
        val evidenceStale: Boolean,
        val mismatches: List<Mismatch>,
        val reasons: List<Reason>,
        /** 34.25: the record of why this plan looks the way it does. */
        val audit: List<String>,
        val idempotencyKeys: List<String>,
        /**
         * 50.45: the printer this job started on, echoed from the planner's own argument.
         *
         * The surface needs it to know whether a plan continues where the job was going or somewhere else, because
         * the clause's sentence - «اطبع الباقي على طابعة أخرى» - is only true in the second case. Default is empty
         * and means "not recorded": a plan that does not carry it must not be read as continuing elsewhere.
         */
        val originalPrinterId: String = "",
        /**
         * 34.14: which sources answered when the evidence was collected ("journal", "printer"). Empty means the
         * plan was built from units handed in directly, with no collection step.
         */
        val evidenceSources: List<String> = emptyList(),
        /** 34.14: what could not be read, in the user's terms, carried from the evidence intake. */
        val evidenceGaps: List<String> = emptyList(),
        /**
         * 34.11: the collation the job asked for, copied from its needs. null means the job did not say,
         * which is not the same as "not collated": the plan echoes, it does not decide.
         */
        val collate: Boolean? = null,
        /**
         * 34.11: the duplex flag the plan was built with, copied from the needs. false is what the planner
         * itself used when the job did not ask for duplex, so the plan states the value its unit count rests on.
         */
        val duplex: Boolean = false,
        /** 34.11: duplex flip direction, "long" or "short" edge. null means the job did not say. */
        val flipEdge: String? = null,
        /**
         * 34.11: the paper sizes the job needs, in the order the reader reported them, copied from the needs.
         * Empty means the job named none - the plan then continues on whatever the target printer holds.
         */
        val paperSizes: List<String> = emptyList()
    )

    /**
     * Builds the recovery plan for a job that stopped.
     *
     * [originalMayStillBeRunning] is true when the app could not confirm that the original job
     * stopped: a timeout, a lost connection, an unreadable job state. In that case nothing is sent
     * anywhere automatically, because the original printer may still be producing pages (34.23).
     */
    /**
     * [jobId] is the job's stable submission key - `checkpoint.idempotencyKey`, the content
     * fingerprint the journal already dedupes on - and not a database row id or a submission trace
     * id. Both of those change when the user retries: `retryJob` re-submits through the normal path
     * with a fresh submission id and creates a new `PrintJob` row. Since [UnitKey.stableKey] bakes
     * this string into the idempotency key of every unit, an identity that moves per attempt would
     * hand a resent page a new key and weaken the duplicate protection 34.20 exists to provide.
     * The row this attempt belongs to stays in the checkpoint as `appJobId`, for logs and support.
     */
    /**
     * [preferredPrinterId] is the printer the user picked for the continuation (50.45). It does not remove any
     * candidate: the original stays in [candidates] so that its own failure is still evaluated and recorded, since
     * why the first printer stopped is half of what he is deciding on. What the preference does is limit which
     * printer may be chosen: the original may only be targeted when it is the pick, and the alternatives are
     * narrowed to the pick, so an unusable pick ends as NO_ALTERNATIVE rather than a substitution. null means he
     * expressed no preference and the plan behaves exactly as before.
     */
    fun plan(
        jobId: String,
        needs: JobNeeds,
        progress: List<UnitProgress>,
        originalPrinterId: String,
        originalMayStillBeRunning: Boolean,
        candidates: List<PrinterSnapshot>,
        policy: Policy = Policy(),
        nowMs: Long = System.currentTimeMillis(),
        preferredPrinterId: String? = null,
        evidenceSources: List<String> = emptyList(),
        evidenceGaps: List<String> = emptyList()
    ): Plan {
        // Foreign records cannot establish either completion or work safe to resend for this job.
        val foreignRecords = progress.any { it.originJobId != null && it.originJobId != jobId }
        val latest = latestPerUnit(progress.filter { it.originJobId == null || it.originJobId == jobId })
        val boundToJob = jobId.isNotBlank() && !foreignRecords && latest.isNotEmpty() &&
            latest.all { it.originJobId == jobId }
        val confirmed = latest.filter { it.state == UnitState.CONFIRMED }
            .map { it.key }.sortedBy { it.sequenceIndex }
        val unknown = latest
            .filter { it.state == UnitState.SUBMITTED || it.state == UnitState.ACCEPTED || it.state == UnitState.UNKNOWN }
            .map { it.key }.sortedBy { it.sequenceIndex }
        val notPrinted = latest
            .filter { it.state == UnitState.NOT_STARTED || it.state == UnitState.FAILED }
            .map { it.key }.sortedBy { it.sequenceIndex }

        val evidenceLevel = evidenceLevelOf(latest)
        val evidenceStale = latest.any { unit ->
            unit.state != UnitState.NOT_STARTED && unit.updatedAtMs > 0L &&
                nowMs - unit.updatedAtMs > policy.maxEvidenceAgeMs
        }

        val pagesPerCopy = needs.pages?.let { total ->
            (needs.selectedPages ?: total).coerceAtLeast(0)
        }
        // JobNeeds.pages counts document pages, each already one printed side. Duplex puts two
        // document pages on a sheet; it does not create a second unit for every document page.
        val unitsPerCopy = pagesPerCopy
        val expectedUnits = unitsPerCopy?.takeIf { it > 0 && needs.copies > 0 }
            ?.toLong()?.times(needs.copies.toLong())
        val completeRecord = expectedUnits != null && expectedUnits == latest.size.toLong() &&
            latest.withIndex().all { (index, unit) ->
                unit.key.sequenceIndex == index && unit.key.copyIndex in 0 until needs.copies &&
                    unit.key.pageIndex in 0 until unitsPerCopy!!
            } && latest.map { it.key.copyIndex to it.key.pageIndex }.distinct().size == latest.size &&
            latest.groupingBy { it.key.copyIndex }.eachCount().let { perCopy ->
                perCopy.size == needs.copies && perCopy.values.all { it == unitsPerCopy }
            }
        val copiesCompleted = if (unitsPerCopy != null && unitsPerCopy > 0) {
            val confirmedPerCopy = confirmed.groupingBy { it.copyIndex }.eachCount()
            (0 until needs.copies.coerceAtLeast(1)).count { copy ->
                (confirmedPerCopy[copy] ?: 0) >= unitsPerCopy
            }
        } else {
            0
        }
        val startedCopies = latest.filter { it.state != UnitState.NOT_STARTED }.map { it.key.copyIndex }.toSet()
        val copiesUntouched = (0 until needs.copies.coerceAtLeast(1)).filter { it !in startedCopies }

        val reasons = mutableListOf<Reason>()
        val original = candidates.firstOrNull { it.printerId == originalPrinterId }
        // 50.45: when he picked a printer, only that printer may be targeted. The original is still evaluated below
        // (its failure belongs in the reasons), it just cannot be chosen, and the alternatives are narrowed to the
        // pick so the planner has no other printer to substitute.
        val others = RecoveryTargetPreference.narrow(
            candidates.filter { it.printerId != originalPrinterId },
            preferredPrinterId
        ) { it.printerId }
        val remainderNeeds = needs.copy(pages = null, selectedPages = null)

        var target: PrinterSnapshot? = null
        var targetNeedsConfirmation = true
        if (originalMayStillBeRunning) {
            reasons += Reason(
                "ORIGINAL_UNCONFIRMED",
                "لم أتأكد أن المهمة الأصلية توقفت؛ قد تكون الطابعة ما زالت تطبع. لن أبدأ استكمالًا تلقائيًا.",
                original?.stateSource
            )
        } else if (original != null) {
            val decision = PrintDecisionEngine.decide(remainderNeeds, listOf(original), DecisionPolicy())
            if (decision.chosenPrinterId != null) {
                // 50.45: the original can print, but he picked a different printer, so it is not targeted. Nothing
                // goes into the reasons for this case: nothing about the original failed.
                if (RecoveryTargetPreference.allows(original.printerId, preferredPrinterId)) {
                    target = original
                    targetNeedsConfirmation = decision.needsUserConfirmation
                }
            } else {
                // Stays in the reasons even when he picked another printer: why the original stopped is not less
                // true for that, and the card would otherwise leave him half the story while he decides.
                reasons += Reason(
                    "ORIGINAL_UNAVAILABLE",
                    "الطابعة الأصلية لا تستطيع الاستكمال الآن: " +
                        decision.rejected.flatMap { it.blockers }.joinToString("؛ ") { it.textAr },
                    original.stateSource
                )
            }
        }

        if (target == null) {
            val decision = PrintDecisionEngine.decide(remainderNeeds, others, DecisionPolicy())
            val alternative = others.firstOrNull { it.printerId == decision.chosenPrinterId }
            if (alternative == null) {
                // 34.16 / 34.25: the printers that were considered and refused are part of the record.
                decision.rejected.forEach { rejected ->
                    reasons += Reason(
                        "ALTERNATIVE_REJECTED_${rejected.printerId}",
                        "${rejected.displayName}: ${rejected.blockers.joinToString("؛ ") { it.textAr }}",
                        null
                    )
                }
                reasons += Reason(
                    "NO_ALTERNATIVE",
                    "لا توجد طابعة بديلة تحقق شروط الاستكمال. المستند لن يُعاد تلقائيًا.",
                    null
                )
            } else {
                target = alternative
                targetNeedsConfirmation = decision.needsUserConfirmation
                reasons += Reason(
                    "ALTERNATIVE_CHOSEN",
                    "الطابعة البديلة: ${alternative.displayName}.",
                    alternative.stateSource
                )
            }
        }

        val targetPrinter = target
        val settingMismatches =
            if (targetPrinter != null) mismatches(needs, targetPrinter) else emptyList<Mismatch>()

        val firstUnit = (notPrinted + unknown).minByOrNull { it.sequenceIndex }
        val splitCopy = firstUnit != null && confirmed.any { unit -> unit.copyIndex == firstUnit.copyIndex }
        val splitAcrossPrinters =
            targetPrinter != null && targetPrinter.printerId != originalPrinterId && splitCopy

        val orderPreserved = isContiguous((notPrinted + unknown).sortedBy { it.sequenceIndex })
        val duplicateRisk = unknown.isNotEmpty()

        val splitNeedsApproval = splitAcrossPrinters && !policy.allowSplitAcrossPrinters
        // 34.18: anything unresolved above stops automatic continuation even when the user enabled it.
        val blockedAutomatically = unknown.isNotEmpty() ||
            !orderPreserved ||
            !completeRecord || !boundToJob ||
            targetNeedsConfirmation ||
            originalMayStillBeRunning ||
            splitNeedsApproval ||
            settingMismatches.any { it.material } ||
            target == null ||
            evidenceStale
        // Asking is the default: without the user's own policy, a clean plan still waits for them.
        val needsApproval = !policy.allowAutoContinue || blockedAutomatically
        val autoAllowed = policy.allowAutoContinue && !blockedAutomatically

        if (!completeRecord || !boundToJob) {
            reasons += Reason(
                "RECOVERY_RECORD_INCOMPLETE",
                "سجل التقدم غير كامل أو غير مرتبط بهذه المهمة؛ لا يمكن الاستكمال تلقائيًا.",
                null
            )
        }
        if (target != null && targetNeedsConfirmation) {
            reasons += Reason(
                "RECOVERY_TARGET_NEEDS_CONFIRMATION",
                "خطة الطابعة المستهدفة تحتاج تأكيدك؛ لن أتجاوز هذا الشرط عند الاستكمال.",
                target.stateSource
            )
        }
        if (!orderPreserved) {
            reasons += Reason(
                "RECOVERY_ORDER_UNCERTAIN",
                "الوحدات المتبقية ليست متتابعة؛ لا يمكن ضمان ترتيب الاستكمال تلقائيًا.",
                null
            )
        }
        if (duplicateRisk) {
            reasons += Reason(
                "UNKNOWN_UNITS",
                unknownUnitsReasonAr(unknown.size),
                null
            )
        }
        if (splitAcrossPrinters) {
            reasons += Reason(
                "COPY_SPLIT",
                "النسخة ${firstUnit?.copyIndex?.plus(1) ?: 0} بدأت على الطابعة الأصلية وتكمل على " +
                    "طابعة أخرى؛ قد يختل الترتيب أو التشطيب.",
                null
            )
        }
        settingMismatches.filter { it.material }.forEach { mismatch ->
            reasons += Reason(
                "SETTING_MISMATCH_${mismatch.setting.uppercase()}",
                "الطابعة البديلة لا تطابق ${mismatch.setting}: الأصلي ${mismatch.original}، " +
                    "البديل ${mismatch.replacement}.",
                null
            )
        }
        if (evidenceStale) {
            reasons += Reason(
                "EVIDENCE_STALE",
                "آخر دليل تقدم أقدم من ${policy.maxEvidenceAgeMs / 60000} دقيقة؛ قد لا يعكس حالة المهمة الآن.",
                null
            )
        }
        if (evidenceLevel != EvidenceLevel.PAGE) {
            reasons += Reason(
                "NO_PAGE_LEVEL_EVIDENCE",
                "الطابعة لم تبلغ عن تقدم على مستوى الصفحة؛ التصنيف مبني على حالة المهمة فقط.",
                null
            )
        }

        val audit = buildList {
            add("job=$jobId original=$originalPrinterId target=${targetPrinter?.printerId ?: "none"}")
            add("evidence=$evidenceLevel stale=$evidenceStale units=${latest.size}")
            add("confirmed=${confirmed.size} unknown=${unknown.size} notPrinted=${notPrinted.size}")
            add("copiesCompleted=$copiesCompleted copiesUntouched=${copiesUntouched.joinToString(",")}")
            add("splitAcrossPrinters=$splitAcrossPrinters orderPreserved=$orderPreserved duplicateRisk=$duplicateRisk")
            add("mismatches=${settingMismatches.joinToString("; ") { "${it.setting}:${it.material}" }}")
            add("approval=$needsApproval auto=$autoAllowed")
            add("alternatePrinter=${alternatePrinterIdOf(originalPrinterId, targetPrinter?.printerId)}")
            if (evidenceSources.isNotEmpty()) add("evidenceSources=${evidenceSources.joinToString(",")}")
            evidenceGaps.forEach { add("evidenceGap=$it") }
        }

        return Plan(
            jobId = jobId,
            originalPrinterId = originalPrinterId,
            targetPrinterId = targetPrinter?.printerId,
            targetPrinterName = targetPrinter?.displayName,
            toResend = notPrinted,
            confirmed = confirmed,
            unknown = unknown,
            copiesCompleted = copiesCompleted,
            copiesUntouched = copiesUntouched,
            duplicateRisk = duplicateRisk,
            needsUserApproval = needsApproval,
            autoContinueAllowed = autoAllowed,
            orderPreserved = orderPreserved,
            evidenceLevel = evidenceLevel,
            evidenceStale = evidenceStale,
            mismatches = settingMismatches,
            reasons = reasons,
            audit = audit,
            idempotencyKeys = (notPrinted + unknown).map { it.stableKey(jobId) },
            evidenceSources = evidenceSources,
            evidenceGaps = evidenceGaps,
            // 34.11: what the plan is preserving, stated rather than implied by the needs it was handed.
            collate = needs.collate,
            duplex = needs.wantsDuplex,
            flipEdge = needs.flipEdge,
            paperSizes = needs.pageSizes
        )
    }

    /**
     * 34.25: the printer a plan continues on when it is not the original, else "none" (the original, or no target at
     * all), else "not recorded" when the original printer is unknown. A bare id never stands for "alternate" without
     * the comparison, so the audit says which case it is.
     */
    fun alternatePrinterIdOf(originalPrinterId: String, targetPrinterId: String?): String = when {
        targetPrinterId.isNullOrBlank() -> "none"
        originalPrinterId.isBlank() -> "not recorded"
        targetPrinterId == originalPrinterId -> "none"
        else -> targetPrinterId
    }

    /**
     * 34.25: the audit that goes on the checkpoint when the user answers. [Plan.audit] is written before anyone
     * answers, so it cannot hold the answer; this adds it, and the alternate printer the answer was about, as the last
     * lines. Every call that records an answer must store this list and not the bare plan.audit.
     * [kind] names which question was answered, so the second confirmation to resend unconfirmed pages is told apart.
     */
    fun auditWithAnswer(plan: Plan, approved: Boolean, kind: String = "recovery plan"): List<String> =
        plan.audit + listOf(
            "userAnswer=${if (approved) "APPROVED" else "DECLINED"} question=$kind explicit=true",
            "answeredAlternatePrinter=${alternatePrinterIdOf(plan.originalPrinterId, plan.targetPrinterId)}"
        )

    /**
     * 34.14: the plan path for a job the journal holds. Evidence is collected here, from the journal's three marks
     * and the printer's report when one was read, and the intake's units, sources, gaps and
     * originalMayStillBeRunning all go into [plan]. This is the one function recoveryPlanFor calls, so a plan can no
     * longer be built from units that skipped collection, and the gaps it found can no longer be dropped on the way.
     */
    fun planFromJournal(
        jobId: String,
        needs: JobNeeds,
        progress: JobProgress,
        originalPrinterId: String,
        candidates: List<PrinterSnapshot>,
        policy: Policy = Policy(),
        nowMs: Long = System.currentTimeMillis(),
        preferredPrinterId: String? = null,
        printerReport: PrinterJobReport? = null
    ): Plan {
        val intake = collectEvidence(
            copies = progress.copies,
            pagesPerCopy = progress.pagesPerCopy,
            lastSubmittedUnit = progress.lastSubmittedUnit,
            lastAcceptedUnit = progress.lastAcceptedUnit,
            lastConfirmedUnit = progress.lastConfirmedUnit,
            printer = printerReport,
            originJobId = jobId
        )
        return plan(
            jobId = jobId,
            needs = needs,
            progress = intake.units,
            originalPrinterId = originalPrinterId,
            originalMayStillBeRunning = intake.originalMayStillBeRunning,
            candidates = candidates,
            policy = policy,
            nowMs = nowMs,
            preferredPrinterId = preferredPrinterId,
            evidenceSources = intake.sources,
            evidenceGaps = intake.gaps
        )
    }

    /**
     * 34.5: the journal's integer watermarks, turned into the unit records this planner classifies.
     *
     * The journal keeps three monotonic watermarks per job - last submitted, last accepted, last
     * confirmed - over a 1-based unit index of copies x pages. Only the confirmed watermark means
     * paper: everything between confirmed and submitted is UNKNOWN, and everything after submitted
     * has not started. When the plan itself is unknown (copies or pagesPerCopy not positive) nothing
     * is claimed at all: one UNKNOWN unit is returned so the caller is forced to ask the user rather
     * than treat the job as complete or as untouched.
     *
     * [pagesPerCopy] is the number of printable units in one copy. For a duplex job the caller passes
     * the sides per copy, because a side is what the printer reports progress on.
     */
    fun fromJournalUnits(
        copies: Int,
        pagesPerCopy: Int,
        lastSubmittedUnit: Int,
        lastAcceptedUnit: Int,
        lastConfirmedUnit: Int,
        evidence: String = "journal",
        originJobId: String? = null
    ): List<UnitProgress> {
        val total = if (copies > 0 && pagesPerCopy > 0) copies * pagesPerCopy else 0
        if (total <= 0) {
            return listOf(
                UnitProgress(
                    key = UnitKey(0, 0, 0),
                    state = UnitState.UNKNOWN,
                    evidence = "$evidence:plan-unknown",
                    originJobId = originJobId
                )
            )
        }
        val confirmed = lastConfirmedUnit.coerceIn(0, total)
        val inFlight = maxOf(lastSubmittedUnit, lastAcceptedUnit).coerceIn(confirmed, total)
        val units = ArrayList<UnitProgress>(total)
        for (unit in 1..total) {
            val copyIndex = (unit - 1) / pagesPerCopy
            val pageIndex = (unit - 1) % pagesPerCopy
            val state = when {
                unit <= confirmed -> UnitState.CONFIRMED
                unit <= inFlight -> UnitState.UNKNOWN
                else -> UnitState.NOT_STARTED
            }
            units += UnitProgress(
                key = UnitKey(copyIndex = copyIndex, pageIndex = pageIndex, sequenceIndex = unit - 1),
                state = state,
                evidence = evidence,
                originJobId = originJobId
            )
        }
        return units
    }

    /**
     * 34.2 / 34.13 / 34.24: what the recorded units mean after the app was closed, the phone
     * restarted, or the connection dropped mid-job.
     *
     * Nothing that was in flight becomes a fact. A unit that was submitted or accepted when the app
     * stopped is moved to [UnitState.UNKNOWN]: the printer may have finished it. A unit already
     * confirmed stays confirmed, because that confirmation was evidence at the time it was written.
     */
    fun afterRestart(progress: List<UnitProgress>, evidence: String = "app-restart"): List<UnitProgress> =
        progress.map { unit ->
            when (unit.state) {
                UnitState.SUBMITTED, UnitState.ACCEPTED ->
                    unit.copy(state = UnitState.UNKNOWN, evidence = "${unit.evidence}->$evidence")
                else -> unit
            }
        }

    /**
     * 34.4: why a plan with uncertain units is shaped the way it is, with the count written out.
     *
     * Arabic does not take a bare "وحدة" with a number: the counted noun, the verb that agrees with it and
     * the pronoun that follows all change with the count. Substituting the number into one template is what
     * produces "1 وحدة" and "2 وحدة" - and this sentence is shown directly above the Dart surface's own
     * sentence about the same units, so the two have to agree with each other as well as with the grammar.
     * duplicateRisk is true only when the uncertain list is not empty, so there is no zero case to word.
     *
     * Internal rather than private so a test can assert the sentence itself without building a whole plan.
     */
    internal fun unknownUnitsReasonAr(count: Int): String = when {
        count == 1 -> "وحدة واحدة قد تكون خرجت من الطابعة ولم تتأكد. لن أعيدها تلقائيًا؛ " +
            "إعادة إرسالها قد تطبع نسخة مكررة."
        count == 2 -> "وحدتان قد تكونان خرجتا من الطابعة ولم تتأكدا. لن أعيدهما تلقائيًا؛ " +
            "إعادة إرسالهما قد تطبع نسخة مكررة."
        count in 3..10 -> "$count وحدات قد تكون خرجت من الطابعة ولم تتأكد. لن أعيدها تلقائيًا؛ " +
            "إعادة إرسالها قد تطبع نسخة مكررة."
        else -> "$count وحدة قد تكون خرجت من الطابعة ولم تتأكد. لن أعيدها تلقائيًا؛ " +
            "إعادة إرسالها قد تطبع نسخة مكررة."
    }

    /** The newest record for each unit wins; an older duplicate never overrides newer evidence. */
    private fun latestPerUnit(progress: List<UnitProgress>): List<UnitProgress> =
        progress.groupBy { it.key }
            .map { (_, records) -> records.maxByOrNull { it.updatedAtMs } ?: records.first() }
            .sortedBy { it.key.sequenceIndex }

    /**
     * A reported unit count as Arabic writes it, for the evidence gaps.
     *
     * These gaps are what he reads when something has already gone wrong and he is looking for a reason, so
     * the number is the fact and every form keeps it explicit: only the counted noun and its adjective
     * change. Zero is worded rather than dropped - "the printer reported 0 completed units" and "the printer
     * reported no count" are different facts, and the gap that says the second already exists on its own.
     */
    internal fun completedUnitsPhraseAr(count: Int): String = when {
        count == 0 -> "صفر وحدة مكتملة"
        count == 1 -> "وحدة واحدة مكتملة"
        count == 2 -> "وحدتين مكتملتين"
        count in 3..10 -> "$count وحدات مكتملة"
        else -> "$count وحدة مكتملة"
    }

    /** The same for the app's own confirmed count, in the gap that compares it with the printer's. */
    internal fun confirmedUnitsPhraseAr(count: Int): String = when {
        count == 0 -> "صفر وحدة مؤكدة"
        count == 1 -> "وحدة واحدة مؤكدة"
        count == 2 -> "وحدتين مؤكدتين"
        count in 3..10 -> "$count وحدات مؤكدة"
        else -> "$count وحدة مؤكدة"
    }

    /**
     * True when the remaining units form one unbroken run. A hole in the sequence means a unit's fate
     * was never recorded, and sending the units after it would print out of order while pretending
     * the record is complete.
     */
    private fun isContiguous(units: List<UnitKey>): Boolean {
        if (units.size < 2) return true
        return units.map { it.sequenceIndex }.zipWithNext().all { (a, b) -> b == a + 1 }
    }

    private fun evidenceLevelOf(units: List<UnitProgress>): EvidenceLevel = when {
        units.any { it.state == UnitState.CONFIRMED && it.evidence.isNotBlank() } -> EvidenceLevel.PAGE
        units.any { it.state == UnitState.SUBMITTED || it.state == UnitState.ACCEPTED } -> EvidenceLevel.JOB
        else -> EvidenceLevel.NONE
    }

    /**
     * 34.26 / 34.27: what the replacement printer cannot confirm it matches.
     *
     * A size or media type the replacement really lacks never reaches this function: the decision
     * engine rejects that printer as a hard constraint first, and the rejection is carried into
     * [Plan.reasons]. What is left here are the settings the engine can only call unknown, and for a
     * recovery that is not good enough: the replacement has to confirm it, or the user decides.
     */
    private fun mismatches(needs: JobNeeds, target: PrinterSnapshot): List<Mismatch> = buildList {
        if (needs.colorContent == true && target.supportsColor != true) {
            add(Mismatch("color", "ملون", if (target.supportsColor == null) "غير مؤكد" else "أبيض وأسود", true))
        }
        if (needs.wantsDuplex && target.supportsDuplex != true) {
            add(Mismatch("duplex", "وجهين", if (target.supportsDuplex == null) "غير مؤكد" else "وجه واحد", true))
        }
        needs.flipEdge?.takeIf { needs.wantsDuplex }?.let { edge ->
            val reported = target.supportedFlipEdges
            if (reported == null || edge !in reported) {
                add(Mismatch("flip", if (edge == "short") "حافة قصيرة" else "حافة طويلة", if (reported == null) "غير مؤكد" else "غير مدعوم", true))
            }
        }
        if (needs.collate == true && target.supportsCollate != true) {
            add(Mismatch("collate", "مرتبة", if (target.supportsCollate == null) "غير مؤكد" else "غير مدعوم", true))
        }
        needs.finishing?.takeIf { it.isNotBlank() }?.let { finishing ->
            val reported = target.supportedFinishings
            if (reported == null || reported.none { it.equals(finishing, ignoreCase = true) }) {
                add(Mismatch("finishing", finishing, if (reported == null) "غير مؤكد" else "غير مدعوم", true))
            }
        }
    }

    /**
     * 34.14: what the printer itself says about the job.
     *
     * Every field but the state is optional because a printer answers at the resolution it has. One
     * that reports "processing" without a page count has still said something true, and one that no
     * longer lists the job has said nothing about what it printed.
     */
    enum class ReportedJobState {
        /** The printer says the job is still in its queue. */
        PROCESSING,
        /** The printer says the job finished. */
        COMPLETED,
        /** The printer says the job was cancelled. */
        CANCELED,
        /** The printer says the job failed. */
        FAILED,
        /** The printer no longer lists the job and does not say how it ended. */
        NOT_LISTED,
        /** The printer was asked and the answer could not be read. */
        UNKNOWN
    }

    data class PrinterJobReport(
        val state: ReportedJobState,
        /** Units the printer says it finished. null when it reports no count. */
        val completedUnits: Int? = null,
        /** When the printer said it, so the evidence carries its own timestamp. */
        val reportedAtMs: Long = 0L,
        val detail: String = "",
        /** App job identity resolved by the job-status adapter, not a printer-local numeric id. */
        val originJobId: String? = null
    )

    /**
     * What a recovery starts from: the units it could classify, how fine the reporting was, which
     * sources answered, what could not be read, and whether the original may still be printing.
     */
    data class EvidenceIntake(
        val units: List<UnitProgress>,
        val level: EvidenceLevel,
        val sources: List<String>,
        /** What could not be read, in the user's terms. Never silently absent. */
        val gaps: List<String>,
        /** 34.13 / 34.23: pass this to [plan] so a nested recovery is never started on a guess. */
        val originalMayStillBeRunning: Boolean
    )

    /**
     * 34.14: collects the progress evidence that exists and says what it could not get.
     *
     * The journal is the app's own record; the printer's report is the device's answer about the same
     * job. Neither overrides the other in the wrong direction: a printer that confirms more units
     * raises confidence, and a printer that reports fewer never lowers a unit the app already saw
     * confirmed - that contradiction is reported instead, because one of the two is wrong and the
     * user is about to be told what will be reprinted.
     */
    fun collectEvidence(
        copies: Int,
        pagesPerCopy: Int,
        lastSubmittedUnit: Int,
        lastAcceptedUnit: Int,
        lastConfirmedUnit: Int,
        printer: PrinterJobReport? = null,
        originJobId: String? = null
    ): EvidenceIntake {
        val journal = fromJournalUnits(
            copies = copies,
            pagesPerCopy = pagesPerCopy,
            lastSubmittedUnit = lastSubmittedUnit,
            lastAcceptedUnit = lastAcceptedUnit,
            lastConfirmedUnit = lastConfirmedUnit,
            evidence = "journal",
            originJobId = originJobId
        )
        val total = if (copies > 0 && pagesPerCopy > 0) copies * pagesPerCopy else 0
        val sources = mutableListOf("journal")
        val gaps = mutableListOf<String>()
        var mayStillBeRunning = lastSubmittedUnit > lastConfirmedUnit

        if (printer == null) {
            gaps += "لم تُقرأ حالة المهمة من الطابعة؛ هذا سجل التطبيق وحده."
            return EvidenceIntake(journal, evidenceLevelOf(journal), sources, gaps, mayStillBeRunning)
        }
        if (originJobId != null && printer.originJobId != originJobId) {
            gaps += "تقرير الطابعة غير مرتبط بمعرف هذه المهمة؛ لم أستخدمه لتأكيد وحداتها."
            return EvidenceIntake(journal, evidenceLevelOf(journal), sources, gaps, true)
        }
        sources += "printer"

        // A count the plan cannot hold is reported, never distributed over invented units.
        val capped: Int? = printer.completedUnits?.let { count ->
            if (total <= 0) {
                gaps += "أبلغت الطابعة عن ${completedUnitsPhraseAr(count)}، لكن عدد وحدات المهمة " +
                    "غير معروف؛ لم أوزّعها على وحدات."
                null
            } else {
                if (count > total) {
                    gaps += "أبلغت الطابعة عن ${completedUnitsPhraseAr(count)}، وهو أكثر من وحدات " +
                        "المهمة ($total)؛ لا أعتمد الزيادة."
                }
                count.coerceIn(0, total)
            }
        }

        when (printer.state) {
            ReportedJobState.PROCESSING -> {
                mayStillBeRunning = true
                if (capped == null) {
                    gaps += "الطابعة تطبع المهمة الآن ولم تبلّغ بعدد الوحدات المكتملة."
                }
            }
            ReportedJobState.COMPLETED -> mayStillBeRunning = false
            ReportedJobState.CANCELED, ReportedJobState.FAILED -> {
                mayStillBeRunning = false
                if (capped == null) {
                    gaps += "الطابعة تقول إن المهمة توقفت دون أن تبلّغ بما طُبع؛ ما كان قيد الإرسال يبقى غير معروف."
                }
            }
            ReportedJobState.NOT_LISTED -> {
                // Disappearing from the listing is not a terminal-state acknowledgement. Keep
                // the original execution risk until a supported status/cancel path resolves it.
                mayStillBeRunning = true
                gaps += "المهمة لم تعد مدرجة في الطابعة؛ قد تكون اكتملت أو أُسقطت، ولا أعدّها مكتملة."
            }
            ReportedJobState.UNKNOWN -> gaps += "لم أستطع قراءة حالة المهمة من الطابعة."
        }

        if (capped != null && total > 0 && capped < lastConfirmedUnit) {
            gaps += "الطابعة أبلغت عن ${completedUnitsPhraseAr(capped)} بينما سجّل التطبيق " +
                "${confirmedUnitsPhraseAr(lastConfirmedUnit)}؛ أبقي المؤكد كما هو."
        }

        if (printer.state == ReportedJobState.COMPLETED && total <= 0) {
            gaps += "الطابعة تقول إن المهمة اكتملت، لكن عدد وحداتها غير معروف؛ لا أستطيع القول أي وحدة طُبعت."
        }
        val wholeJobCompleted = printer.state == ReportedJobState.COMPLETED && capped == null && total > 0
        val units = when {
            capped != null -> journal.map { unit ->
                if (unit.key.sequenceIndex < capped) {
                    unit.copy(
                        state = UnitState.CONFIRMED,
                        evidence = "printer:${printer.state.name.lowercase()}:unit=${unit.key.sequenceIndex + 1}",
                        updatedAtMs = printer.reportedAtMs
                    )
                } else {
                    unit
                }
            }
            wholeJobCompleted -> journal.map { unit ->
                unit.copy(
                    state = UnitState.CONFIRMED,
                    evidence = "printer:completed:job",
                    updatedAtMs = printer.reportedAtMs
                )
            }
            else -> journal
        }

        val level = when {
            capped != null -> EvidenceLevel.PAGE
            wholeJobCompleted -> EvidenceLevel.JOB
            else -> evidenceLevelOf(units)
        }
        return EvidenceIntake(units, level, sources, gaps, mayStillBeRunning)
    }
}

/**
 * 36.4: recovery for a job that was split across printers, planned as one group.
 *
 * Each part keeps its own printer and its own key, and a part is never moved to another printer
 * here: a share that failed is offered back to the printer that was given it, and the user decides.
 * A part that failed is never read as done, a part whose send was interrupted is never resent
 * without the user, and a part that completed is left alone.
 */
object PrintGroupRecovery {

    enum class PartAction {
        /** Confirmed complete. Never resent. */
        LEAVE_ALONE,
        /** Interrupted or unconfirmed: the share may be on paper. Ask before anything is resent. */
        ASK_USER_UNCERTAIN,
        /** The printer refused it or it failed: nothing printed for this share. Offer a resend to the same printer. */
        OFFER_RESEND_FAILED,
        /** Prepared, sending, accepted or printing and not finished yet: wait for it, do not duplicate. */
        WAIT
    }

    data class PartPlan(val key: String, val printerId: String, val partIndex: Int?, val action: PartAction)

    data class GroupPlan(
        val groupKey: String,
        val parts: List<PartPlan>,
        /** True only when every part is COMPLETED. A failed part makes this false. */
        val done: Boolean,
        /** True whenever any part needs the user: uncertain or failed. Nothing is resent automatically. */
        val needsUserApproval: Boolean,
        val failedKeys: List<String>,
        val uncertainKeys: List<String>
    )

    fun plan(status: GroupStatus): GroupPlan {
        val parts = status.parts.map {
            PartPlan(
                key = it.idempotencyKey, printerId = it.printerId, partIndex = it.partIndex,
                action = when (it.stage) {
                    CheckpointStage.COMPLETED -> PartAction.LEAVE_ALONE
                    CheckpointStage.FAILED -> PartAction.OFFER_RESEND_FAILED
                    CheckpointStage.UNKNOWN -> PartAction.ASK_USER_UNCERTAIN
                    else -> PartAction.WAIT
                }
            )
        }
        return GroupPlan(
            groupKey = status.groupKey,
            parts = parts,
            done = parts.isNotEmpty() && parts.all { it.action == PartAction.LEAVE_ALONE },
            needsUserApproval = parts.any { it.action == PartAction.ASK_USER_UNCERTAIN || it.action == PartAction.OFFER_RESEND_FAILED },
            failedKeys = parts.filter { it.action == PartAction.OFFER_RESEND_FAILED }.map { it.key },
            uncertainKeys = parts.filter { it.action == PartAction.ASK_USER_UNCERTAIN }.map { it.key }
        )
    }

    /** Convenience for the journal: null when the group has no recorded part. */
    fun plan(journal: JobCheckpointJournal, groupKey: String): GroupPlan? = journal.groupStatus(groupKey)?.let(::plan)
}
