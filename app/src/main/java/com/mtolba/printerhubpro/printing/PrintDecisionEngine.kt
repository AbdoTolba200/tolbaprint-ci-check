package com.mtolba.printerhubpro.printing

/**
 * Spec §29 (Intelligent Print Orchestration), §30 (multi-printer choice), §31 (paper/ink
 * intelligence) and §35 (explainable recommendations).
 *
 * Pure Kotlin on purpose: no Android, no org.json, no Room, no clock. Every decision is derived
 * from the typed inputs below, so it can be unit-tested on the JVM and the same inputs can be
 * stored next to the job to explain later why a printer, tray or setting was chosen.
 *
 * Honesty rules this engine enforces:
 *  - a fact the printer did not report stays `null` and is described as unknown, never as 0 or 100;
 *  - old data is not treated as live state: age is scored and reported;
 *  - a capability that is unknown is never silently assumed to be supported;
 *  - a capability that came from a model file or from an old read is scored and labelled as such,
 *    never presented as confirmed live state (30.5);
 *  - nothing here sends a print. The result is a plan plus the reasons behind it.
 */
object PrintDecisionEngine {

    /**
     * Row 50.97: every reason code this engine can emit, by name.
     *
     * The screen words a reason from its own table, and a table is keyed by literal names. A code built at
     * its call site - SUPPLY_LOW_K, STATE_MEDIA-JAM - cannot be in that table whatever the table says, and
     * because such a key looked plausible, nine tests went on asserting it and none of them looked wrong.
     * So the set is declared here and two tests hold it: every reason the engine emits must be a member,
     * and every Reason(...) call site in this file must name a member literally. Adding a code means adding
     * it here; composing one fails the second test.
     */
    val REASON_CODES: Set<String> = setOf(
        "APPROVAL_LIMIT",
        "CAPABILITY_NOT_LIVE_CONFIRMED",
        "CAPABILITY_TRUST",
        "COLLATE_UNCONFIRMED",
        "COLLATE_UNSUPPORTED",
        "COLOR_FROM_INFERENCE",
        "COLOR_UNCONFIRMED",
        "COLOR_UNSUPPORTED",
        "DEFAULT",
        "DUPLEX_UNCONFIRMED",
        "DUPLEX_UNSUPPORTED",
        "FINISHING_UNCONFIRMED",
        "FINISHING_UNSUPPORTED",
        "FLIP_EDGE_UNSUPPORTED",
        "MARGIN_UNCONFIRMED",
        "MARGIN_UNSUPPORTED",
        "MEDIA_UNSUPPORTED",
        "MIXED_PAGE_SIZES",
        "NO_ELIGIBLE_PRINTER",
        "NO_MATCHING_TRAY",
        "NO_PRINTER",
        "NO_TRAY_WITH_SIZE",
        "OUTPUT_AREA_ALMOST_FULL",
        "OUTPUT_BIN_FULL",
        "OUTPUT_BIN_UNKNOWN",
        "PAGES_UNKNOWN",
        "PAGE_SIZE_UNSUPPORTED",
        "PREFERRED",
        "PRINTER_OFFLINE",
        "PRINTER_REJECTED",
        "PROTOCOL",
        "QUEUE",
        "QUEUE_ESTIMATE",
        "QUEUE_UNKNOWN",
        "RESOLUTION_UNCONFIRMED",
        "RESOLUTION_UNSUPPORTED",
        "RESOURCES",
        "RESOURCES_UNKNOWN",
        "SCALING_UNCONFIRMED",
        "SCALING_UNSUPPORTED",
        "SIZE_UNSUPPORTED",
        "STALE",
        "STALE_STATE",
        "STATE_BLOCKS_PRINTING",
        "SUPPLY_LOW",
        "SUPPLY_UNKNOWN",
        "TRAYS_NOT_REPORTED",
        "TRAY_EMPTY",
        "TRAY_LEVEL",
        "TRAY_LEVEL_UNKNOWN",
        "TRAY_LOW",
        "TRAY_MATCH",
        "WEIGHT_UNSUPPORTED"
    )

    /** The only bin state that means "no room". A missing or unparsable state is unknown, not full. */
    private const val BIN_FULL = "FULL"

    /** Bin states that mean the bin can take paper. Anything else reported is not evidence of room. */
    private val BIN_ROOM_STATES = setOf("READY", "NEAR_FULL", "OK")

    /** Reasons that stop a job on that printer outright. */
    private val HARD_STOP_REASONS = setOf(
        "jam", "media-jam", "media-empty", "media-needed", "cover-open", "door-open",
        "offline", "stopped", "toner-empty", "no-toner", "shutdown", "error",
        // 7a P1: the paper-out family the wiring actually emits, in every spelling seen from IPP/SNMP.
        "paper_out", "paper-out", "paper-out-error", "no_paper", "no-paper", "paper-empty",
        "input-tray-empty", "out-of-paper", "out_of_paper",
        // 6k0b: IPP printers that report no bin list still report the output area itself.
        "output-area-full"
    )

    /**
     * IPP state reasons carry a severity suffix: -report, -warning, -error. Treating them alike is
     * what let one empty bypass tray block a printer that had paper. -error stops; -warning and
     * -report are informational here and never block on their own.
     */
    private fun severityOf(reason: String): StateSeverity = when {
        reason.trim().lowercase().endsWith("-error") -> StateSeverity.ERROR
        reason.trim().lowercase().endsWith("-warning") -> StateSeverity.WARNING
        reason.trim().lowercase().endsWith("-report") -> StateSeverity.REPORT
        else -> StateSeverity.UNKNOWN
    }

    private fun isHardStop(reason: String): Boolean {
        val r = reason.trim().lowercase()
        when (severityOf(r)) {
            StateSeverity.REPORT, StateSeverity.WARNING -> return false
            StateSeverity.ERROR -> return true
            StateSeverity.UNKNOWN -> {}
        }
        if (r in HARD_STOP_REASONS) return true
        // IPP/SNMP state strings are not a closed set: catch the usual wordings too.
        return r.contains("jam") || r.contains("cover") || r.contains("door") || r.contains("offline") ||
            r.contains("empty") && (r.contains("media") || r.contains("paper")) ||
            r.contains("paper") && (r.contains("out") || r.contains("needed")) ||
            r == "media-needed" || r == "paper-needed"
    }

    private fun protocolWeight(protocol: String): Triple<Double, String, String> = when (protocol.trim().uppercase()) {
        "IPPS" -> Triple(5.0, "IPPS مشفّر", "IPPS (encrypted)")
        "IPP" -> Triple(4.0, "IPP", "IPP")
        "RAW", "JETDIRECT", "9100" -> Triple(2.0, "RAW (9100)", "RAW (9100)")
        "LPD" -> Triple(1.0, "LPD", "LPD")
        else -> Triple(0.5, protocol.ifBlank { "غير معلن" }, protocol.ifBlank { "not declared" })
    }

    fun decide(
        needs: JobNeeds,
        printers: List<PrinterSnapshot>,
        policy: DecisionPolicy = DecisionPolicy(),
        /**
         * Spec 34.26: the margin the user asked for, in mm. null means they asked for none, which is
         * not the same as zero. This is a preference, so it is clamped to what the printer advertised
         * and reported with both numbers - it never becomes a refusal.
         */
        requestedMarginMm: Int? = null
    ): PrintDecision {
        if (printers.isEmpty()) {
            return PrintDecision(
                chosenPrinterId = null,
                chosenPrinterName = null,
                eligible = emptyList(),
                rejected = emptyList(),
                tray = TrayDecision(null, null, emptyList(), Reason("NO_PRINTER", "لا توجد طابعة معروفة.", null, textEn = "There is no known printer.")),
                duplex = false,
                color = false,
                warnings = listOf(Reason("NO_PRINTER", "لا توجد طابعة معروفة.", null, textEn = "There is no known printer.")),
                explanation = listOf("لا توجد طابعة معروفة لهذه المهمة."),
                snapshotFacts = emptyList(),
                needsUserConfirmation = true,
                autoPickAllowed = false,
                confidence = FactConfidence.UNKNOWN
            )
        }

        val evaluated = printers.map { evaluate(it, needs, policy) }
        val eligible = evaluated.filter { it.eligible }
            .sortedWith(compareByDescending<PrinterEvaluation> { it.score }.thenBy { it.displayName })
        val rejected = evaluated.filter { !it.eligible }

        val best = eligible.firstOrNull()
        val runnerUp = eligible.getOrNull(1)
        val chosenSnapshot = best?.let { b -> printers.first { it.printerId == b.printerId } }

        if (best == null || chosenSnapshot == null) {
            return PrintDecision(
                chosenPrinterId = null,
                chosenPrinterName = null,
                eligible = eligible,
                rejected = rejected,
                tray = TrayDecision(null, null, emptyList(), Reason("NO_ELIGIBLE_PRINTER", "لا طابعة تحقق الشروط الإلزامية.", null, textEn = "No printer meets the required conditions.")),
                duplex = false,
                color = false,
                warnings = buildList {
                    add(Reason("NO_ELIGIBLE_PRINTER", "لا طابعة تحقق شروط هذه المهمة. راجع أسباب الاستبعاد.", null, textEn = "No printer meets this job's conditions. See the reasons each one was ruled out."))
                    rejected.forEach { add(Reason("PRINTER_REJECTED", "${it.displayName}: ${it.blockers.joinToString("؛ ") { b -> b.textAr }}", null, params = mapOf("printer" to it.displayName, "reasonsAr" to it.blockers.joinToString("؛ ") { b -> b.textAr }, "reasonsEn" to it.blockers.joinToString("; ") { b -> b.textEn }), textEn = "${it.displayName}: ${it.blockers.joinToString("; ") { b -> b.textEn }}")) }
                },
                explanation = buildList {
                    add("لم يتم اختيار طابعة: كل الطابعات المعروفة استُبعدت.")
                    rejected.forEach { add("${it.displayName}: ${it.blockers.joinToString("؛ ") { b -> b.textAr }}") }
                },
                snapshotFacts = emptyList(),
                needsUserConfirmation = true,
                autoPickAllowed = false,
                confidence = FactConfidence.UNKNOWN
            )
        }

        val tray = chooseTray(needs, chosenSnapshot, policy)
        val colorOut = needs.colorContent == true && chosenSnapshot.supportsColor != false
        val duplexOut = needs.wantsDuplex && chosenSnapshot.supportsDuplex != false

        val warnings = mutableListOf<Reason>()
        warnings += supplyWarnings(needs, chosenSnapshot, colorOut, policy)
        if (chosenSnapshot.snapshotAgeSeconds > policy.staleAfterSeconds) {
            warnings += Reason(
                "STALE_STATE",
                "بيانات هذه الطابعة عمرها ${chosenSnapshot.snapshotAgeSeconds} ثانية؛ قد لا تعكس حالتها الآن.",
                chosenSnapshot.stateSource,
                textEn = "This printer's data is ${chosenSnapshot.snapshotAgeSeconds} seconds old; it may not reflect its state now."
            )
        }
        if (needs.pages == null) {
            warnings += Reason("PAGES_UNKNOWN", "عدد صفحات المستند غير معروف؛ التقديرات المبنية عليه غير مؤكدة.", null, textEn = "The document's page count is unknown; estimates built on it are not confirmed.")
        }
        // 29.6: the user's own approval limit. Above it, nothing is sent without them.
        val overApprovalLimit = policy.approvalPageLimit?.let { limit ->
            needs.effectivePages?.let { pages -> pages > limit }
        } ?: false
        if (overApprovalLimit) {
            warnings += Reason(
                "APPROVAL_LIMIT",
                "المهمة ${needs.effectivePages} صفحة، وهو أكثر من حد الموافقة (${policy.approvalPageLimit}); " +
                    "تحتاج موافقتك قبل الإرسال.",
                null,
                textEn = "The job is ${needs.effectivePages} pages, which is more than the approval limit (${policy.approvalPageLimit}); it needs your approval before it is sent."
            )
        }
        if (needs.colorContent == true && chosenSnapshot.supportsColor == null) {
            warnings += Reason("COLOR_UNCONFIRMED", "الطابعة لم تؤكد دعم الطباعة الملونة.", chosenSnapshot.capabilitySource, textEn = "The printer did not confirm that it supports colour printing.")
        }
        if (needs.wantsDuplex && chosenSnapshot.supportsDuplex == null) {
            warnings += Reason("DUPLEX_UNCONFIRMED", "الطابعة لم تؤكد دعم الوجهين.", chosenSnapshot.capabilitySource, textEn = "The printer did not confirm that it supports two-sided printing.")
        }
        if (needs.pageSizes.filter { it.isNotBlank() }.distinct().size > 1) {
            warnings += Reason("MIXED_PAGE_SIZES", "المستند يحتوي أكثر من مقاس صفحة؛ درج واحد لا يخدمها كلها، راجع الخطة.", null, textEn = "The document has more than one page size; one tray cannot serve them all, see the plan.")
        }
        if (needs.minDpi != null && chosenSnapshot.supportedResolutionsDpi == null) {
            warnings += Reason("RESOLUTION_UNCONFIRMED", "الطابعة لم تعلن دقاتها المدعومة.", chosenSnapshot.capabilitySource, textEn = "The printer did not declare the resolutions it supports.")
        }
        if (needs.collate == true && chosenSnapshot.supportsCollate == null) {
            warnings += Reason("COLLATE_UNCONFIRMED", "الطابعة لم تؤكد دعم ترتيب النسخ.", chosenSnapshot.capabilitySource, textEn = "The printer did not confirm that it supports collating copies.")
        }
        if (needs.scaling != null && chosenSnapshot.supportedScalings == null) {
            warnings += Reason("SCALING_UNCONFIRMED", "الطابعة لم تعلن أنماط التحجيم المدعومة.", chosenSnapshot.capabilitySource, textEn = "The printer did not declare the scaling modes it supports.")
        }
        if (needs.marginsMm != null && chosenSnapshot.minMarginMm == null) {
            warnings += Reason("MARGIN_UNCONFIRMED", "الطابعة لم تعلن أقل هامش تدعمه.", chosenSnapshot.capabilitySource, textEn = "The printer did not declare the smallest margin it supports.")
        }
        if (!needs.finishing.isNullOrBlank() && chosenSnapshot.supportedFinishings == null) {
            warnings += Reason("FINISHING_UNCONFIRMED", "الطابعة لم تعلن التشطيبات المدعومة.", chosenSnapshot.capabilitySource, textEn = "The printer did not declare the finishing it supports.")
        }
        // 29.5 / 30.5: capability values that came from a model file or an old read are shown as what
        // they are. When the document depends on one of them, the user is told the result may differ
        // instead of being told the printer is confirmed.
        val chosenTrust = chosenSnapshot.capabilityTrust
        if (chosenTrust != null && !chosenTrust.liveConfirmed) {
            warnings += Reason(
                "CAPABILITY_NOT_LIVE_CONFIRMED",
                chosenTrust.note,
                chosenTrust.protocol.ifBlank { chosenSnapshot.capabilitySource },
                textEn = chosenTrust.noteEn
            )
            if (needs.colorContent == true && chosenSnapshot.supportsColor == true) {
                warnings += Reason(
                    "COLOR_FROM_INFERENCE",
                    "دعم الألوان هنا غير مؤكد من الطابعة نفسها؛ قد يخرج المستند رماديًا.",
                    chosenSnapshot.capabilitySource,
                    textEn = "Colour support here is not confirmed by the printer itself; the document may come out grey."
                )
            }
        }
        tray.warning?.let { warnings += it }
        // 6k0-consumers: a partly full output path is a warning, not a stop. The printer has somewhere
        // to put the sheet; the user should still know one bin is out of room.
        outputBinWarnings(chosenSnapshot).forEach { warnings += it }
        // 6k0b: an IPP printer may report the output area without a bin list at all.
        if (chosenSnapshot.stateReasons.any { it.trim().equals("output-area-almost-full", ignoreCase = true) }) {
            warnings += Reason(
                "OUTPUT_AREA_ALMOST_FULL",
                "الطابعة تعلن أن منطقة الإخراج تقترب من الامتلاء؛ أفرغها إن أمكن.",
                chosenSnapshot.stateSource,
                textEn = "The printer reports that the output area is nearly full; empty it if you can."
            )
        }

        val closeScores = runnerUp != null && (best.score - runnerUp.score) < policy.closeScoreGap
        val topIsBusy = chosenSnapshot.operationalState.trim().uppercase() in setOf("PROCESSING", "BUSY") ||
            (chosenSnapshot.queuedJobs ?: 0) > 0
        val autoPickAllowed = when {
            policy.allowAutoSwitchWhenBusy -> !closeScores
            topIsBusy -> false
            else -> !closeScores
        }

        val needsConfirmation = closeScores || !autoPickAllowed ||
            tray.trayId == null ||
            (needs.colorContent == true && chosenSnapshot.supportsColor == null) ||
            (needs.wantsDuplex && chosenSnapshot.supportsDuplex == null) ||
            (needs.colorContent == true && chosenSnapshot.supportsColor == true &&
                chosenTrust != null && !chosenTrust.liveConfirmed) ||
            overApprovalLimit ||
            chosenSnapshot.snapshotAgeSeconds > policy.staleAfterSeconds

        // 7a P1: every input here is something a printer reported or that we inferred from it.
        // Claiming CONFIRMED told the user a guess was a fact; the highest this engine may claim is
        // REPORTED. CONFIRMED stays in the enum for callers that verify against the device directly.
        val confidence = FactConfidence.REPORTED

        val explanation = mutableListOf<String>()
        explanation += "الطابعة المختارة: ${chosenSnapshot.displayName}."
        best.reasons.take(3).forEach { explanation += "• ${it.textAr}" }
        if (tray.trayId != null) {
            explanation += "الدرج: ${tray.trayName}."
            tray.reasons.take(2).forEach { explanation += "• ${it.textAr}" }
        } else {
            explanation += "لم يُحدَّد درج: ${tray.warning?.textAr ?: "لا درج مطابق معلن."}"
        }
        warnings.forEach { explanation += "تنبيه: ${it.textAr}" }
        if (closeScores && runnerUp != null) {
            val gap = ((best.score - runnerUp.score) * 10).toInt() / 10.0
            explanation += "الفارق بين أفضل طابعتين صغير ($gap نقطة)؛ الاختيار لك."
        }
        // 30.4: the score orders printers. It does not promise a time or a quality.
        explanation += "الدرجات ترتيب نسبي بين الطابعات، وليست ضمانًا للوقت أو الجودة."

        // 34.26: what the margin will be on this printer's path, and where the LIMIT came from.
        // needs.marginsMm is deliberately not consulted: that is the content's requirement, and
        // joining the two would turn a clamped request into a refusal.
        val margin = marginFor(chosenSnapshot.protocol, chosenSnapshot.marginValues, requestedMarginMm)
        return PrintDecision(
            requestedMarginMm = requestedMarginMm,
            appliedMarginMm = margin?.appliedMm,
            marginLimitSource = margin?.limitSource?.name,
            marginClamped = margin?.clamped ?: false,
            marginNote = margin?.noteAr.orEmpty(),
            marginNoteEn = margin?.noteEn.orEmpty(),
            chosenPrinterId = chosenSnapshot.printerId,
            chosenPrinterName = chosenSnapshot.displayName,
            eligible = eligible,
            rejected = rejected,
            tray = tray,
            duplex = duplexOut,
            color = colorOut,
            warnings = warnings,
            explanation = explanation,
            snapshotFacts = snapshotFacts(chosenSnapshot, tray),
            needsUserConfirmation = needsConfirmation,
            autoPickAllowed = autoPickAllowed,
            confidence = confidence
        )
    }

    /**
     * Spec 34.26: what this path can honestly do with [requestedMarginMm].
     *
     * Null in, null out: a user who asked for nothing sends nothing, and the printer default applies
     * exactly as it did before this existed. A path that cannot carry a margin at all answers with
     * PATH_CANNOT_CARRY and the note that says so, rather than an "unavailable" with no reason.
     */
    fun marginFor(protocol: String, advertised: MarginValues?, requestedMarginMm: Int?): MarginChoice? {
        if (requestedMarginMm == null) return null
        return when (protocol.trim().uppercase()) {
            // 34.26: the choice is made against the values the printer advertised on every edge, in
            // hundredths, because that is the unit the advertisement itself is in.
            "IPP" -> MarginPolicy.resolveIpp(requestedMarginMm * 100, advertised)
            else -> MarginPolicy.resolveBytesOnly(requestedMarginMm)
        }
    }

    private fun evaluate(
        snapshot: PrinterSnapshot,
        needs: JobNeeds,
        policy: DecisionPolicy
    ): PrinterEvaluation {
        val blockers = mutableListOf<Reason>()
        val reasons = mutableListOf<Reason>()

        if (snapshot.reachable == false) {
            blockers += Reason("PRINTER_OFFLINE", "الطابعة غير متاحة على الشبكة.", snapshot.stateSource, textEn = "The printer is not reachable on the network.")
        }
        snapshot.stateReasons.filter { isHardStop(it) }.forEach { stop ->
            blockers += Reason("STATE_BLOCKS_PRINTING", "حالة تمنع الطباعة الآن: $stop.", snapshot.stateSource, params = mapOf("state" to stop), textEn = "A state that stops printing now: $stop.")
        }

        if (needs.colorContent == true && snapshot.supportsColor == false) {
            blockers += Reason("COLOR_UNSUPPORTED", "المستند ملوّن والطابعة لا تدعم الألوان.", snapshot.capabilitySource, textEn = "The document is in colour and the printer does not support colour.")
        }
        if (needs.wantsDuplex && snapshot.supportsDuplex == false) {
            blockers += Reason("DUPLEX_UNSUPPORTED", "الوجهين مطلوب والطابعة لا تدعمه.", snapshot.capabilitySource, textEn = "Two-sided printing is required and the printer does not support it.")
        }
        // 34.11: a flip edge is refused only when the printer listed its edges and the wanted one is not there.
        val edges = snapshot.supportedFlipEdges
        if (needs.wantsDuplex && needs.flipEdge != null && edges != null && needs.flipEdge !in edges) {
            blockers += Reason("FLIP_EDGE_UNSUPPORTED", "اتجاه التقليب المطلوب (${needs.flipEdge}) غير مدعوم في هذه الطابعة.", snapshot.capabilitySource, textEn = "The flip edge requested (${needs.flipEdge}) is not supported on this printer.")
        }
        // 32.3: layout. Refused when the printer reported it cannot, never approximated or clipped.
        needs.scaling?.let { wanted ->
            val reported = snapshot.supportedScalings
            if (reported != null && reported.none { it.equals(wanted, ignoreCase = true) }) {
                blockers += Reason(
                    "SCALING_UNSUPPORTED",
                    "التحجيم المطلوب ($wanted) غير مدعوم في هذه الطابعة.",
                    snapshot.capabilitySource,
                    mapOf("mode" to wanted),
                    textEn = "The requested scaling ($wanted) is not supported on this printer."
                )
            }
        }
        needs.marginsMm?.let { wanted ->
            val min = snapshot.minMarginMm
            if (min != null && wanted < min) {
                blockers += Reason("MARGIN_UNSUPPORTED", "الهامش المطلوب ($wanted مم) أصغر من أقل هامش تطبعه هذه الطابعة ($min مم).", snapshot.capabilitySource, textEn = "The margin requested ($wanted mm) is smaller than the smallest margin this printer prints ($min mm).")
            }
        }
        // 30.2: collation and finishing are hard constraints only when the printer said no. Not
        // reporting them is unknown, which becomes a warning later and never a rejection.
        if (needs.collate == true && snapshot.supportsCollate == false) {
            blockers += Reason("COLLATE_UNSUPPORTED", "الترتيب (Collate) مطلوب والطابعة لا تدعمه.", snapshot.capabilitySource, textEn = "Collating is required and the printer does not support it.")
        }
        needs.finishing?.takeIf { it.isNotBlank() }?.let { wanted ->
            val reported = snapshot.supportedFinishings
            if (reported != null && reported.none { it.equals(wanted, ignoreCase = true) }) {
                blockers += Reason("FINISHING_UNSUPPORTED", "التشطيب $wanted مطلوب والطابعة لا تعلنه.", snapshot.capabilitySource, textEn = "The finishing $wanted is required and the printer does not declare it.")
            }
        }
        // 30.2: weight. Blocked only when every tray reported a weight and none is close to the one
        // needed; a tray with no reported weight keeps the printer eligible (unknown, not a mismatch).
        needs.mediaWeightGsm?.let { wanted ->
            val weights = snapshot.trays.map { it.mediaWeightGsm }
            if (weights.isNotEmpty() && weights.all { it != null } &&
                weights.none { kotlin.math.abs(it!! - wanted) <= wanted / 10 }
            ) {
                blockers += Reason("WEIGHT_UNSUPPORTED", "لا درج معلن يحمل ورقًا بوزن $wanted جم.", snapshot.stateSource, textEn = "No declared tray carries paper of $wanted g.")
            }
        }
        // 7a3: block only when the printer's list is readable and really lacks the size. An
        // unreadable entry is unknown, not a mismatch, so it must not reject the printer.
        if (needs.mediaSize != null && snapshot.supportedMediaSizes != null) {
            val verdicts = snapshot.supportedMediaSizes.mapNotNull { MediaSizeKey.compatible(needs.mediaSize, it) }
            // 7a4: block only when EVERY entry was readable and none matched. One readable "no" next
            // to an unreadable entry is not proof: the unreadable one may be the tray we need.
            val allReadable = verdicts.size == snapshot.supportedMediaSizes.size
            if (verdicts.isNotEmpty() && allReadable && verdicts.none { it }) {
                blockers += Reason("SIZE_UNSUPPORTED", "الطابعة لا تعلن دعم مقاس ${needs.mediaSize}.", snapshot.capabilitySource, textEn = "The printer does not declare support for the size ${needs.mediaSize}.")
            }
        }
        if (needs.mediaType != null && snapshot.supportedMediaTypes != null &&
            snapshot.supportedMediaTypes.none { it.equals(needs.mediaType, ignoreCase = true) }
        ) {
            blockers += Reason("MEDIA_UNSUPPORTED", "الطابعة لا تعلن دعم نوع الوسيط ${needs.mediaType}.", snapshot.capabilitySource, textEn = "The printer does not declare support for the media type ${needs.mediaType}.")
        }
        if (needs.mediaSize != null && snapshot.supportedMediaSizes == null) {
            val reportedSizes = snapshot.trays.mapNotNull { it.mediaSize?.trim() }.filter { it.isNotEmpty() }
            val verdicts = reportedSizes.mapNotNull { MediaSizeKey.compatible(needs.mediaSize, it) }
            val allReadable = verdicts.size == reportedSizes.size
            if (verdicts.isNotEmpty() && allReadable && verdicts.none { it }) {
                blockers += Reason("NO_TRAY_WITH_SIZE", "لا درج معلن يحتوي ${needs.mediaSize}.", snapshot.stateSource, textEn = "No declared tray holds ${needs.mediaSize}.")
            }
        }

        // 29.2 / 30.2: every distinct page size inside the document has to be one the printer lists,
        // under the same rule as the main size: a rejection needs a fully readable list with no match.
        // Orientation is deliberately not a constraint: it is not a printer capability, the page is
        // rotated to fit, so it is recorded in the plan and never used to reject a printer.
        if (snapshot.supportedMediaSizes != null) {
            needs.pageSizes.filter { it.isNotBlank() && it != needs.mediaSize }.distinct().forEach { size ->
                val verdicts = snapshot.supportedMediaSizes.mapNotNull { MediaSizeKey.compatible(size, it) }
                val allReadable = verdicts.size == snapshot.supportedMediaSizes.size
                if (verdicts.isNotEmpty() && allReadable && verdicts.none { it }) {
                    blockers += Reason("PAGE_SIZE_UNSUPPORTED", "الطابعة لا تعلن دعم مقاس $size الموجود في المستند.", snapshot.capabilitySource, textEn = "The printer does not declare support for the size $size the document uses.")
                }
            }
        }
        // 30.2: resolution. Rejected only when the printer reported its resolutions and the best one
        // is below what the job needs.
        needs.minDpi?.let { wanted ->
            val reported = snapshot.supportedResolutionsDpi
            if (reported != null && reported.isNotEmpty() && reported.max() < wanted) {
                blockers += Reason("RESOLUTION_UNSUPPORTED", "المهمة تحتاج $wanted نقطة/بوصة وأعلى دقة معلنة ${reported.max()}.", snapshot.capabilitySource, textEn = "The job needs $wanted dpi and the highest declared resolution is ${reported.max()}.")
            }
        }
        // 6k0-consumers: the tray JSON has carried one entry per output bin since 6k0, but nothing read
        // them, so a printer with every bin full was still chosen and the job stalled on the far side. A
        // bin is full only when the printer says FULL: an unreported bin is unknown, not full and not empty.
        val bins = snapshot.outputBins
        if (bins.isNotEmpty() && bins.all { it.state.trim().uppercase() == BIN_FULL }) {
            blockers += Reason(
                "OUTPUT_BIN_FULL",
                "كل درجات الإخراج المذكورة ممتلئة (${bins.joinToString("، ") { binName(it) }})؛ لا مكان للورق. " +
                    "أفرغها ثم أعد المحاولة. آخر قراءة قبل ${snapshot.snapshotAgeSeconds} ثانية.",
                bins.first().source,
                textEn = "Every output bin named is full (${bins.joinToString(", ") { binName(it) }}); there is no room for paper. Empty them and try again. Last reading ${snapshot.snapshotAgeSeconds} seconds ago."
            )
        }

        if (blockers.isNotEmpty()) {
            return PrinterEvaluation(snapshot.printerId, snapshot.displayName, false, 0.0, blockers, reasons)
        }

        // 36.6: every score change goes through one recorder, so the decision payload can say which
        // weights the score was actually built from, and how much each contributed. The arithmetic is
        // unchanged: `score` is the same sum it was before, and `used` is an audit trail of it.
        var score = 50.0
        val used = mutableListOf(ScoreWeight("base", 1.0, 50.0))
        fun record(dimension: String, weight: Double, points: Double) {
            score += points
            used += ScoreWeight(dimension, weight, points)
        }

        val queued = snapshot.queuedJobs
        if (queued != null) {
            record("queue", policy.weights.queue, -(queued.coerceIn(0, 10) * policy.weights.queue))
            reasons += Reason("QUEUE", "الطابور معلن: $queued مهمة.", snapshot.stateSource, textEn = "The queue is declared: $queued jobs.")
        } else {
            record("queue", policy.weights.queue, -2.0 * policy.weights.queue)
            reasons += Reason("QUEUE_UNKNOWN", "عدد مهام الطابور غير معلن؛ لم أفترض أنه فارغ.", null, textEn = "The number of queued jobs is not declared; I did not assume the queue is empty.")
        }

        // 30.7: the printer's own wait estimate is a cost, scored under the queue weight and always
        // labelled an estimate. A long wait is not a rejection; a missing one is not a short wait.
        val expectedRemainingMs = snapshot.expectedRemainingMs
        if (expectedRemainingMs != null) {
            val waitMinutes = (expectedRemainingMs / 60_000L).coerceAtLeast(0L)
            record("queue", policy.weights.queue, -(waitMinutes.coerceAtMost(30L) / 5.0 * policy.weights.queue))
            reasons += Reason(
                "QUEUE_ESTIMATE",
                "تقدير الطابعة: نحو $waitMinutes دقيقة حتى ينتهي ما قبل هذه المهمة (تقدير لا قراءة).",
                snapshot.stateSource,
                textEn = "The printer's estimate: about $waitMinutes minutes until what is ahead of this job finishes (an estimate, not a reading)."
            )
        }

        val matchingTrays = snapshot.trays.filter { trayMatches(needs, it) }
        // 7a P1: RFC 3805 says levelPercent 0 is empty. A reported-empty tray must never be chosen.
        val bestTray = matchingTrays.filter { (it.levelPercent ?: 1) > 0 }.maxByOrNull { it.levelPercent ?: -1 }
        val fill = bestTray?.levelPercent
        if (fill != null) {
            record("resources", policy.weights.resources, (fill.coerceIn(0, 100) / 100.0) * 6.0 * policy.weights.resources)
            reasons += Reason("RESOURCES", "الدرج ${bestTray.name}: ${fill}% معلن.", bestTray.source, textEn = "Tray ${bestTray.name}: ${fill}% declared.")
        } else {
            record("resources", policy.weights.resources, -1.0 * policy.weights.resources)
            reasons += Reason("RESOURCES_UNKNOWN", "مستوى الورق غير معلن على الأدراج المطابقة.", null, textEn = "The paper level is not declared on the matching trays.")
        }

        if (snapshot.snapshotAgeSeconds > policy.staleAfterSeconds) {
            record("freshness", policy.weights.freshness, -5.0 * policy.weights.freshness)
            reasons += Reason("STALE", "بيانات الطابعة عمرها ${snapshot.snapshotAgeSeconds} ثانية.", snapshot.stateSource, textEn = "The printer's data is ${snapshot.snapshotAgeSeconds} seconds old.")
        } else {
            record("freshness", policy.weights.freshness, 2.0 * policy.weights.freshness)
        }

        // 30.5: capability evidence enters the choice by its provenance. A fresh confirmation from the
        // printer is worth something; a model-file guess is worth less than saying nothing was verified.
        val trust = snapshot.capabilityTrust
        if (trust != null) {
            record(
                "capability",
                policy.weights.capability,
                CapabilityTrustRules.scoreAdjustment(trust) * policy.weights.capability
            )
            reasons += Reason(
                "CAPABILITY_TRUST",
                trust.note,
                trust.protocol.ifBlank { snapshot.capabilitySource },
                params = mapOf("source" to trust.source.name, "noteAr" to trust.note, "noteEn" to trust.noteEn),
                textEn = trust.noteEn
            )
        }

        // 6k0b: a partly full output path costs a little score, the way stale state does, because the paper
        // may be routed into the bin that is already full. It is not a stop: another bin may take it.
        val fullBins = snapshot.outputBins.filter { it.state.trim().uppercase() == BIN_FULL }
        if (fullBins.isNotEmpty()) {
            record("resources", policy.weights.resources, -2.0 * policy.weights.resources)
            reasons += Reason(
                "OUTPUT_BIN_FULL",
                "درج إخراج ممتلئ: ${fullBins.joinToString("، ") { binName(it) }}.",
                fullBins.first().source,
                textEn = "Output bin full: ${fullBins.joinToString(", ") { binName(it) }}."
            )
        }

        val (protocolScore, protocolLabel, protocolLabelEn) = protocolWeight(snapshot.protocol)
        record("reliability", policy.weights.reliability, protocolScore * policy.weights.reliability)
        reasons += Reason("PROTOCOL", "الاتصال: $protocolLabel.", null, textEn = "Connection: $protocolLabelEn.")

        // These two are flat nudges, not weighted ones: the weight recorded for them is the 1.0 that
        // was actually applied, so the sum of the recorded points still equals the score.
        if (snapshot.supportsColor != null) record("capability_reported_color", 1.0, 1.0)
        if (snapshot.supportsDuplex != null) record("capability_reported_duplex", 1.0, 1.0)
        if (snapshot.isDefault) {
            record("preference", policy.weights.preference, 3.0 * policy.weights.preference)
            reasons += Reason("DEFAULT", "هي الطابعة الافتراضية للمستخدم.", null, textEn = "It is the user's default printer.")
        }
        // 29.6: the printer the user named by hand outranks the system default. It is still only a
        // score: a hard constraint above has already rejected it if it cannot take the job.
        if (policy.preferredPrinterId != null && snapshot.printerId == policy.preferredPrinterId) {
            record("preference", policy.weights.preference, 6.0 * policy.weights.preference)
            reasons += Reason("PREFERRED", "هذه هي الطابعة التي تفضّلها.", null, textEn = "This is the printer you prefer.")
        }

        return PrinterEvaluation(
            snapshot.printerId, snapshot.displayName, true, score, emptyList(), reasons, weights = used
        )
    }

    private fun trayMatches(needs: JobNeeds, tray: ReportedTray): Boolean {
        if (needs.mediaSize != null) {
            val size = tray.mediaSize ?: return false
            if (!MediaSizeKey.sameSize(needs.mediaSize, size)) return false
        }
        if (needs.mediaType != null) {
            val type = tray.mediaType ?: return false
            if (!type.equals(needs.mediaType, ignoreCase = true)) return false
        }
        if (tray.ready == false) return false
        return true
    }

    /**
     * 6k0-consumers: what the reported output bins say about finishing this job.
     *
     * Silence when the printer reports no bin at all: many do not, and inventing a warning for them
     * would be noise. A bin the printer named but did not describe is reported as unknown, because the
     * app cannot tell whether there is room.
     */
    private fun outputBinWarnings(snapshot: PrinterSnapshot): List<Reason> {
        val bins = snapshot.outputBins
        if (bins.isEmpty()) return emptyList()
        val full = bins.filter { it.state.trim().uppercase() == BIN_FULL }
        if (full.isNotEmpty()) {
            return listOf(
                Reason(
                    "OUTPUT_BIN_FULL",
                    "درج الإخراج ${full.joinToString("، ") { binName(it) }} ممتلئ؛ قد تتوقف الطابعة إن كان " +
                        "الدرج الممتلئ هو الذي ستخرج إليه الأوراق.",
                    full.first().source,
                    textEn = "The output bin ${full.joinToString(", ") { binName(it) }} is full; the printer may stop if the full bin is where the sheets go."
                )
            )
        }
        val usable = bins.any { it.state.trim().uppercase() in BIN_ROOM_STATES }
        if (usable) return emptyList()
        return listOf(
            Reason(
                "OUTPUT_BIN_UNKNOWN",
                "حالة درج الإخراج غير معلنة من الطابعة؛ لم أفترض أن به مساحة.",
                bins.first().source,
                textEn = "The output bin state is not declared by the printer; I did not assume it has room."
            )
        )
    }

    /** A bin the printer did not name is still a bin: it must never render as an empty parenthesis. */
    private fun binName(bin: ReportedBin): String = bin.name.trim().ifBlank { "?" }

    private fun chooseTray(needs: JobNeeds, snapshot: PrinterSnapshot, policy: DecisionPolicy): TrayDecision {
        if (snapshot.trays.isEmpty()) {
            return TrayDecision(
                null, null, emptyList(),
                Reason("TRAYS_NOT_REPORTED", "الطابعة لا تعلن أدراجها؛ اختر الدرج بنفسك.", snapshot.stateSource, textEn = "The printer does not declare its trays; choose the tray yourself.")
            )
        }
        val matching = snapshot.trays.filter { trayMatches(needs, it) }
        val emptied = matching.filter { it.levelPercent != null && it.levelPercent <= 0 }
        if (matching.isEmpty()) {
            val known = snapshot.trays.joinToString("، ") { tray ->
                "${tray.name}: ${tray.mediaSize ?: "مقاس غير معلن"}"
            }
            val knownEn = snapshot.trays.joinToString(", ") { tray ->
                "${tray.name}: ${tray.mediaSize ?: "size not declared"}"
            }
            return TrayDecision(
                null, null, emptyList(),
                Reason("NO_MATCHING_TRAY", "لا درج مطابق للمطلوب. الأدراج المعلنة: $known.", snapshot.stateSource, textEn = "No tray matches what was asked. Declared trays: $knownEn.")
            )
        }
        // 7a P1: RFC 3805 levelPercent 0 is empty. Never choose an empty tray, and say so.
        val usable = matching.filter { (it.levelPercent ?: 1) > 0 }
        if (usable.isEmpty()) {
            return TrayDecision(
                null, null, emptyList(),
                Reason(
                    "TRAY_EMPTY",
                    "كل درج مطابق معلن فارغ: ${matching.joinToString("، ") { it.name }}. أعد التعبئة أو اختر درجًا آخر.",
                    matching.first().source,
                    textEn = "Every matching tray is declared empty: ${matching.joinToString(", ") { it.name }}. Refill it or choose another tray."
                )
            )
        }
        val chosen = usable.sortedWith(
            compareByDescending<ReportedTray> { it.levelPercent ?: -1 }.thenBy { it.name }
        ).first()
        val reasons = mutableListOf<Reason>()
        reasons += Reason(
            "TRAY_MATCH",
            "${chosen.name}: مقاس ${chosen.mediaSize ?: "غير معلن"}، نوع ${chosen.mediaType ?: "غير معلن"}.",
            chosen.source,
            textEn = "${chosen.name}: size ${chosen.mediaSize ?: "not declared"}, type ${chosen.mediaType ?: "not declared"}."
        )
        if (chosen.levelPercent != null) {
            reasons += Reason("TRAY_LEVEL", "المستوى المعلن ${chosen.levelPercent}%.", chosen.source, textEn = "The declared level is ${chosen.levelPercent}%.")
        }
        var warning: Reason? = null
        if (emptied.isNotEmpty() && emptied.none { it.name == chosen.name }) {
            reasons += Reason(
                "TRAY_EMPTY",
                "درج ${emptied.joinToString(", ") { it.name }} يطابق الطلب لكنه معلن فارغ؛ لم يُختر.",
                emptied.first().source,
                textEn = "Tray ${emptied.joinToString(", ") { it.name }} matches the request but is declared empty; it was not chosen."
            )
        }
        if (chosen.levelPercent == null) {
            warning = Reason("TRAY_LEVEL_UNKNOWN", "كمية الورق في ${chosen.name} غير معلنة.", chosen.source, textEn = "The amount of paper in ${chosen.name} is not declared.")
        } else if (chosen.levelPercent <= policy.lowPaperThresholdPercent) {
            warning = Reason("TRAY_LOW", "ورق ${chosen.name} منخفض (${chosen.levelPercent}%).", chosen.source, textEn = "Paper in ${chosen.name} is low (${chosen.levelPercent}%).")
        }
        return TrayDecision(chosen.id, chosen.name, reasons, warning)
    }

    private fun supplyWarnings(
        needs: JobNeeds,
        snapshot: PrinterSnapshot,
        colorOut: Boolean,
        policy: DecisionPolicy
    ): List<Reason> {
        val neededChannels = if (colorOut) null else setOf("k", "black", "bk")
        val out = mutableListOf<Reason>()
        snapshot.supplies.forEach { supply ->
            val channel = supply.channel.trim().lowercase()
            val needed = neededChannels == null || channel in neededChannels || supply.kind != SupplyKind.INK && supply.kind != SupplyKind.TONER
            if (!needed) return@forEach
            val level = supply.levelPercent ?: run {
                out += Reason(
                    "SUPPLY_UNKNOWN",
                    "مستوى ${supply.channel} غير معلن من الطابعة.",
                    supply.source,
                    params = mapOf("channel" to supply.channel),
                    textEn = "The ${supply.channel} level is not declared by the printer."
                )
                return@forEach
            }
            if (level <= policy.lowSupplyThresholdPercent) {
                out += Reason(
                    "SUPPLY_LOW",
                    "${supply.channel}: ${level}% فقط. قد لا تكفي هذه المهمة.",
                    supply.source,
                    params = mapOf("channel" to supply.channel, "level" to level.toString()),
                    textEn = "${supply.channel}: only ${level}%. This job may not have enough."
                )
            }
        }
        return out
    }

    private fun snapshotFacts(snapshot: PrinterSnapshot, tray: TrayDecision): List<String> = buildList {
        add("printer=${snapshot.printerId} name=${snapshot.displayName}")
        // 29.3 / 29.11: the identity the decision was built on, only for the parts that were reported.
        if (snapshot.manufacturer != null || snapshot.model != null || snapshot.firmware != null || snapshot.accessories != null) {
            add(
                "identity manufacturer=${snapshot.manufacturer ?: "unknown"} model=${snapshot.model ?: "unknown"} " +
                    "firmware=${snapshot.firmware ?: "unknown"} accessories=${snapshot.accessories?.joinToString(",") ?: "unknown"}"
            )
        }
        add("state=${snapshot.operationalState} reasons=${snapshot.stateReasons.joinToString(",")} source=${snapshot.stateSource} age=${snapshot.snapshotAgeSeconds}s")
        add("queue=${snapshot.queuedJobs ?: "unknown"}")
        add("queueEstimateMs=${snapshot.expectedRemainingMs ?: "unknown"}")
        snapshot.capabilityTrust?.let { trust ->
            add(
                "capabilityTrust=${trust.source.name} protocol=${trust.protocol.ifBlank { "unknown" }} " +
                    "freshness=${trust.freshness.name} ageMs=${trust.ageMs} liveConfirmed=${trust.liveConfirmed}"
            )
        }
        add("protocol=${snapshot.protocol}")
        add("color=${snapshot.supportsColor ?: "unknown"} duplex=${snapshot.supportsDuplex ?: "unknown"} source=${snapshot.capabilitySource}")
        add("trays=${snapshot.trays.joinToString("; ") { "${it.name}:${it.mediaSize ?: "?"}/${it.mediaType ?: "?"}/${it.levelPercent ?: "?"}%" }}")
        add("chosenTray=${tray.trayId ?: "none"}")
        add("supplies=${snapshot.supplies.joinToString("; ") { "${it.channel}:${it.levelPercent ?: "?"}%" }}")
        // 6k0-consumers: the output bins are part of the facts the decision was built on.
        if (snapshot.outputBins.isNotEmpty()) {
            add("outputBins=${snapshot.outputBins.joinToString("; ") { "${binName(it)}:${it.state}" }}")
        }
    }
}

/** Where a fact came from and how much it should be trusted. */
enum class FactConfidence { CONFIRMED, REPORTED, ESTIMATED, UNKNOWN }

/** IPP severity carried by a state reason's suffix. */
private enum class StateSeverity { ERROR, WARNING, REPORT, UNKNOWN }

enum class SupplyKind { INK, TONER, DRUM, FUSER, WASTE_TONER, MAINTENANCE_KIT, OTHER }

/** One reported supply level. `levelPercent == null` means the printer did not report it. */
data class ReportedSupply(
    val channel: String,
    val kind: SupplyKind = SupplyKind.INK,
    val levelPercent: Int? = null,
    val source: String = "",
    val ageSeconds: Long = 0,
    /** 31.7: the cartridge name the printer itself gave (marker-names), e.g. "Black Cartridge HP 26A". */
    val name: String? = null
)

/** One input tray. Null fields mean "not reported", never 0. */
data class ReportedTray(
    val id: String,
    val name: String,
    val mediaSize: String? = null,
    val mediaType: String? = null,
    val levelPercent: Int? = null,
    val ready: Boolean? = null,
    val source: String = "",
    val ageSeconds: Long = 0,
    /** 31.1: what kind of feed this is, from its reported label; UNKNOWN when the label says nothing. */
    val kind: TrayKind = TrayKind.UNKNOWN,
    /** 31.2: reported paper weight in g/m2; null means the printer did not say. */
    val mediaWeightGsm: Int? = null
)

/** One output bin (spec 5.4). */
data class ReportedBin(
    val name: String,
    val state: String = "NOT_REPORTED",
    val freePercent: Int? = null,
    val source: String = "",
    val ageSeconds: Long = 0
)

/**
 * Live state and confirmed capabilities for one printer, as last read.
 * `null` capabilities mean the printer/protocol never told us; the engine then refuses to assume.
 *
 * Built in exactly one place, [PrintDecisionInputs.snapshot], which maps the stored device into this
 * shape and is where the capability trust and the queue estimate land. The constructor is internal so
 * no other module can build one: a second builder is how two plans end up computed from two different
 * shapes of the same printer. Kotlin has no package-private, so inside this module the single builder
 * is held by review and by a one-line check, `rg 'PrinterSnapshot\(' app/src`, which should only ever
 * match that builder and the tests in this package.
 */
data class PrinterSnapshot internal constructor(
    val printerId: String,
    val displayName: String,
    val protocol: String = "",
    val reachable: Boolean? = null,
    val operationalState: String = "UNKNOWN",
    val stateReasons: List<String> = emptyList(),
    val trays: List<ReportedTray> = emptyList(),
    val outputBins: List<ReportedBin> = emptyList(),
    val supplies: List<ReportedSupply> = emptyList(),
    val supportedMediaSizes: List<String>? = null,
    val supportedMediaTypes: List<String>? = null,
    val supportsColor: Boolean? = null,
    val supportsDuplex: Boolean? = null,
    val queuedJobs: Int? = null,
    val isDefault: Boolean = false,
    val stateSource: String = "",
    val capabilitySource: String = "",
    val snapshotAgeSeconds: Long = 0,
    /**
     * 30.7: the printer's own estimate of how long its queue still needs, in milliseconds. null means
     * nobody estimated it, which is not the same as no wait and never scores as one.
     */
    val expectedRemainingMs: Long? = null,
    /**
     * 29.5 / 30.5: where this printer's capability values came from, how old they are, and whether the
     * printer itself confirmed them. null means no trust was computed, which claims nothing either way.
     */
    val capabilityTrust: CapabilityTrust? = null,
    /** 34.26: null means the printer never said whether it collates; recovery then asks instead of assuming. */
    val supportsCollate: Boolean? = null,
    /** 34.26: finishings the printer reported (e.g. "staple"); null means not reported, never "none". */
    val supportedFinishings: List<String>? = null,
    /** 29.3: who made it, as far as the app knows. null means unknown, never a guess. */
    val manufacturer: String? = null,
    /** 29.3: the model, and [modelSource] says whether it is a catalog match or only a hint. */
    val model: String? = null,
    val modelSource: String = "",
    /** 29.3: null because the app stores no firmware version today; nothing fills this by inference. */
    val firmware: String? = null,
    /** 29.3: installed accessories (duplex unit, finisher...) when the printer reported them; null = not reported. */
    val accessories: List<String>? = null,
    /**
     * 29.3: the region the device is set for. No stored fact names one today - not the model, not the serial,
     * not the capability reply - so nothing fills it and it stays null. The field exists so a source that
     * reports a region has one place to land, and so a reader can tell "not reported" from "not modelled".
     */
    val region: String? = null,
    /** 30.2: resolutions the printer reported, in dpi; null means not reported. */
    val supportedResolutionsDpi: List<Int>? = null,
    /** 34.11: duplex flip edges the printer reported, "long" and/or "short". null means not reported, never "both". */
    val supportedFlipEdges: Set<String>? = null,
    /** 32.3: scaling modes the printer reported ("fit", "actual", "custom"). null means not reported, never "all". */
    val supportedScalings: Set<String>? = null,
    /** 32.3: the smallest margin the printer can print to, in mm. null means not reported. */
    val minMarginMm: Int? = null,
    /**
     * 34.26: the margins this printer advertised per edge, in hundredths of a millimetre, or null when
     * it stated none on every edge. [minMarginMm] stays the whole-millimetre floor a content requirement
     * is checked against; this is the set a user's own choice is made from.
     */
    val marginValues: MarginValues? = null
)

/** What the document needs (spec §32 output, filled by the document engine or the UI). */
data class JobNeeds(
    val pages: Int? = null,
    val copies: Int = 1,
    val colorContent: Boolean? = null,
    val wantsDuplex: Boolean = false,
    val mediaSize: String? = null,
    val mediaType: String? = null,
    val quality: String? = null,
    val selectedPages: Int? = null,
    /** 34.11: the copies must come out collated. null means the user did not ask. */
    val collate: Boolean? = null,
    /** 29.2: "portrait" or "landscape" when the document dictates it; null when it does not. */
    val orientation: String? = null,
    /** 29.2: distinct page sizes inside the document, when the reader could tell. */
    val pageSizes: List<String> = emptyList(),
    /** 30.2: paper weight the job needs, in g/m2; null means the job does not constrain it. */
    val mediaWeightGsm: Int? = null,
    /** 34.11: a finishing the job needs (e.g. "staple"). null means none was asked for. */
    val finishing: String? = null,
    /** 30.2: the lowest resolution the job needs in dpi; null means the job does not constrain it. */
    val minDpi: Int? = null,
    /** 34.11: duplex flip direction, "long" or "short" edge. null means the user did not choose one. */
    val flipEdge: String? = null,
    /** 29.2: the file's type ("pdf", "docx", "image"), when known. null is unknown and constrains nothing. */
    val fileType: String? = null,
    /** 32.2: orientation of each page ("portrait"/"landscape") when the reader could tell; empty means not read. */
    val pageOrientations: List<String> = emptyList(),
    /** 32.3: the margin the job needs in mm; null means the job does not constrain it. */
    /**
     * Spec 32.3 / 34.26: the margin the CONTENT requires, in mm - never the margin the user asked for.
     *
     * These are different facts and joining them would be wrong in a way the user feels. This value is
     * a constraint: content that cannot be printed inside it (a form with a 2 mm printable area, say) is
     * refused with MARGIN_UNSUPPORTED, because printing it outside those bounds would clip the document.
     * The user's own margin request is a preference and lives in MarginPolicy, where it is clamped to
     * what the printer advertised and reported with both numbers (requested and applied). Wiring a
     * clamped user request into this field would turn "we printed it at 5 mm instead of your 2 mm" into
     * "no", which is the worst answer the app can give for something it could have done.
     */
    val marginsMm: Int? = null,
    /** 32.3: "fit", "actual" or "custom"; null means the user did not choose. */
    val scaling: String? = null,
    /** 32.3: the percentage for "custom". Meaningless, and ignored, for any other mode. */
    val scalingPercent: Int? = null
) {
    /** Pages that will actually come out, when the page count is known. */
    val effectivePages: Int?
        get() = pages?.let { total -> (selectedPages ?: total).coerceAtLeast(0) * copies.coerceAtLeast(1) }
}

/** 29.6: what the user says matters most. It moves weights, never the hard constraints. */
enum class PrintPriority { SPEED, COST, QUALITY, BALANCED }

data class DecisionWeights(
    val queue: Double = 1.0,
    val resources: Double = 1.0,
    val freshness: Double = 1.0,
    val reliability: Double = 1.0,
    val preference: Double = 1.0,
    /** 30.5: how far a capability claim's provenance moves the score. */
    val capability: Double = 1.0
) {
    companion object {
        /** 30.4: the defaults live in one place so field calibration changes one line, not five. */
        val DEFAULT = DecisionWeights()

        /**
         * 29.6: the user's stated priority, mapped onto the weights that actually exist.
         *
         * QUALITY raises freshness and capability rather than a quality score, because this engine
         * has no quality score to raise: what it can honestly say about quality is how recently and
         * how reliably the printer confirmed what it can do. Saying otherwise would be the kind of
         * invented number the whole decision layer exists to avoid.
         */
        fun forPriority(priority: PrintPriority): DecisionWeights = when (priority) {
            PrintPriority.SPEED -> DecisionWeights(queue = 1.6, freshness = 1.2)
            PrintPriority.COST -> DecisionWeights(resources = 1.6)
            PrintPriority.QUALITY -> DecisionWeights(freshness = 1.2, reliability = 1.2, capability = 1.5)
            PrintPriority.BALANCED -> DEFAULT
        }
    }
}

data class DecisionPolicy(
    /**
     * Spec §30.2: a job is never moved to another printer automatically unless the user chose that
     * policy. Default false: a busy printer is reported, not silently swapped.
     */
    val allowAutoSwitchWhenBusy: Boolean = false,
    /**
     * "Low" means at or below this percent (the same "<= 15" the supply display uses), for supplies
     * and for paper. This is the default only: a value the user stored in settings (SettingsStore)
     * still wins over it.
     */
    val lowSupplyThresholdPercent: Int = 15,
    val lowPaperThresholdPercent: Int = 15,
    /** Two printers closer than this are a tie: ask instead of picking. */
    val closeScoreGap: Double = 8.0,
    val staleAfterSeconds: Long = 120,
    val weights: DecisionWeights = DecisionWeights(),
    /** 29.6: the printer the user asked for by name. A bonus, never a way past the hard constraints. */
    val preferredPrinterId: String? = null,
    /** 29.6: above this many pages the user confirms before anything is sent. null means no limit. */
    val approvalPageLimit: Int? = null
)

/**
 * One reason a printer was ruled out, or one note about it.
 *
 * [code] is the stable name of the reason and [params] are the values its sentence needs, so a screen
 * can word it in the language it is showing. [textAr] stays the engine's own sentence: the surfaces
 * that only show text (the comparison rows, the explanation bullets, the job log) keep reading it,
 * and a screen that does not know the code shows it too.
 *
 * Row 50.97: [textEn] is the same sentence in English, written next to the Arabic because the UI is
 * bilingual and the rule is not. Empty means no English was written for this reason, and the panel
 * then shows [textAr] rather than a blank line. The code stays the machine key and is never what the
 * user reads.
 */
data class Reason(
    val code: String,
    val textAr: String,
    val source: String? = null,
    val params: Map<String, String>? = null,
    val textEn: String = ""
)

/**
 * One reason as the bridge sends it.
 *
 * The code, the values its sentence needs and both sentences travel together, so a screen can word
 * the refusal in the language it is showing, and a screen that does not know the code still has the
 * sentence. params is always a map, never null, so the wire shape does not change with the reason.
 */
fun Reason.toWire(): Map<String, Any?> = mapOf(
    "code" to code,
    "text" to textAr,
    "textEn" to textEn,
    "params" to (params ?: emptyMap<String, String>())
)

/**
 * 36.6: one term of a score, named.
 *
 * [weight] is the policy weight that was applied to this term, and [points] is what the term actually
 * moved the score by, weight included. The points of every term, added to the "base" entry, equal the
 * candidate's [PrinterEvaluation.score] exactly, so the payload can show where a score came from
 * instead of asking the user to trust a bare number.
 */
data class ScoreWeight(val dimension: String, val weight: Double, val points: Double)

data class PrinterEvaluation(
    val printerId: String,
    val displayName: String,
    val eligible: Boolean,
    val score: Double,
    val blockers: List<Reason>,
    val reasons: List<Reason>,
    /** 36.6: the weights this score was actually built from. Empty when the printer was not scored. */
    val weights: List<ScoreWeight> = emptyList()
)

data class TrayDecision(
    val trayId: String?,
    val trayName: String?,
    val reasons: List<Reason>,
    val warning: Reason?
)

data class PrintDecision(
    val chosenPrinterId: String?,
    val chosenPrinterName: String?,
    /** Eligible printers, best first. */
    val eligible: List<PrinterEvaluation>,
    /** Printers that failed a hard constraint, with the reason for each. */
    val rejected: List<PrinterEvaluation>,
    val tray: TrayDecision,
    val duplex: Boolean,
    val color: Boolean,
    val warnings: List<Reason>,
    /** User-facing Arabic explanation, one line per point. */
    val explanation: List<String>,
    /** The facts (with source and age) the decision was built on, for later audit. */
    val snapshotFacts: List<String>,
    val needsUserConfirmation: Boolean,
    val autoPickAllowed: Boolean,
    val confidence: FactConfidence,
    /** 34.26: what the user asked for, in mm. null means they asked for no margin - never zero. */
    val requestedMarginMm: Int? = null,
    /** 34.26: what the job will actually carry, in mm. null means no margin is sent. */
    val appliedMarginMm: Int? = null,
    /**
     * 34.26: where the LIMIT on the margin came from - PRINTER_ADVERTISED, APP_CHOSEN or
     * PATH_CANNOT_CARRY. It is never an author: the user chose the value on every path.
     */
    val marginLimitSource: String? = null,
    /** 34.26: true only when the applied margin differs from the requested one. */
    val marginClamped: Boolean = false,
    /** 34.26: the sentence the screen shows about the margin. Empty when there is nothing to say. */
    val marginNote: String = "",
    /**
     * 34.26: the same sentence in English. The UI is bilingual and the rule that produces the sentence
     * lives here, so both languages come from the host and the screen picks one by locale. A second
     * copy of the rule in Dart is exactly what this avoids.
     */
    val marginNoteEn: String = ""
)
