package com.mtolba.printerhubpro.printing

/**
 * Spec §30.2: if the printer's state or resources changed between the decision and the send, the
 * plan is re-checked before execution instead of sending on stale reasoning.
 *
 * Pure Kotlin: the caller supplies the decision the user saw and a fresh decision for the same
 * printer, and this says whether anything the user relied on has changed.
 */
object PrintDecisionRevalidation {

    /**
     * 7b4: reads the bridge arguments the same way the Activity does, so a test fails if the
     * Activity stops reading the key at all. The key names come from the contract, not a literal.
     */
    object RevalidationArgs {
        fun shownWarnings(args: Map<*, *>): List<ShownWarning> =
            ShownWarning.fromBridge(
                args[com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract.ARG_SHOWN_WARNINGS] as? List<*>
            )

        fun previouslyNeedsConfirmation(args: Map<*, *>): Boolean =
            args[com.mtolba.printerhubpro.flutter.FlutterUiBridgeContract.ARG_PREVIOUSLY_NEEDS_CONFIRMATION] as? Boolean
                ?: false
    }

    /**
     * 7b3: a warning the user acknowledged, with the printer it belonged to. A bare code is not
     * enough: acknowledge TRAY_LOW on printer A, switch to B, and a bare list would silence B's own
     * low tray. The printer id keeps the acknowledgement local to the plan it came from.
     */
    data class ShownWarning(val printerId: String, val code: String) {
        companion object {
            /**
             * Parses the bridge payload: a list of {printerId, code} maps.
             *
             * An entry with no printer id is DROPPED, not attributed to the printer being
             * revalidated. The fallback was the bare-list bug one layer down: the Activity passes the
             * printer the user just switched to, so an id-less code would silence that printer's own
             * warning. Dropping it re-shows the warning, which is the safe direction.
             */
            fun fromBridge(raw: List<*>?): List<ShownWarning> =
                raw.orEmpty().mapNotNull { entry ->
                    val map = entry as? Map<*, *> ?: return@mapNotNull null
                    val code = (map["code"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val owner = (map["printerId"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
                        ?: return@mapNotNull null
                    ShownWarning(owner, code)
                }
        }
    }

    /** Warning codes that make a previously fine plan worth re-confirming. */
    // Row 50.97: "SUPPLY_LOW_" matched a composed key. The code is literal now and the channel is a param,
    // so the prefix must be the code itself or a low-supply warning silently stops being material - no test
    // asserts a prefix list, which is how this one would have gone quiet.
    private val MATERIAL_WARNING_PREFIXES = listOf("STATE_", "SUPPLY_LOW", "TRAY_LOW", "NO_MATCHING_TRAY")
    private val MATERIAL_WARNING_CODES = setOf(
        "STALE_STATE",
        "TRAY_LEVEL_UNKNOWN",
        "PRINTER_OFFLINE",
        "NO_ELIGIBLE_PRINTER",
        // 30.10: the warnings the capability-trust, quality and approval work added are material too.
        // A plan whose capability evidence the printer did not confirm, whose quality the printer never
        // declared, or whose page count crossed the user's own approval limit is shown again rather
        // than sent on reasoning that no longer holds.
        "CAPABILITY_NOT_LIVE_CONFIRMED",
        "COLOR_FROM_INFERENCE",
        "QUALITY_UNCONFIRMED",
        "APPROVAL_LIMIT"
    )

    /**
     * Rebuilds the decision the UI is holding from the fields it keeps, so it can be compared with a
     * fresh decision. Only the fields the UI actually shows are carried over; everything else is
     * empty and therefore never reported as "changed".
     */
    fun fromUi(
        printerId: String?,
        printerName: String?,
        trayId: String?,
        trayName: String?,
        duplex: Boolean,
        color: Boolean,
        /**
         * 7b P1 / 7b3: the warnings the UI actually showed, each with the printer it belonged to.
         * Without them the previous side is always empty, every material warning looks new on every
         * re-check, and a persistent warning re-asks forever. With them, a code only counts as known
         * for the printer it was shown for. An absent list means "nothing known", which re-asks:
         * noisy, never silent.
         */
        shownWarnings: List<ShownWarning> = emptyList(),
        /** Whether the decision the user saw already asked for confirmation. */
        previouslyNeedsConfirmation: Boolean = false
    ): PrintDecision = PrintDecision(
        chosenPrinterId = printerId,
        chosenPrinterName = printerName,
        eligible = emptyList(),
        rejected = emptyList(),
        tray = TrayDecision(trayId, trayName, emptyList(), null),
        duplex = duplex,
        color = color,
        warnings = shownWarnings
            .filter { it.printerId.trim() == printerId?.trim() }
            .map { Reason(it.code, "", null) }
            .distinctBy { it.code },
        explanation = emptyList(),
        snapshotFacts = emptyList(),
        needsUserConfirmation = previouslyNeedsConfirmation,
        autoPickAllowed = true,
        confidence = FactConfidence.UNKNOWN
    )

    /**
     * 30.2: the previous side built from what is actually being sent.
     *
     * Same shape as [fromUi] and for the same reason - [compare] needs a decision object, not JSON - but the
     * values come from the payload that is about to go out rather than from the UI's memory. [shownWarnings]
     * still comes from the record of what the user read, when there is one; without it every material warning
     * counts as new, which re-asks and is therefore noisy rather than silent.
     *
     * The tray is deliberately NOT carried here: the plan names a [com.mtolba.printerhubpro.model.PaperSource]
     * and a fresh decision names the printer's own bin, and mapping one vocabulary onto the other is exactly
     * where a false "tray changed" would come from. [compareSend] checks the tray in one direction instead.
     */
    fun fromSend(
        plan: SendPlan,
        shownWarnings: List<ShownWarning> = emptyList(),
        needsUserConfirmation: Boolean = false
    ): PrintDecision = fromUi(
        printerId = plan.printerId,
        printerName = null,
        trayId = null,
        trayName = null,
        duplex = plan.duplex,
        color = plan.color,
        shownWarnings = shownWarnings,
        previouslyNeedsConfirmation = needsUserConfirmation
    )

    /**
     * 30.2: the send-path recheck. [compare] over the settings the plan is sending, plus the tray checked the
     * only way the two vocabularies allow: the source the plan will use must still be one the printer reports
     * for this job.
     *
     * [reportedTraySources] is the set of `PaperSource` names the printer currently reports. Null means the
     * caller could not read them; the tray is then not claimed as changed, because a guard that cannot see a
     * value must not invent a difference - it says so in the log instead.
     */
    fun compareSend(
        plan: SendPlan,
        fresh: PrintDecision,
        reportedTraySources: Set<String>?,
        shownWarnings: List<ShownWarning> = emptyList()
    ): Revalidation {
        // The tray on the previous side is taken from the fresh decision so compare() can never report it:
        // fromSend carries no tray on purpose (two vocabularies), and leaving it null would read as "the tray
        // changed" on every single send. The one-directional check below is the only tray judgement here.
        // The confirmation question is not left to compare(): the send path answers it once, below, in
        // [confirmationRefusal], so there is one rule for it rather than two that can disagree.
        val base = compare(
            fromSend(plan, shownWarnings).copy(tray = fresh.tray),
            fresh,
            confirmationAnswered = true
        )
        // A warning can only be called NEW against a record of what the user was shown. Without that record
        // (no card in this process, no persisted row) every material warning on the printer would read as a
        // change and every send to a printer that is merely low on paper would be refused - the guard crying
        // wolf, which is how a guard gets switched off. So with no record the refusal is limited to the
        // settings that were actually recomputed: the printer, the duplex and the colour.
        // PRINTER_CHANGED is deliberately not in this set. With the fresh decision restricted to the printer
        // the plan names, it can only fire when that printer is no longer eligible at all - a state question,
        // not a settings mismatch. A printer that went offline must fail honestly at the transport and record
        // the failure; refusing it here would tell the user the plan changed when what changed is the network.
        val settingsOnly = setOf("NO_PREVIOUS_DECISION", "DUPLEX_CHANGED", "COLOR_CHANGED")
        val considered = if (shownWarnings.isEmpty()) base.changes.filter { it.code in settingsOnly } else base.changes
        // 30.2 stage B: whether a human answered travels with the plan. Added after the settings filter on
        // purpose - it is a question about the plan, not about what the printer reported, so the
        // no-record narrowing above must not drop it.
        val changes = considered + listOfNotNull(confirmationRefusal(plan, fresh.needsUserConfirmation))
        if (reportedTraySources == null) {
            return Revalidation(valid = changes.isEmpty(), mustReaskUser = changes.isNotEmpty(), changes = changes)
        }
        // AUTO asks the printer to choose, so no particular source has to be present for the plan to hold.
        if (plan.tray == com.mtolba.printerhubpro.model.PaperSource.AUTO) {
            return Revalidation(valid = changes.isEmpty(), mustReaskUser = changes.isNotEmpty(), changes = changes)
        }
        if (plan.tray.name in reportedTraySources) {
            return Revalidation(valid = changes.isEmpty(), mustReaskUser = changes.isNotEmpty(), changes = changes)
        }
        val trayChange = Reason(
            "TRAY_CHANGED",
            "الدرج المطلوب لم يعد معلنًا من الطابعة: ${plan.tray.label}. لن تُرسل المهمة الآن؛ اختر درجًا متاحًا أو أعد المحاولة.",
            null,
            textEn = "The tray the job asks for is no longer declared by the printer: ${plan.tray.label}. The job is not being sent now; choose an available tray or try again."
        )
        return Revalidation(
            valid = false,
            mustReaskUser = true,
            changes = changes + trayChange
        )
    }

    /**
     * 30.2 stage B: the confirmation invariant, in one place.
     *
     * Whether the plan needed the user's confirmation is decided from the fresh decision the guard
     * recomputes, ORed with the plan's own claim so a plan the user was told needed confirming cannot be
     * talked out of it by a recompute that disagrees. Whether he gave it is a value that travelled with
     * the plan. Needed and not answered is a refusal with a reason he can act on - not a generic failure,
     * and never a silent send.
     *
     * [freshNeeded] is null when the guard could not recompute the decision at all. The plan's own claim
     * is then the only thing that can make the question live, which is the safe direction: a plan that
     * never claimed it needed confirmation is not refused over a decision nobody could recompute.
     */
    fun confirmationRefusal(plan: SendPlan, freshNeeded: Boolean?): Reason? {
        val needed = plan.neededConfirmation || freshNeeded == true
        if (!needed || plan.confirmed) return null
        return Reason(
            "CONFIRMATION_MISSING",
            "هذه الخطة تحتاج تأكيدك قبل الإرسال ولم يصل معها تأكيد. راجع إعدادات الطباعة، ثم أرسلها من زر الطباعة.",
            null,
            textEn = "This plan needs your confirmation before it is sent and no confirmation came with it. Check the print settings, then send it from the print button."
        )
    }

    /**
     * [confirmationAnswered] is how the send path hands the confirmation question to
     * [confirmationRefusal] instead of leaving it here: when it is not null this function stops deciding
     * that question, so the send path has one rule for it rather than two that can disagree. Null keeps
     * the original behaviour for the read-only preview, which compares a decision the UI is holding.
     */
    fun compare(
        previous: PrintDecision,
        fresh: PrintDecision,
        confirmationAnswered: Boolean? = null
    ): Revalidation {
        val previousId = previous.chosenPrinterId
            ?: return Revalidation(
                valid = false,
                mustReaskUser = true,
                changes = listOf(Reason("NO_PREVIOUS_DECISION", "لا يوجد قرار سابق للتحقق منه.", null, textEn = "There is no previous decision to check."))
            )

        val changes = mutableListOf<Reason>()

        if (fresh.chosenPrinterId != previousId) {
            val blockers = fresh.rejected.firstOrNull { it.printerId == previousId }?.blockers
            if (blockers.isNullOrEmpty()) {
                changes += Reason(
                    "PRINTER_CHANGED",
                    "الطابعة المختارة سابقًا تغيّرت حالتها: لم تعد مؤهلة لهذه المهمة.",
                    null,
                    textEn = "The printer chosen earlier changed state: it is no longer eligible for this job."
                )
            } else {
                // 30.2 / 34.11: when the engine ruled the printer out, each blocker becomes its own
                // change, carrying the engine's own code and both of its sentences. One PRINTER_CHANGED
                // with the sentences pasted into it read as "the printer's state changed" over a
                // refusal about a finishing, a size or a jam, and the code that names the cause was
                // thrown away on the way to the dialog.
                blockers.forEach { blocker ->
                    changes += Reason(
                        blocker.code,
                        blocker.textAr,
                        blocker.source,
                        params = blocker.params,
                        textEn = blocker.textEn
                    )
                }
            }
        }
        if (fresh.tray.trayId != previous.tray.trayId) {
            changes += Reason(
                "TRAY_CHANGED",
                "الدرج تغيّر: ${previous.tray.trayName ?: "غير محدد"} → ${fresh.tray.trayName ?: "غير محدد"}.",
                null,
                textEn = "The tray changed: ${previous.tray.trayName ?: "not set"} to ${fresh.tray.trayName ?: "not set"}."
            )
        }
        if (fresh.duplex != previous.duplex) {
            changes += Reason(
                "DUPLEX_CHANGED",
                "الوجهين تغيّر: ${if (previous.duplex) "مطلوب" else "غير مطلوب"} → ${if (fresh.duplex) "مطلوب" else "غير مطلوب"}.",
                null,
                textEn = "Two-sided changed: ${if (previous.duplex) "required" else "not required"} to ${if (fresh.duplex) "required" else "not required"}."
            )
        }
        if (fresh.color != previous.color) {
            changes += Reason(
                "COLOR_CHANGED",
                "الألوان تغيّرت: ${if (previous.color) "ملون" else "أبيض وأسود"} → ${if (fresh.color) "ملون" else "أبيض وأسود"}.",
                null,
                textEn = "Colour changed: ${if (previous.color) "colour" else "black and white"} to ${if (fresh.color) "colour" else "black and white"}."
            )
        }

        // Row 50.97: a code no longer names the whole warning - SUPPLY_LOW carries its channel as a param -
        // so "known" is the code plus the values it speaks. A previous warning that carries no params (the
        // record of what the user saw is code-only today) still counts as known for its code, so nothing
        // that used to be silenced starts re-asking on every send.
        fun alreadyShown(fresh: Reason): Boolean = previous.warnings.any { seen ->
            seen.code == fresh.code && (seen.params.isNullOrEmpty() || seen.params == fresh.params)
        }
        fresh.warnings
            .filter { !alreadyShown(it) && isMaterial(it.code) }
            .forEach { changes += it }

        val valid = changes.isEmpty() && fresh.chosenPrinterId == previousId
        val answered = confirmationAnswered ?: previous.needsUserConfirmation
        val reask = changes.isNotEmpty() || (fresh.needsUserConfirmation && !answered)
        return Revalidation(valid = valid, mustReaskUser = reask, changes = changes)
    }

    private fun isMaterial(code: String): Boolean =
        code in MATERIAL_WARNING_CODES || MATERIAL_WARNING_PREFIXES.any { code.startsWith(it) }
}

data class Revalidation(
    /** The plan the user saw still holds. */
    val valid: Boolean,
    /** Show the change to the user before sending instead of sending silently. */
    val mustReaskUser: Boolean,
    val changes: List<Reason>
)
