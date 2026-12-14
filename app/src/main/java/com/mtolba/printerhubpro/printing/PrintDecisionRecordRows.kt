package com.mtolba.printerhubpro.printing

/**
 * 36.6: what the decision record keeps for each eligible printer: id, score and the weights the
 * score was built from, in the order the engine produced them. Plain values, so the shape is
 * testable without a JSON library. Nothing is derived here: a printer that was not scored has an
 * empty weights list and the record says so with an empty array, never with made-up weights.
 * Written, not compiled, not run.
 */
object PrintDecisionRecordRows {
    data class Row(val printerId: String, val score: Double, val weights: List<ScoreWeight>)

    fun eligibleRows(eligible: List<PrinterEvaluation>): List<Row> =
        eligible.map { Row(it.printerId, it.score, it.weights) }

    /**
     * 29.11: the stored capability blob as a JSON value, so the record carries what the decision rested on.
     * Blank or unreadable becomes JSON null: the record says it does not know, rather than writing an empty
     * object that would read like "this printer reports no capabilities".
     */
    fun capabilitiesField(capabilitiesJson: String?): Any {
        val text = capabilitiesJson?.trim().orEmpty()
        if (text.isEmpty()) return org.json.JSONObject.NULL
        return runCatching { org.json.JSONObject(text) }.getOrElse { org.json.JSONObject.NULL }
    }

    /**
     * The decision record's own JSON. Pure, so the record's shape can be asserted without a database.
     *
     * [capabilitiesAtDecision] is the chosen printer's stored capability blob at the moment the decision was
     * made (29.11). It is a snapshot on purpose: a later capability read must not rewrite what this decision
     * was made from.
     */
    fun decisionJson(
        decision: PrintDecision,
        capabilitiesAtDecision: String?,
        /** Row 50.25: the page range the job will carry - after any blank pages were left out. */
        pageRange: String? = null,
        /** Row 50.25: the blank pages the scan found, or null when nobody scanned. */
        blankPages: List<Int>? = null
    ): String = org.json.JSONObject().apply {
        // Row 50.25: the page decision, kept with the decision it belongs to. Absent is not empty: a null
        // range means nobody chose one and a null scan means nobody looked, while an empty array means the
        // scan ran and found nothing blank. A record that wrote [] for both would say "we checked, all
        // pages are full" about a document nobody scanned.
        put("pageRange", pageRange?.trim()?.takeIf { it.isNotEmpty() } ?: org.json.JSONObject.NULL)
        put(
            "blankPages",
            blankPages?.let { pages ->
                org.json.JSONArray().apply { pages.sorted().forEach { put(it) } }
            } ?: org.json.JSONObject.NULL
        )
        put("chosenPrinterId", decision.chosenPrinterId ?: org.json.JSONObject.NULL)
        put("chosenPrinterName", decision.chosenPrinterName ?: org.json.JSONObject.NULL)
        put("trayId", decision.tray.trayId ?: org.json.JSONObject.NULL)
        put("trayName", decision.tray.trayName ?: org.json.JSONObject.NULL)
        put("duplex", decision.duplex)
        put("color", decision.color)
        put("needsUserConfirmation", decision.needsUserConfirmation)
        put("autoPickAllowed", decision.autoPickAllowed)
        put("confidence", decision.confidence.name)
        // 29.11: the capability set the decision rested on. JSON null when the record carried none.
        put("capabilitiesAtDecision", capabilitiesField(capabilitiesAtDecision))
        // 34.26: the margin, with its two numbers and where the limit came from. Written even when
        // absent, as explicit nulls, so a reader can tell "asked for none" from "this build does not
        // report margins" - the row is a record, and a missing key would be the ambiguity.
        put("requestedMarginMm", decision.requestedMarginMm ?: org.json.JSONObject.NULL)
        put("appliedMarginMm", decision.appliedMarginMm ?: org.json.JSONObject.NULL)
        put("marginLimitSource", decision.marginLimitSource ?: org.json.JSONObject.NULL)
        put("marginClamped", decision.marginClamped)
        put("marginNote", decision.marginNote)
        put("marginNoteEn", decision.marginNoteEn)
        // Built element by element on purpose: JSONArray(Collection) takes the collection's toString
        // for anything that is not a JSON type, which would write "Reason(code=..., text=...)" into a
        // write-once row. These are strings today; this makes that a property of the code rather than
        // of the current types.
        put("explanation", org.json.JSONArray().apply { decision.explanation.forEach { put(it) } })
        put("warnings", org.json.JSONArray(decision.warnings.map {
            org.json.JSONObject().put("code", it.code).put("text", it.textAr)
                .put("textEn", it.textEn).put("source", it.source)
        }))
        put("snapshotFacts", org.json.JSONArray().apply { decision.snapshotFacts.forEach { put(it) } })
        // 36.6: each eligible printer also keeps the weights its score was built from, so the record
        // says what the score rested on.
        put("eligible", org.json.JSONArray().apply {
            eligibleRows(decision.eligible).forEach { row ->
                put(org.json.JSONObject().apply {
                    put("printerId", row.printerId)
                    put("score", row.score)
                    put("weights", org.json.JSONArray().apply {
                        row.weights.forEach { w ->
                            put(org.json.JSONObject().put("dimension", w.dimension).put("weight", w.weight).put("points", w.points))
                        }
                    })
                })
            }
        })
        put("rejected", org.json.JSONArray(decision.rejected.map {
            org.json.JSONObject().put("printerId", it.printerId)
                .put("blockers", org.json.JSONArray(it.blockers.map { blocker -> blocker.code }))
        }))
    }.toString()
}
