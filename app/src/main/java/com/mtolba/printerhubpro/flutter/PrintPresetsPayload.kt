package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.NamedPreset
import com.mtolba.printerhubpro.printing.NamedPresetKind
import com.mtolba.printerhubpro.printing.NamedPresets
import com.mtolba.printerhubpro.printing.PresetCapabilityCheck
import com.mtolba.printerhubpro.printing.PrintSettingsRequest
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
    fun validation(state: CheckState, violations: List<Pair<String, String>>): Map<String, Any?> = mapOf(
        "checked" to (state == CheckState.CHECKED),
        "ok" to when (state) {
            CheckState.CHECKED -> violations.isEmpty()
            else -> null
        },
        "printerKnown" to (state != CheckState.PRINTER_UNKNOWN),
        "violations" to violations.map { mapOf("field" to it.first, "reason" to it.second) },
        "checkedFields" to if (state == CheckState.CHECKED) JOB_SETTINGS_CHECKED_FIELDS else emptyList<String>(),
        "notCheckedFields" to JOB_SETTINGS_NOT_CHECKED_FIELDS
    )

    fun missingArguments(missing: List<String>): Map<String, Any?> = mapOf(
        "checked" to false, "ok" to null, "error" to "MISSING_ARGUMENT", "missing" to missing,
        "checkedFields" to emptyList<String>(), "notCheckedFields" to JOB_SETTINGS_NOT_CHECKED_FIELDS
    )

    private fun tokens(raw: String): Set<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    /**
     * What the printer reported, from the comma strings its record stores. Blank means "did not say"
     * and stays an empty set, which the validator reads as "refuses nothing".
     */
    fun supportFrom(
        paperSizes: String, qualities: String, colorModes: String, duplexModes: String,
        resolutions: String, mediaTypes: String, paperSources: String,
        copiesMin: Int?, copiesMax: Int?
    ) = PrintSettingsSupport(
        paperSizes = tokens(paperSizes), qualities = tokens(qualities), colorModes = tokens(colorModes),
        duplexModes = tokens(duplexModes), resolutions = tokens(resolutions), mediaTypes = tokens(mediaTypes),
        inputTrays = tokens(paperSources), copiesMin = copiesMin, copiesMax = copiesMax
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
        customStampCheck: PresetCapabilityCheck? = null
    ): Map<String, Any?> {
        val evidence = hasEvidence(support)
        val entries = NamedPresets.all(custom).map { p ->
            val violations = if (evidence) PrintSettingsValidator.validate(p.settings, support) else null
            mapOf(
                "kind" to p.kind.name,
                "label" to p.kind.arabicLabel,
                "settings" to settingsMap(p.settings),
                "applicable" to violations?.isEmpty(),
                "violations" to violations.orEmpty().map { mapOf("field" to it.field, "reason" to it.reason) },
                "notApplicableFields" to violations.orEmpty().map { it.field }.distinct(),
                "stampCheck" to if (p.kind == NamedPresetKind.CUSTOM) customStampCheck?.name else null
            )
        }
        return mapOf(
            "presets" to entries,
            "capabilitiesKnown" to evidence,
            "capabilityStamp" to currentStamp?.takeIf { it.isNotBlank() },
            "customPresetAvailable" to (custom != null)
        )
    }
}
