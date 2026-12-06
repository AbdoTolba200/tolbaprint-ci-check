package com.mtolba.printerhubpro.printing

/**
 * Spec §29 / §35 / §50.38-50.44: the one entry point that turns a job's needs, the known printers and
 * the user's own history into a plan plus at most one suggestion line.
 *
 * It exists because [PrintOrchestrator] had no production caller. The repository's decision path
 * (PrinterRepository.decidePrintTarget) is meant to call [build] instead of calling
 * [PrintDecisionEngine.decide] directly; see the wiring note delivered with this file.
 *
 * The suggestion is built from three sources and says which ones it used:
 *  1. the document (what the job needs),
 *  2. the printer (what it reported it can do, never what it might do),
 *  3. the user's last choice for the same document class on the same printer.
 *
 * It never overrides an unsupported capability or a known printer state, it is one line, it can be
 * dismissed, and a settings switch turns it off. Pure Kotlin: no Android, no I/O.
 */
object PrintPlanService {

    /** The user's last explicit choice for a document class on a printer. null fields mean "not chosen". */
    data class LastChoice(
        val printerId: String,
        val documentClass: String,
        val duplex: Boolean? = null,
        val color: Boolean? = null,
        val mediaSize: String? = null,
        val atMs: Long = 0L
    )

    data class Suggestion(
        val code: String,
        val textAr: String,
        /** Always the three source names, so the UI can show where the line came from. */
        val sources: List<String>,
        /** Stable key: dismissing it once keeps it dismissed for this printer and document class. */
        val dismissKey: String
    )

    /** 38.4: the chosen printer is busy and another compatible one is free. */
    data class BusyAlternative(
        val printerId: String,
        val displayName: String,
        val textAr: String,
        /** The alternative's own wait estimate, when it reported one. Always an estimate. */
        val expectedWaitMs: Long?,
        /** True only under the user's explicit policy, never over their own choice, and only for a job not yet sent. */
        val switchAutomatically: Boolean
    )

    data class Result(
        val plan: PrintOrchestrator.Plan,
        val suggestion: Suggestion?,
        /** Why there is no suggestion, for tests and the decision record. null when there is one. */
        val noSuggestionReason: String?,
        val busyAlternative: BusyAlternative? = null,
        /**
         * 38.4: when the chosen printer is busy and no alternative is offered, why not, in words the screen can
         * show. null when the chosen printer is not busy, or when an alternative is offered.
         */
        val busyNoAlternativeReasonAr: String? = null
    )

    /**
     * 30.9: automatic movement needs the policy AND a job that was never sent or provably failed. A job
     * that is sending, accepted, printing, uncertain or done is never moved; no checkpoint means no job
     * was started yet.
     */
    fun mayMoveAutomatically(policyAllows: Boolean, checkpoint: JobCheckpoint?): Boolean =
        policyAllows && (checkpoint == null ||
            checkpoint.stage == CheckpointStage.PREPARED || checkpoint.stage == CheckpointStage.FAILED)

    private fun isBusy(s: PrinterSnapshot): Boolean =
        s.operationalState.trim().uppercase() in setOf("PROCESSING", "BUSY") || (s.queuedJobs ?: 0) > 0

    private val BLOCKING_STATES = setOf("STOPPED", "ERROR", "OFFLINE")

    fun build(
        needs: JobNeeds,
        documentClass: String,
        printers: List<PrinterSnapshot>,
        policy: DecisionPolicy = DecisionPolicy(),
        userChosenPrinterId: String? = null,
        printerModels: Map<String, String> = emptyMap(),
        lastChoices: List<LastChoice> = emptyList(),
        suggestionsEnabled: Boolean = true,
        dismissedKeys: Set<String> = emptySet(),
        checkpoint: JobCheckpoint? = null
    ): Result {
        val plan = PrintOrchestrator.plan(needs, printers, policy, userChosenPrinterId, printerModels)
        val (suggestion, reason) = suggest(plan, needs, documentClass, printers, lastChoices, suggestionsEnabled, dismissedKeys)
        val (busyAlt, busyReason) = busyAlternative(plan, printers, policy, checkpoint)
        return Result(plan, suggestion, reason, busyAlt, busyReason)
    }

    /**
     * The busy printer's alternative and, when there is none, why. A busy printer with nothing to offer used to
     * leave the screen silent, which reads as "the app did not notice"; 38.4 wants the reason in words.
     */
    private fun busyAlternative(
        plan: PrintOrchestrator.Plan,
        printers: List<PrinterSnapshot>,
        policy: DecisionPolicy,
        checkpoint: JobCheckpoint?
    ): Pair<BusyAlternative?, String?> {
        val chosenId = plan.decision.chosenPrinterId ?: return null to null
        val chosen = printers.firstOrNull { it.printerId == chosenId } ?: return null to null
        if (!isBusy(chosen)) return null to null
        val alt = plan.ranked
            .filter { it.printerId != chosenId }
            .mapNotNull { eval -> printers.firstOrNull { it.printerId == eval.printerId } }
            .firstOrNull { !isBusy(it) }
            ?: return null to ("\u00ab${chosen.displayName}\u00bb مشغولة، ولا توجد طابعة متوافقة متاحة الآن؛ " +
                "سيبقى الطلب عليها.")
        val wait = alt.expectedRemainingMs
        val text = "${chosen.displayName} مشغولة؛ ${alt.displayName} متوافقة ومتاحة الآن." +
            (wait?.let { " الانتظار المتوقع عليها حوالي ${it / 1000} ثانية (تقدير)." } ?: "")
        val userPicked = plan.selection == PrintOrchestrator.Selection.USER_CHOICE
        return BusyAlternative(
            printerId = alt.printerId,
            displayName = alt.displayName,
            textAr = text,
            expectedWaitMs = wait,
            switchAutomatically = !userPicked && mayMoveAutomatically(policy.allowAutoSwitchWhenBusy, checkpoint)
        ) to null
    }

    private fun suggest(
        plan: PrintOrchestrator.Plan,
        needs: JobNeeds,
        documentClass: String,
        printers: List<PrinterSnapshot>,
        lastChoices: List<LastChoice>,
        enabled: Boolean,
        dismissed: Set<String>
    ): Pair<Suggestion?, String?> {
        if (!enabled) return null to "SWITCH_OFF"
        if (plan.selection == PrintOrchestrator.Selection.NEEDS_USER) return null to "PLAN_NEEDS_USER"
        val printerId = plan.decision.chosenPrinterId ?: return null to "NO_PRINTER"
        val snapshot = printers.firstOrNull { it.printerId == printerId } ?: return null to "NO_PRINTER"
        if (snapshot.reachable == false || snapshot.operationalState.uppercase() in BLOCKING_STATES) {
            return null to "PRINTER_STATE_KNOWN_BAD"
        }
        val last = lastChoices
            .filter { it.printerId == printerId && it.documentClass == documentClass }
            .maxByOrNull { it.atMs }
            ?: return null to "NO_HISTORY"

        val sources = listOf("document", "printer", "last-choice")
        fun make(code: String, text: String): Pair<Suggestion?, String?> {
            val key = "$printerId|$documentClass|$code"
            if (key in dismissed) return null to "DISMISSED"
            return Suggestion(code, text, sources, key) to null
        }

        // Each candidate is offered only when the printer itself reported the capability.
        if (last.duplex == true && !needs.wantsDuplex && (needs.pages ?: 0) >= 2) {
            if (snapshot.supportsDuplex == true) {
                return make("DUPLEX", "آخر مرة طبعت هذا النوع على ${snapshot.displayName} على الوجهين. تحب نفس الإعداد؟")
            }
            return null to "DUPLEX_NOT_SUPPORTED"
        }
        if (last.color == false && needs.colorContent != false) {
            // Black and white is always printable, but only suggest it when the job has color to save.
            if (needs.colorContent == true) {
                return make("MONO", "آخر مرة طبعت هذا النوع بالأبيض والأسود على ${snapshot.displayName}. تحب نفس الإعداد؟")
            }
            return null to "COLOR_UNKNOWN"
        }
        val size = last.mediaSize
        if (size != null && size != needs.mediaSize) {
            val reported = snapshot.supportedMediaSizes
            if (reported != null && reported.any { it.equals(size, ignoreCase = true) }) {
                return make("MEDIA_SIZE", "آخر مرة استخدمت $size على ${snapshot.displayName}. تحب نفس الإعداد؟")
            }
            return null to "SIZE_NOT_REPORTED"
        }
        return null to "NOTHING_TO_SUGGEST"
    }
}
