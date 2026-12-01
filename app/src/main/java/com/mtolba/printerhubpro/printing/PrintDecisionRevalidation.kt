package com.mtolba.printerhubpro.printing

/**
 * Spec §30.2: if the printer's state or resources changed between the decision and the send, the
 * plan is re-checked before execution instead of sending on stale reasoning.
 *
 * Pure Kotlin: the caller supplies the decision the user saw and a fresh decision for the same
 * printer, and this says whether anything the user relied on has changed.
 */
object PrintDecisionRevalidation {

    /** Warning codes that make a previously fine plan worth re-confirming. */
    private val MATERIAL_WARNING_PREFIXES = listOf("STATE_", "SUPPLY_LOW_", "TRAY_LOW", "NO_MATCHING_TRAY")
    private val MATERIAL_WARNING_CODES = setOf("STALE_STATE", "TRAY_LEVEL_UNKNOWN", "PRINTER_OFFLINE", "NO_ELIGIBLE_PRINTER")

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
         * 7b P1: the warning codes the UI actually showed with this decision. Without them the
         * previous side is always empty, every material warning looks new on every re-check, and a
         * persistent warning (a low tray, say) re-asks the user forever instead of once.
         */
        shownWarningCodes: List<String> = emptyList(),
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
        warnings = shownWarningCodes.map { Reason(it, "", null) },
        explanation = emptyList(),
        snapshotFacts = emptyList(),
        needsUserConfirmation = previouslyNeedsConfirmation,
        autoPickAllowed = true,
        confidence = FactConfidence.UNKNOWN
    )

    fun compare(previous: PrintDecision, fresh: PrintDecision): Revalidation {
        val previousId = previous.chosenPrinterId
            ?: return Revalidation(
                valid = false,
                mustReaskUser = true,
                changes = listOf(Reason("NO_PREVIOUS_DECISION", "لا يوجد قرار سابق للتحقق منه.", null))
            )

        val changes = mutableListOf<Reason>()

        if (fresh.chosenPrinterId != previousId) {
            val blockers = fresh.rejected.firstOrNull { it.printerId == previousId }?.blockers
            val why = if (blockers.isNullOrEmpty()) {
                "لم تعد مؤهلة لهذه المهمة."
            } else {
                blockers.joinToString("؛ ") { it.textAr }
            }
            changes += Reason("PRINTER_CHANGED", "الطابعة المختارة سابقًا تغيّرت حالتها: $why", null)
        }
        if (fresh.tray.trayId != previous.tray.trayId) {
            changes += Reason(
                "TRAY_CHANGED",
                "الدرج تغيّر: ${previous.tray.trayName ?: "غير محدد"} → ${fresh.tray.trayName ?: "غير محدد"}.",
                null
            )
        }
        if (fresh.duplex != previous.duplex) {
            changes += Reason(
                "DUPLEX_CHANGED",
                "الوجهين تغيّر: ${if (previous.duplex) "مطلوب" else "غير مطلوب"} → ${if (fresh.duplex) "مطلوب" else "غير مطلوب"}.",
                null
            )
        }
        if (fresh.color != previous.color) {
            changes += Reason(
                "COLOR_CHANGED",
                "الألوان تغيّرت: ${if (previous.color) "ملون" else "أبيض وأسود"} → ${if (fresh.color) "ملون" else "أبيض وأسود"}.",
                null
            )
        }

        val knownCodes = previous.warnings.map { it.code }.toSet()
        fresh.warnings
            .filter { it.code !in knownCodes && isMaterial(it.code) }
            .forEach { changes += it }

        val valid = changes.isEmpty() && fresh.chosenPrinterId == previousId
        val reask = changes.isNotEmpty() || (fresh.needsUserConfirmation && !previous.needsUserConfirmation)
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
