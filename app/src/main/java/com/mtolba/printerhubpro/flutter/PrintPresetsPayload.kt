package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.NamedPreset
import com.mtolba.printerhubpro.printing.NamedPresetKind
import com.mtolba.printerhubpro.printing.NamedPresets
import com.mtolba.printerhubpro.printing.PresetAdjustment
import com.mtolba.printerhubpro.printing.PresetCapabilityCheck
import com.mtolba.printerhubpro.printing.PrintSettingsRequest
import com.mtolba.printerhubpro.printing.JobSettingViolation
import com.mtolba.printerhubpro.printing.PrintSettingsSupport
import com.mtolba.printerhubpro.printing.PrintSettingsValidator

/**
 * Bridge payloads for the validate-before-send result (spec 7.1/7.2) and the named presets (7.4).
 * Pure: no Android, no repository, so a plain unit test covers it. Written, not compiled, not run.
 *
 * Nothing here invents a value. The six presets are NamedPresets.fixed() unchanged; a printer that
 * reported nothing yields ok = null / applicable = null, never true.
 */
object PrintPresetsPayload {

    /**
     * The settings JobSettingsValidator (copies, pages per sheet, collate) checks. Paper size, duplex,
     * colour, quality, media type, orientation, page range and tray are NOT checked by it, so a UI must
     * not read ok = true as "the whole job is valid". Keep in step with the validator.
     */
    val JOB_SETTINGS_CHECKED_FIELDS = listOf("copies", "pagesPerSheet", "collate")
    val JOB_SETTINGS_NOT_CHECKED_FIELDS = listOf(
        "paperSize", "duplex", "colorMode", "quality", "resolution", "mediaType", "orientation", "pageRange", "inputTray"
    )

    enum class CheckState { PRINTER_UNKNOWN, NO_LIMITS_REPORTED, CHECKED }

    /** validatePrintSettings response. [violations] are (field, reason) pairs, reasons passed through. */
    /**
     * 50.94: a violation crosses to the app as its field, its key and the values its sentence needs. The
     * key is never composed with the field or the values - the screen words it - so [JobSettingViolation]
     * is taken whole instead of being flattened to a pair on the way out. This is the type the only
     * production caller already holds: JobSettingsCheck.Checked.violations (PrinterRepository.kt:242), so
     * the call site passes it straight through and nothing has to be re-wrapped.
     */
    fun validation(state: CheckState, violations: List<JobSettingViolation>): Map<String, Any?> = mapOf(
        "checked" to (state == CheckState.CHECKED),
        "ok" to when (state) {
            CheckState.CHECKED -> violations.isEmpty()
            else -> null
        },
        "printerKnown" to (state != CheckState.PRINTER_UNKNOWN),
        "violations" to violations.map { mapOf("field" to it.field, "reason" to it.reason, "params" to it.params) },
        "checkedFields" to if (state == CheckState.CHECKED) JOB_SETTINGS_CHECKED_FIELDS else emptyList<String>(),
        "notCheckedFields" to JOB_SETTINGS_NOT_CHECKED_FIELDS
    )

    fun missingArguments(missing: List<String>): Map<String, Any?> = mapOf(
        "checked" to false, "ok" to null, "error" to "MISSING_ARGUMENT", "missing" to missing,
        "checkedFields" to emptyList<String>(), "notCheckedFields" to JOB_SETTINGS_NOT_CHECKED_FIELDS
    )

    /**
     * presetAdjustmentsForJob response. [adjustments] null = the job never recorded any (recorded false,
     * adjustments null); empty = recorded and nothing was adjusted (recorded true, adjustments []).
     */
    fun jobAdjustments(jobId: String, adjustments: List<PresetAdjustment>?): Map<String, Any?> = mapOf(
        "jobId" to jobId,
        "recorded" to (adjustments != null),
        "adjustments" to adjustments?.map {
            mapOf("field" to it.field, "from" to it.from, "to" to it.to, "reason" to it.reason)
        }
    )

    private fun tokens(raw: String): Set<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /**
     * What the printer reported, from the comma strings its record stores. Blank means "did not say"
     * and stays an empty set, which the validator reads as "refuses nothing".
     */
    /**
     * 6.20: [capabilitiesJson] is the printer's stored capability blob, handed over so a rule that needs more
     * than a token list can read it here instead of at the call site. The borderless rule reads it: the core
     * computes borderlessSupported (ipp_extractor.rs:596) and it is stored under ippBorderlessSupported.
     */
    fun supportFrom(
        paperSizes: String, qualities: String, colorModes: String, duplexModes: String,
        resolutions: String, mediaTypes: String, paperSources: String,
        copiesMin: Int?, copiesMax: Int?,
        pagesPerSheet: Set<Int> = emptySet(),
        capabilitiesJson: String = "",
        /**
         * 6.27: what the printer said about collation, or null when it never listed it. The caller passes
         * PrintDecisionInputs.snapshot(printer).supportsCollate, which reads the same stored key.
         */
        collationSupported: Boolean? = null
    ) = PrintSettingsSupport(
        paperSizes = tokens(paperSizes), qualities = tokens(qualities), colorModes = tokens(colorModes),
        duplexModes = tokens(duplexModes), resolutions = tokens(resolutions), mediaTypes = tokens(mediaTypes),
        inputTrays = tokens(paperSources), copiesMin = copiesMin, copiesMax = copiesMax,
        // 6.19: only what the printer advertised. Empty means it said nothing, and the validator then
        // applies the spec's own values rather than pretending to know this printer's.
        pagesPerSheet = pagesPerSheet,
        // 6.20: the stored answer, or null when this printer's margins were never read. Until this
        // line existed the blob was handed in and never read, so the validator's borderless rule
        // could not fire and the screen offered a control it had never checked.
        borderlessSupported = com.mtolba.printerhubpro.printing.IppLayoutCapabilities
            .storedBorderlessSupported(capabilitiesJson),
        // 6.27: the collation answer the validator refuses on. Null means the printer never listed the
        // attribute, and null refuses nothing.
        collationSupported = collationSupported
    )

    /** True when the printer reported something the validator can check against. */
    fun hasEvidence(s: PrintSettingsSupport): Boolean =
        s.paperSizes.isNotEmpty() || s.colorModes.isNotEmpty() || s.duplexModes.isNotEmpty() ||
            s.qualities.isNotEmpty() || s.resolutions.isNotEmpty() || s.mediaTypes.isNotEmpty() ||
            s.inputTrays.isNotEmpty() || s.copiesMin != null || s.copiesMax != null

    private fun settingsMap(r: PrintSettingsRequest): Map<String, Any?> = mapOf(
        "copies" to r.copies, "orientation" to r.orientation,
        "duplex" to r.duplex.ifBlank { null }, "duplexEdge" to r.duplexEdge.ifBlank { null },
        "quality" to r.quality.ifBlank { null }, "resolution" to r.resolution.ifBlank { null },
        "mediaType" to r.mediaType.ifBlank { null }, "scaling" to r.scaling.ifBlank { null },
        "pagesPerSheet" to r.pagesPerSheet, "collate" to r.collate, "borderless" to r.borderless
    )

    /**
     * One stored (user-saved) preset as the repository reports it. Raw strings from the store; the
     * validation fields are PrinterRepository.applyPrinterPreset's own result, not computed here.
     * [stampCheck] is MATCHES or CHANGED; null means no stamp was recorded.
     */
    data class StoredPresetView(
        val name: String,
        val protocol: String, val paperSource: String, val copies: Int, val orientation: String,
        val paperSize: String, val quality: String, val colorMode: String, val duplexMode: String,
        val mediaType: String,
        val stampCheck: PresetCapabilityCheck,
        val ok: Boolean, val adjusted: Boolean, val adjustments: List<String>, val reasons: List<String>, val error: String
    )

    /** Blank stays null and copies <= 0 stays null (the store's "not set"); nothing is defaulted. */
    fun storedEntry(p: StoredPresetView): Map<String, Any?> = mapOf(
        "name" to p.name,
        "settings" to mapOf(
            "protocol" to p.protocol.ifBlank { null }, "paperSource" to p.paperSource.ifBlank { null },
            "copies" to p.copies.takeIf { it > 0 }, "orientation" to p.orientation.ifBlank { null },
            "paperSize" to p.paperSize.ifBlank { null }, "quality" to p.quality.ifBlank { null },
            "colorMode" to p.colorMode.ifBlank { null }, "duplexMode" to p.duplexMode.ifBlank { null },
            "mediaType" to p.mediaType.ifBlank { null }
        ),
        "stampCheck" to when (p.stampCheck) {
            PresetCapabilityCheck.NOT_RECORDED -> null
            else -> p.stampCheck.name
        },
        "ok" to p.ok, "adjusted" to p.adjusted, "adjustments" to p.adjustments,
        "reasons" to p.reasons, "error" to p.error.ifBlank { null }
    )

    /**
     * getPrintPresets response. Fixed presets come from NamedPresets.fixed(); [custom] is the user's
     * saved one in the same shape, or null. A preset has no stamp of its own for the fixed five (they
     * are not saved against a printer), so stampCheck is reported only for custom, from
     * [customStampCheck]; null there means no stamp was recorded.
     * [currentStamp] is the printer's capability stamp now (null when it reported nothing).
     */
    fun presets(
        support: PrintSettingsSupport,
        currentStamp: String?,
        custom: NamedPreset? = null,
        customStampCheck: PresetCapabilityCheck? = null,
        stored: List<StoredPresetView> = emptyList()
    ): Map<String, Any?> {
        val evidence = hasEvidence(support)
        val entries = NamedPresets.all(custom).map { p ->
            val violations = if (evidence) PrintSettingsValidator.validate(p.settings, support) else null
            mapOf(
                "kind" to p.kind.name,
                "label" to p.kind.arabicLabel,
                "settings" to settingsMap(p.settings),
                "applicable" to violations?.isEmpty(),
                "violations" to violations.orEmpty()
                    .map { mapOf("field" to it.field, "reason" to it.reason, "params" to it.params) },
                "notApplicableFields" to violations.orEmpty().map { it.field }.distinct(),
                "stampCheck" to if (p.kind == NamedPresetKind.CUSTOM) customStampCheck?.name else null
            )
        }
        return mapOf(
            "presets" to entries,
            "capabilitiesKnown" to evidence,
            "capabilityStamp" to currentStamp?.takeIf { it.isNotBlank() },
            "customPresetAvailable" to (custom != null || stored.isNotEmpty()),
            // The user's own saved presets for this printer (spec 7.4 Custom). Each is validated by the
            // repository (applyPrinterPreset) against the printer's capabilities now, and carries its
            // stored stamp check. Which one is "the" Custom preset is the UI's call; none is picked here.
            "storedPresets" to stored.map(::storedEntry)
        )
    }
}
