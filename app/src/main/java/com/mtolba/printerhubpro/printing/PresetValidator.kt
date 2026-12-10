package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.safeColorMode
import com.mtolba.printerhubpro.model.safeDuplexMode
import com.mtolba.printerhubpro.model.safePaperSize
import com.mtolba.printerhubpro.model.safePaperSource
import com.mtolba.printerhubpro.model.safeProtocol
import com.mtolba.printerhubpro.model.safeQuality
import java.util.Locale

/**
 * Pure preset re-validation (master spec §7).
 *
 * Before a stored printer preset is turned into a [com.mtolba.printerhubpro.model.PrintPayload],
 * every preset field that has reported capability evidence is re-checked against the
 * printer's supported* comma strings. The validator is honest about the limits of its
 * evidence:
 *
 *  R-PAPER-SIZE — preset paperSize not among supportedPaperSizes (only when that string
 *      is non-empty): ADJUSTED to UNKNOWN, which means "let the printer decide". A stored
 *      size the printer no longer lists has no user pick left that is still valid, so the
 *      app invents no concrete replacement, neither A4 nor the first size the printer
 *      happens to report. The adjustment is still reported, with its reason.
 *
 *  R-PAPER-SOURCE — preset paperSource not among supportedPaperSources (non-empty string):
 *      ADJUSTED to AUTO. AUTO is always physically safe (the printer picks a tray), so it
 *      is used even when the reported list does not literally contain it.
 *
 *  R-COLOR — COLOR requested while supportedColorModes (non-empty) reports a monochrome
 *      mode and no color mode: ADJUSTED to MONO. A list that carries neither a mono nor a
 *      color token is not evidence of a mono printer, so nothing is adjusted.
 *
 *  R-DUPLEX — DUPLEX_LONG/DUPLEX_SHORT requested while supportedDuplexModes (non-empty)
 *      reports no two-sided evidence at all: ADJUSTED to SIMPLEX.
 *
 *  R-UNKNOWN — blank/empty supported strings carry no evidence either way: no adjustment
 *      is made and nothing is claimed as unsupported.
 *
 *  R-INVALID — a rule-participating preset field (paperSource/paperSize/colorMode/
 *      duplexMode) stored blank is corrupt data: the validator refuses to guess and
 *      returns INVALID with an Arabic reason. Non-blank but unrecognized values resolve
 *      through the same safe* helpers the payload builder has always used (identical
 *      resolution semantics, no behavior change), and are then checked like any other
 *      resolved value.
 *
 *  protocol, quality and margins have no capability-string rules in §7 scope: they are
 *  resolved through the same safe* helpers and passed through unchanged.
 *
 * Matching against supported strings is tolerant on purpose: stored strings are normally
 * normalized enum names, but some paths persist raw IPP tokens (e.g. "iso_a4_210x297mm"),
 * so matching uses case-insensitive name equality first and well-known token hints second.
 */
enum class PresetValidationResult {
    /** Every rule-participating preset field is consistent with the reported capabilities. */
    VALID,

    /** At least one field was corrected against reported capabilities; see [PresetValidation.adjustments]. */
    ADJUSTED,

    /** Corrupt preset data that the validator refuses to guess at; see [PresetValidation.reasons]. */
    INVALID
}

data class PresetAdjustment(
    val field: String,
    val from: String,
    val to: String,
    val reason: String
)

/** Final field values to build the payload from (originals when no adjustment applied). */
data class ResolvedPreset(
    val protocol: PrinterProtocol,
    val paperSource: PaperSource,
    val paperSize: PaperSize,
    val quality: PrintQuality,
    val colorMode: ColorMode,
    val duplexMode: DuplexMode,
    val margins: String
)

data class PresetValidation(
    val result: PresetValidationResult,
    val adjustments: List<PresetAdjustment>,
    val reasons: List<String>,
    val resolved: ResolvedPreset
)

object PresetValidator {

    fun validate(
        protocol: String,
        paperSource: String,
        paperSize: String,
        quality: String,
        colorMode: String,
        duplexMode: String,
        margins: String,
        supportedPaperSources: String,
        supportedPaperSizes: String,
        supportedColorModes: String,
        supportedDuplexModes: String
    ): PresetValidation {
        val resolved = ResolvedPreset(
            protocol = safeProtocol(protocol),
            paperSource = safePaperSource(paperSource),
            paperSize = safePaperSize(paperSize),
            quality = safeQuality(quality),
            colorMode = safeColorMode(colorMode),
            duplexMode = safeDuplexMode(duplexMode),
            margins = margins
        )

        // R-INVALID: blank rule-participating preset fields are corrupt stored data.
        val invalidReasons = buildList {
            // 50.85: keys, not sentences. Each key names the field it is about.
            if (paperSource.isBlank()) add("PRESET_MISSING_PAPER_SOURCE")
            if (paperSize.isBlank()) add("PRESET_MISSING_PAPER_SIZE")
            if (colorMode.isBlank()) add("PRESET_MISSING_COLOR_MODE")
            if (duplexMode.isBlank()) add("PRESET_MISSING_DUPLEX_MODE")
        }
        if (invalidReasons.isNotEmpty()) {
            return PresetValidation(
                result = PresetValidationResult.INVALID,
                adjustments = emptyList(),
                reasons = invalidReasons,
                resolved = resolved
            )
        }

        val adjustments = buildList {
            validatePaperSize(resolved.paperSize, supportedPaperSizes)?.let { add(it) }
            validatePaperSource(resolved.paperSource, paperSource, supportedPaperSources)?.let { add(it) }
            validateColorMode(resolved.colorMode, supportedColorModes)?.let { add(it) }
            validateDuplexMode(resolved.duplexMode, supportedDuplexModes)?.let { add(it) }
        }

        var paperSourceOut = resolved.paperSource
        var paperSizeOut = resolved.paperSize
        var colorModeOut = resolved.colorMode
        var duplexModeOut = resolved.duplexMode
        for (adjustment in adjustments) {
            when (adjustment.field) {
                "paperSource" -> paperSourceOut = PaperSource.valueOf(adjustment.to)
                "paperSize" -> paperSizeOut = PaperSize.valueOf(adjustment.to)
                "colorMode" -> colorModeOut = ColorMode.valueOf(adjustment.to)
                "duplexMode" -> duplexModeOut = DuplexMode.valueOf(adjustment.to)
            }
        }

        return PresetValidation(
            result = if (adjustments.isEmpty()) PresetValidationResult.VALID else PresetValidationResult.ADJUSTED,
            adjustments = adjustments,
            reasons = adjustments.map { it.reason },
            resolved = resolved.copy(
                paperSource = paperSourceOut,
                paperSize = paperSizeOut,
                colorMode = colorModeOut,
                duplexMode = duplexModeOut
            )
        )
    }

    // ---- Rule: paper size (R-PAPER-SIZE / R-UNKNOWN) ----

    private fun validatePaperSize(preset: PaperSize, supportedRaw: String): PresetAdjustment? {
        // UNKNOWN is not a pick: nothing to validate, and it must never be "adjusted" to a listed size.
        if (preset == PaperSize.UNKNOWN) return null
        val tokens = supportedTokens(supportedRaw)
        if (tokens.isEmpty()) return null // R-UNKNOWN: no evidence either way.
        if (tokens.any { matchesPaperSize(it, preset) }) return null

        // Never invent a concrete size: an unsupported stored size becomes "let the printer decide".
        val fallback = PaperSize.UNKNOWN

        return PresetAdjustment(
            field = "paperSize",
            from = preset.name,
            to = fallback.name,
            reason = "PRESET_ADJUSTED_PAPER_SIZE"
        )
    }

    // ---- Rule: paper source (R-PAPER-SOURCE / R-UNKNOWN) ----

    private fun validatePaperSource(
        preset: PaperSource,
        presetRaw: String,
        supportedRaw: String
    ): PresetAdjustment? {
        val tokens = supportedTokens(supportedRaw)
        if (tokens.isEmpty()) return null // R-UNKNOWN.
        // 6.13-6.18: a stored preset may hold a media-source keyword ("manual", "tray-3", "roll")
        // that the four-value enum cannot express. When the printer's own list carries that
        // keyword, the preset is supported - adjusting it to automatic would throw away a choice
        // this printer said it can take.
        if (presetRaw.isNotBlank() && tokens.any { it.trim().equals(presetRaw.trim(), ignoreCase = true) }) {
            return null
        }
        if (tokens.any { matchesPaperSource(it, preset) }) return null
        return PresetAdjustment(
            field = "paperSource",
            from = preset.name,
            to = PaperSource.AUTO.name,
            // AUTO is always safe: the printer picks a usable tray itself.
            reason = "PRESET_ADJUSTED_PAPER_SOURCE"
        )
    }

    // ---- Rule: color mode (R-COLOR / R-UNKNOWN) ----

    private fun validateColorMode(preset: ColorMode, supportedRaw: String): PresetAdjustment? {
        if (preset != ColorMode.COLOR) return null
        val tokens = supportedTokens(supportedRaw)
        if (tokens.isEmpty()) return null // R-UNKNOWN.
        val reportsMono = tokens.any { matchesColorMode(it, ColorMode.MONO) }
        val reportsColor = tokens.any { matchesColorMode(it, ColorMode.COLOR) }
        if (!reportsMono || reportsColor) return null
        return PresetAdjustment(
            field = "colorMode",
            from = preset.name,
            to = ColorMode.MONO.name,
            reason = "PRESET_ADJUSTED_TO_MONO"
        )
    }

    // ---- Rule: duplex (R-DUPLEX / R-UNKNOWN) ----

    private fun validateDuplexMode(preset: DuplexMode, supportedRaw: String): PresetAdjustment? {
        if (preset != DuplexMode.DUPLEX_LONG && preset != DuplexMode.DUPLEX_SHORT) return null
        val tokens = supportedTokens(supportedRaw)
        if (tokens.isEmpty()) return null // R-UNKNOWN.
        if (tokens.any { matchesDuplexMode(it, DuplexMode.DUPLEX_LONG) || matchesDuplexMode(it, DuplexMode.DUPLEX_SHORT) }) return null
        return PresetAdjustment(
            field = "duplexMode",
            from = preset.name,
            to = DuplexMode.SIMPLEX.name,
            reason = "PRESET_ADJUSTED_TO_SIMPLEX"
        )
    }

    // ---- Token helpers ----

    internal fun supportedTokens(raw: String): List<String> =
        raw.split(',').map { it.trim() }.filter { it.isNotBlank() }

    internal fun matchesPaperSize(token: String, size: PaperSize): Boolean {
        if (size == PaperSize.UNKNOWN) return false
        val t = token.trim().lowercase(Locale.US)
        if (t == size.name.lowercase(Locale.US)) return true
        return when (size) {
            PaperSize.A4 -> t.contains("a4")
            PaperSize.A3 -> t.contains("a3")
            PaperSize.A5 -> t.contains("a5")
            PaperSize.A6 -> t.contains("a6")
            // JIS B5 is a different size from ISO B5 and its keyword contains "b5" too, so the JIS
            // branch owns every token that says jis and B5 refuses those.
            PaperSize.JIS_B5 -> t.contains("jis") && t.contains("b5")
            PaperSize.B5 -> t.contains("b5") && !t.contains("jis")
            PaperSize.LETTER -> t.contains("letter")
            PaperSize.LEGAL -> t.contains("legal")
            PaperSize.LEDGER -> t.contains("ledger")
            // PWG 5101.1 registers no na_tabloid: Table 3's tabloid row carries
            // na_ledger_11x17in, and ipp.rs lists it that way. Matching the word "tabloid" judged a
            // printer that reports the size as not supporting it, and the validator then rewrote the
            // user's saved size to UNKNOWN.
            PaperSize.TABLOID -> t.contains("ledger_11x17") || t.contains("tabloid")
            PaperSize.UNKNOWN -> false
        }
    }

    internal fun matchesPaperSource(token: String, source: PaperSource): Boolean {
        val t = token.trim().lowercase(Locale.US)
        if (t == source.name.lowercase(Locale.US)) return true
        return when (source) {
            PaperSource.AUTO -> t in setOf("auto", "automatic", "default")
            PaperSource.TRAY1 -> t.contains("tray-1") || t.contains("tray1") || t.contains("main") || t.contains("upper")
            PaperSource.TRAY2 -> t.contains("tray-2") || t.contains("tray2") || t.contains("lower") || t.contains("secondary")
            // 6.16: a manual feed never answers to the multipurpose source. One token, one source.
            PaperSource.MANUAL -> t.contains("manual")
            PaperSource.MP -> t.contains("mp") || t.contains("bypass") || t.contains("multi-purpose")
        }
    }

    internal fun matchesColorMode(token: String, mode: ColorMode): Boolean {
        val t = token.trim().lowercase(Locale.US)
        if (t == mode.name.lowercase(Locale.US)) return true
        return when (mode) {
            ColorMode.MONO -> t.contains("mono") || t.contains("grayscale") || t.contains("black")
            ColorMode.COLOR -> t.contains("color")
            ColorMode.AUTO -> t.contains("auto") || t.contains("default")
        }
    }

    internal fun matchesDuplexMode(token: String, mode: DuplexMode): Boolean {
        val t = token.trim().lowercase(Locale.US)
        if (t == mode.name.lowercase(Locale.US)) return true
        return when (mode) {
            DuplexMode.SIMPLEX -> t.contains("one-sided") || t.contains("simplex") || t.contains("off")
            DuplexMode.DUPLEX_LONG -> t.contains("two-sided-long-edge") || t.contains("duplex_long") || t.contains("long")
            DuplexMode.DUPLEX_SHORT -> t.contains("two-sided-short-edge") || t.contains("duplex_short") || t.contains("short")
            DuplexMode.AUTO -> t.contains("auto") || t.contains("default")
        }
    }
}

// ---- Job-level settings (spec 7.1 / 7.2): copies, pages per sheet, collation ----

/**
 * What the printer reported for job-level settings. Every field is three-state:
 * null means the printer gave no evidence, so nothing is claimed either way.
 * Typed on purpose: these are not positional strings a caller can swap.
 */
data class JobSettingLimits(
    val copiesMin: Int?,
    val copiesMax: Int?,
    val pagesPerSheetSupported: List<Int>?,
    val collationSupported: Boolean?,
    /**
     * Spec 7.3: the supported lists the printer reported, as raw comma-separated strings exactly as
     * stored on the printer. Null or blank means the printer listed nothing for that setting, and
     * then the setting is not checked at all.
     */
    val paperSizesRaw: String? = null,
    val paperSourcesRaw: String? = null,
    val colorModesRaw: String? = null,
    val duplexModesRaw: String? = null,
    val qualitiesRaw: String? = null,
    val mediaTypesRaw: String? = null,
    /**
     * 6.20: whether this printer can print borderless, from its stored margins. Null means nobody
     * read them, and null refuses nothing - a printer that never answered has not said no.
     */
    val borderlessSupported: Boolean? = null
) {
    /** True when the printer reported at least one limit this validator can check. */
    val hasAnyLimit: Boolean
        get() = copiesMin != null || copiesMax != null || pagesPerSheetSupported != null ||
            collationSupported != null || borderlessSupported != null ||
            listOf(paperSizesRaw, paperSourcesRaw, colorModesRaw, duplexModesRaw, qualitiesRaw, mediaTypesRaw)
                .any { !it.isNullOrBlank() }

    companion object {
        /**
         * Spec 7.3: [fromCapabilities] plus the supported lists the printer row carries. Blank
         * strings stay "not reported". No output-bin list is stored anywhere, so output bin is not
         * checked.
         */
        fun fromPrinterReport(
            capabilitiesJson: String,
            paperSizes: String,
            paperSources: String,
            colorModes: String,
            duplexModes: String,
            qualities: String,
            mediaTypes: String
        ): JobSettingLimits = fromCapabilities(capabilitiesJson).copy(
            paperSizesRaw = paperSizes.takeIf { it.isNotBlank() },
            paperSourcesRaw = paperSources.takeIf { it.isNotBlank() },
            colorModesRaw = colorModes.takeIf { it.isNotBlank() },
            duplexModesRaw = duplexModes.takeIf { it.isNotBlank() },
            qualitiesRaw = qualities.takeIf { it.isNotBlank() },
            mediaTypesRaw = mediaTypes.takeIf { it.isNotBlank() }
        )

        /**
         * Spec 7.1/7.2: the limits this printer's own capability record supports. Only what the
         * printer reported is used. A blank or NOT_REPORTED copies range leaves both bounds null,
         * so a printer that said nothing refuses nothing; a range like "1-5" gives both bounds.
         * 6.19: pages per sheet comes from `number-up-supported` through IppLayoutCapabilities, and
         * it is null when the printer said nothing - unknown stays unknown instead of being filled
         * with a default, and silence never refuses a choice. 6.27: collation is read from the stored
         * keyword answer; it is null only when the printer never listed it, which refuses nothing. It
         * used to be hardcoded null on the reasoning that RAW and USB collate by construction - true
         * for those transports, false for an IPP job, which is the one that could carry the attribute -
         * ipp.rs accepts a collation word, though no caller supplies one today.
         */
        fun fromCapabilities(capabilitiesJson: String): JobSettingLimits {
            val obj = runCatching { org.json.JSONObject(capabilitiesJson) }.getOrNull()
            val raw = obj?.optString("ippCopiesSupportedRaw", "").orEmpty().trim()
            val reported = raw.isNotBlank() && !raw.equals("NOT_REPORTED", true)
            val rangeMin = if (reported && raw.contains('-')) raw.substringBefore('-').trim().toIntOrNull() else null
            val rangeMax = if (reported) raw.substringAfter('-', "").trim().toIntOrNull() else null
            val fallbackMax = obj?.optInt("ippCopiesSupportedMax", 0)?.takeIf { it > 0 }
            val max = rangeMax ?: fallbackMax
            val min = if (rangeMax == null) null else rangeMin
            return JobSettingLimits(
                copiesMin = min,
                copiesMax = max,
                // 6.19: what the printer advertised for n-up, or null when it said nothing.
                pagesPerSheetSupported = IppLayoutCapabilities.storedNumberUp(capabilitiesJson),
                // 6.27: the stored answer, or null when this printer's collation support was never read.
                collationSupported = IppLayoutCapabilities.storedCollationSupported(capabilitiesJson),
                // 6.20: the stored margin answer, or null when the margins were never read.
                borderlessSupported = IppLayoutCapabilities.storedBorderlessSupported(capabilitiesJson)
            )
        }
    }
}

/**
 * Spec 7.1/7.2: a job whose settings the printer cannot take, refused before it is queued or
 * journalled. It carries the field and the key the validator produced, so the screen can word the
 * specific reason ("the printer takes up to 5 copies") instead of showing a bare failure.
 */
class JobSettingsRefused(
    val field: String,
    val reason: String,
    /**
     * The facts the refusal names, for the screen to word the specific reason with. Empty when the
     * refusal names none. Every key is a literal in this file: a lint reads them out of the source and
     * compares them to the Dart word table, and a key built by concatenation would be invisible to it.
     * The message stays the bare key; this is where the value that key needs travels.
     */
    val params: Map<String, String> = emptyMap()
) : IllegalStateException(reason)

data class JobSettingsRequest(
    val copies: Int,
    val pagesPerSheet: Int,
    val collate: Boolean,
    /** Spec 7.3: null, UNKNOWN, AUTO and "Auto" all mean "nothing chosen", and nothing chosen is never refused. */
    val paperSize: PaperSize? = null,
    val paperSource: PaperSource? = null,
    val colorMode: ColorMode? = null,
    val duplexMode: DuplexMode? = null,
    val quality: PrintQuality? = null,
    val mediaType: String? = null,
    /** Spec 7.3: null, blank and "All" mean every page; anything else must be a well-formed range like "1-3,5". */
    val pageRange: String? = null,
    /** 6.20: the job asks for borderless. False by default, so no construction site had to change. */
    val borderless: Boolean = false
)

/**
 * 50.85: [reason] is a key, never a sentence, and [params] carries the values its sentence needs as
 * machine values (an enum name, a reported limit, the range a person typed). The app speaks Arabic and
 * English, so the wording belongs to the interface: it turns the key and these values into words in
 * whichever language is on screen.
 *
 * The keys are the same ones PrintSettingsValidation uses for the same rules, with no prefix saying
 * which path caught the value: one rule, one name, one sentence in the interface's table.
 */
data class JobSettingViolation(
    val field: String,
    val reason: String,
    val params: Map<String, String> = emptyMap()
)

object JobSettingsValidator {

    /** Rejects, never adjusts: the caller shows the reason and the user picks a value. */
    fun validate(request: JobSettingsRequest, limits: JobSettingLimits): List<JobSettingViolation> = buildList {
        // Zero or negative copies is wrong whatever the printer reports.
        if (request.copies < 1) {
            add(JobSettingViolation("copies", "COPIES_AT_LEAST_ONE"))
        } else {
            val min = limits.copiesMin
            val max = limits.copiesMax
            if (min != null && request.copies < min) {
                add(JobSettingViolation("copies", "COPIES_BELOW_MIN", mapOf("min" to min.toString())))
            } else if (max != null && request.copies > max) {
                add(JobSettingViolation("copies", "COPIES_ABOVE_MAX", mapOf("max" to max.toString())))
            }
        }

        // 1 page per sheet means no n-up, so it is always allowed.
        val nUp = limits.pagesPerSheetSupported
        if (nUp != null && request.pagesPerSheet != 1 && request.pagesPerSheet !in nUp) {
            add(
                JobSettingViolation(
                    "pagesPerSheet",
                    "PAGES_PER_SHEET_UNSUPPORTED",
                    mapOf("pagesPerSheet" to request.pagesPerSheet.toString())
                )
            )
        }

        // 6.27: collation is deliberately not a refusal. The payload carries the setting and an IPP
        // job sends multiple-document-handling when the printer reported the collated keyword, but a
        // printer that reported the attribute without that keyword - or never reported it at all -
        // still prints: three uncollated copies are worth more to the person than a job that never
        // runs. So the fact is carried rather than enforced: PrinterRepository.collateWordFor sends
        // no word, the job prints in whatever order the device produces, and the setup screen says so
        // before the person sends it. Refusing here would be the app deciding against a print it
        // could have made. See PrintSettingsValidation.kt for the preset-side half of the same rule.

        // 6.20: a job that asks for borderless on a printer whose own margins rule it out is refused
        // here, before it is queued. null is "nobody read the margins" and refuses nothing.
        if (request.borderless && limits.borderlessSupported == false) {
            add(JobSettingViolation("borderless", "BORDERLESS_UNSUPPORTED"))
        }

        addAll(listChecks(request, limits))

        // Spec 7.3: page range. Needs no printer evidence: a malformed range is wrong on any printer.
        val range = request.pageRange?.trim().orEmpty()
        if (range.isNotEmpty() && !range.equals("all", ignoreCase = true)) {
            // 50.85: pageRangeProblem stays the predicate - a malformed range is refused - but its wording
            // is Arabic prose in another file, so the key is what a screen words and the typed range travels
            // as the value.
            PrintSettingsValidator.pageRangeProblem(range, null)?.let { problem ->
                add(JobSettingViolation("pageRange", problem.code, problem.params + mapOf("range" to range)))
            }
        }
    }

    /**
     * Spec 7.3: settings checked against a list the printer itself reported. A setting with no
     * reported list is skipped, never refused. A setting the user did not choose is skipped too.
     * Only a choice that the reported list positively lacks is a violation; mono is never refused
     * (a colour printer can print in black and white) and neither is one-sided.
     */
    private fun listChecks(request: JobSettingsRequest, limits: JobSettingLimits): List<JobSettingViolation> = buildList {
        val sizes = PresetValidator.supportedTokens(limits.paperSizesRaw.orEmpty())
        val size = request.paperSize
        if (size != null && size != PaperSize.UNKNOWN && sizes.isNotEmpty() &&
            sizes.none { PresetValidator.matchesPaperSize(it, size) }
        ) {
            add(JobSettingViolation("paperSize", "PAPER_SIZE_UNSUPPORTED", mapOf("paperSize" to size.name)))
        }

        val sources = PresetValidator.supportedTokens(limits.paperSourcesRaw.orEmpty())
        val source = request.paperSource
        if (source != null && source != PaperSource.AUTO && sources.isNotEmpty() &&
            sources.none { PresetValidator.matchesPaperSource(it, source) }
        ) {
            add(JobSettingViolation("paperSource", "PAPER_SOURCE_UNSUPPORTED", mapOf("paperSource" to source.name)))
        }

        val colors = PresetValidator.supportedTokens(limits.colorModesRaw.orEmpty())
        if (request.colorMode == ColorMode.COLOR && colors.isNotEmpty() &&
            colors.none { PresetValidator.matchesColorMode(it, ColorMode.COLOR) }
        ) {
            add(JobSettingViolation("colorMode", "COLOR_MODE_UNSUPPORTED", mapOf("colorMode" to ColorMode.COLOR.name)))
        }

        val duplexes = PresetValidator.supportedTokens(limits.duplexModesRaw.orEmpty())
        val duplex = request.duplexMode
        if ((duplex == DuplexMode.DUPLEX_LONG || duplex == DuplexMode.DUPLEX_SHORT) && duplexes.isNotEmpty() &&
            duplexes.none { it.trim().lowercase(Locale.US) in GENERIC_DUPLEX || PresetValidator.matchesDuplexMode(it, duplex) }
        ) {
            add(JobSettingViolation("duplexMode", "DUPLEX_UNSUPPORTED", mapOf("duplex" to duplex.name)))
        }

        val qualities = PresetValidator.supportedTokens(limits.qualitiesRaw.orEmpty())
        val quality = request.quality
        if (quality != null && quality != PrintQuality.UNKNOWN && qualities.isNotEmpty() &&
            qualities.none { matchesQuality(it, quality) }
        ) {
            add(JobSettingViolation("quality", "QUALITY_UNSUPPORTED", mapOf("quality" to quality.name)))
        }

        val types = PresetValidator.supportedTokens(limits.mediaTypesRaw.orEmpty())
        val type = request.mediaType?.trim().orEmpty()
        if (type.isNotEmpty() && !type.equals("auto", ignoreCase = true) && types.isNotEmpty() &&
            types.none { normaliseToken(it) == normaliseToken(type) }
        ) {
            add(JobSettingViolation("mediaType", "MEDIA_TYPE_UNSUPPORTED", mapOf("mediaType" to type)))
        }
    }

    private val GENERIC_DUPLEX = setOf("duplex", "two-sided", "two_sided", "twosided")

    private fun normaliseToken(raw: String): String =
        raw.trim().lowercase(Locale.US).filter { it.isLetterOrDigit() }

    /** IPP print-quality enums are 3 draft, 4 normal, 5 high; names match too. */
    private fun matchesQuality(token: String, quality: PrintQuality): Boolean {
        val t = token.trim().lowercase(Locale.US)
        return when (quality) {
            PrintQuality.DRAFT -> t == "draft" || t == "3"
            PrintQuality.NORMAL -> t == "normal" || t == "4"
            PrintQuality.HIGH -> t == "high" || t == "5"
            PrintQuality.UNKNOWN -> false
        }
    }
}

// ---- Preset-to-printer link (spec 7.4) ----

/** The four supported* strings a printer reports, as one typed value instead of four positional strings. */
data class PrinterCapabilityStrings(
    val paperSources: String,
    val paperSizes: String,
    val colorModes: String,
    val duplexModes: String
)

enum class PresetCapabilityCheck {
    /** The preset was saved with no stamp (older preset, or the printer reported nothing): no claim. */
    NOT_RECORDED,

    /** The printer reports what it reported when the preset was saved. */
    MATCHES,

    /** The printer reports something different now, or was replaced behind the same id. */
    CHANGED
}

/**
 * A readable, order-independent record of what a printer reported when a preset was saved.
 * Not a hash: a person reading the stored preset can see what it was made for.
 * An empty stamp means the printer reported nothing, so nothing is claimed.
 */
object PresetCapabilityStamp {

    /** 50.85: the key for "the printer's capabilities changed since this preset was saved". */
    const val CHANGED_REASON = "PRESET_CAPABILITIES_CHANGED"

    fun of(caps: PrinterCapabilityStrings): String {
        val parts = listOf(caps.paperSources, caps.paperSizes, caps.colorModes, caps.duplexModes).map(::normalise)
        if (parts.all { it.isEmpty() }) return ""
        return "sources=${parts[0]};sizes=${parts[1]};color=${parts[2]};duplex=${parts[3]}"
    }

    fun check(stored: String, current: String): PresetCapabilityCheck = when {
        stored.isBlank() -> PresetCapabilityCheck.NOT_RECORDED
        stored == current -> PresetCapabilityCheck.MATCHES
        else -> PresetCapabilityCheck.CHANGED
    }

    private fun normalise(raw: String): String =
        raw.split(',').map { it.trim().lowercase(Locale.US) }.filter { it.isNotEmpty() }.distinct().sorted().joinToString(",")
}
