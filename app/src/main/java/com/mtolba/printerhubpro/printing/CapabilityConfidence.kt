package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.safeCapabilityAvailability

/**
 * Pure capability-confidence layer (master spec §6).
 *
 * Everything here is DERIVED from stored evidence — the per-attribute comma
 * strings, the overall [CapabilityAvailability] truth flag and the last
 * capabilities sync timestamp. No numeric confidence scores are fabricated:
 * the confidence enum only classifies HOW the value was obtained.
 *
 * Confidence rules (each rule is applied per attribute, evidence first):
 *
 *  R1 — No stored value (blank string) and no explicit negative evidence:
 *       state = UNKNOWN, value = "", confidence = INFERRED.
 *       Nothing was ever reported for this attribute; we must not claim
 *       support or lack of it. INFERRED here means "inferred-unknown".
 *       (Blank value + capabilityTruth == UNSUPPORTED is handled by R5a below,
 *       because the explicit printer statement outranks the missing value.)
 *
 *  R2 — Value present + capabilityTruth == AVAILABLE:
 *       state = SUPPORTED, confidence = CONFIRMED.
 *       A successful capability query returned these values.
 *
 *  R3 — Value present + capabilityTruth == LIMITED:
 *       state = SUPPORTED, confidence = REPORTED.
 *       Values exist but the verification was partial, so they are only
 *       reported, not confirmed.
 *
 *  R4 — Value present + capabilityTruth in {UNKNOWN, NOT_REPORTED}:
 *       state = SUPPORTED, confidence = INFERRED.
 *       Values were saved at some point but the overall capability truth was
 *       never confirmed, so trust stays at the lowest verified-free level.
 *
 *  R5 — capabilityTruth == UNSUPPORTED (explicit negative evidence, checked first):
 *       - with a blank stored value (R5a): state = UNSUPPORTED, confidence = REPORTED.
 *         This is the only explicit negative evidence the model carries, so it
 *         is reported as such (not INFERRED — the printer said it).
 *       - with a non-blank stored value (R5b): the concrete values contradict the
 *         negative flag, so concrete evidence wins and rule R4 applies
 *         (state = SUPPORTED, confidence = INFERRED).
 *
 *  Source rule (applies uniformly, describes where the snapshot came from):
 *       lastCapabilitiesSync > 0 -> "استعلام مباشر" (values came from a live
 *       capability query), otherwise "محفوظ" (values persisted from an earlier
 *       run without a recorded sync).
 *
 *  lastVerifiedAt mirrors lastCapabilitiesSync verbatim (0 = never verified);
 *  no timestamp is ever invented.
 */
enum class AttributeState {
    SUPPORTED,
    UNSUPPORTED,
    UNKNOWN
}

enum class AttributeConfidence {
    /** Backed by a successful capability query (capabilityTruth = AVAILABLE). */
    CONFIRMED,

    /** Explicitly reported, but the verification was partial (LIMITED) or negative (UNSUPPORTED). */
    REPORTED,

    /** Present but never verified, or entirely absent — inferred-unknown. */
    INFERRED
}

data class CapabilityAttribute(
    val key: String,
    val label: String,
    val value: String,
    val state: AttributeState,
    val source: String,
    val lastVerifiedAt: Long,
    val confidence: AttributeConfidence
)

/** Plain evidence snapshot consumed by [CapabilityConfidence.buildAttributes]. */
data class CapabilityInputs(
    val capabilityTruth: String,
    val lastCapabilitiesSync: Long,
    val supportedPaperSources: String,
    val supportedPaperSizes: String,
    val supportedQualities: String,
    val supportedColorModes: String,
    val supportedDuplexModes: String,
    val supportedResolutions: String,
    val supportedMediaTypes: String,
    /**
     * 50.19: which sources contributed to this snapshot, as the capability JSON records them
     * (`sourceProtocols`, written from the Rust provenance model: IPP, PPD, SNMP, ...). Empty on rows
     * written before that field existed, which is why the old two-word rule is still the fallback.
     */
    val sourceProtocols: List<String> = emptyList(),
    /**
     * Spec 6.3: what each source produced on the last query, read out of the same stored capability JSON
     * (`sources`). Empty on rows written before that key existed, or by a reply that consulted no source,
     * which reads as "not recorded" rather than "no sources exist".
     */
    val sources: List<com.mtolba.printerhubpro.repo.CapabilitySourceStatus> = emptyList()
) {
    companion object {
        fun from(printer: PrinterDevice): CapabilityInputs = CapabilityInputs(
            capabilityTruth = printer.capabilityTruth,
            lastCapabilitiesSync = printer.lastCapabilitiesSync,
            supportedPaperSources = printer.supportedPaperSources,
            supportedPaperSizes = printer.supportedPaperSizes,
            supportedQualities = printer.supportedQualities,
            supportedColorModes = printer.supportedColorModes,
            supportedDuplexModes = printer.supportedDuplexModes,
            supportedResolutions = printer.supportedResolutions,
            supportedMediaTypes = printer.supportedMediaTypes,
            sourceProtocols = sourceProtocolsOf(printer),
            sources = CapabilityConfidence.sourcesIn(printer.capabilitiesJson)
        )

        /**
         * Reads the contributing sources out of the stored capability JSON. A row with no JSON, no field, or
         * a malformed one answers empty, and every caller treats empty as "not recorded" rather than "none".
         */
        private fun sourceProtocolsOf(printer: PrinterDevice): List<String> {
            if (printer.capabilitiesJson.isBlank()) return emptyList()
            return runCatching {
                val array = org.json.JSONObject(printer.capabilitiesJson).optJSONArray("sourceProtocols")
                    ?: return emptyList()
                (0 until array.length())
                    .map { array.optString(it).trim() }
                    .filter { it.isNotEmpty() }
            }.getOrDefault(emptyList())
        }
    }
}

object CapabilityConfidence {

    /**
     * Spec 6.3: the per-source report out of the stored capability JSON. A row with no JSON, no key or a
     * malformed one answers empty, and every caller treats empty as "not recorded" rather than "none".
     * A row with no source name is dropped, so nothing downstream has to guess which source it means.
     */
    internal fun sourcesIn(capabilitiesJson: String): List<com.mtolba.printerhubpro.repo.CapabilitySourceStatus> {
        if (capabilitiesJson.isBlank()) return emptyList()
        return runCatching {
            val array = org.json.JSONObject(capabilitiesJson).optJSONArray("sources") ?: return emptyList()
            (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val source = o.optString("source", "").trim()
                if (source.isEmpty()) return@mapNotNull null
                com.mtolba.printerhubpro.repo.CapabilitySourceStatus(
                    source = source,
                    queried = o.optBoolean("queried", false),
                    claims = o.optInt("claims", 0),
                    note = o.optString("note", "")
                )
            }
        }.getOrDefault(emptyList())
    }

    const val SOURCE_LIVE_QUERY = "استعلام مباشر"
    const val SOURCE_SAVED = "محفوظ"

    /**
     * 50.19: the source rule above answered "live query" or "saved", which says when a value arrived, not
     * where it came from. It never separated the two live sources: an IPP attribute query and a PPD fetched
     * from the device have both been in the production path for as long as the rule has existed, and under
     * it both came out as the same word. Two genuinely different sources rendered identically is exactly
     * what "every phrase is traceable to an attribute whose source is known" forbids, and that collapse is
     * a gap the rule always had rather than one a later change opened. The snapshot records which sources
     * contributed, so the label names them: "live query (PPD)".
     *
     * A row with nothing recorded keeps the old word, which is still true as far as it goes.
     */
    private fun resolveSource(lastCapabilitiesSync: Long, sources: List<String>): String {
        val base = if (lastCapabilitiesSync > 0) SOURCE_LIVE_QUERY else SOURCE_SAVED
        val named = sources.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return if (named.isEmpty()) base else "$base (${named.joinToString("، ")})"
    }

    fun buildAttributes(inputs: CapabilityInputs): List<CapabilityAttribute> {
        val truth = safeCapabilityAvailability(inputs.capabilityTruth)
        val source = resolveSource(inputs.lastCapabilitiesSync, inputs.sourceProtocols)
        val verifiedAt = inputs.lastCapabilitiesSync

        fun attribute(key: String, label: String, raw: String): CapabilityAttribute {
            val stored = raw.trim()
            if (stored.isBlank()) {
                // R5a — explicit negative evidence with nothing concrete contradicting it.
                if (truth == CapabilityAvailability.UNSUPPORTED) {
                    return CapabilityAttribute(
                        key = key,
                        label = label,
                        value = "",
                        state = AttributeState.UNSUPPORTED,
                        source = source,
                        lastVerifiedAt = verifiedAt,
                        confidence = AttributeConfidence.REPORTED
                    )
                }
                // R1 — nothing stored: honest unknown, never a claim.
                return CapabilityAttribute(
                    key = key,
                    label = label,
                    value = "",
                    state = AttributeState.UNKNOWN,
                    source = source,
                    lastVerifiedAt = verifiedAt,
                    confidence = AttributeConfidence.INFERRED
                )
            }
            return when {
                // R5b — concrete stored values beat a negative summary flag.
                truth == CapabilityAvailability.UNSUPPORTED -> CapabilityAttribute(
                    key = key,
                    label = label,
                    value = stored,
                    state = AttributeState.SUPPORTED,
                    source = source,
                    lastVerifiedAt = verifiedAt,
                    confidence = AttributeConfidence.INFERRED
                )
                // R2 — confirmed by a successful capability query.
                truth == CapabilityAvailability.AVAILABLE -> CapabilityAttribute(
                    key = key,
                    label = label,
                    value = stored,
                    state = AttributeState.SUPPORTED,
                    source = source,
                    lastVerifiedAt = verifiedAt,
                    confidence = AttributeConfidence.CONFIRMED
                )
                // R3 — reported, but verification was only partial.
                truth == CapabilityAvailability.LIMITED -> CapabilityAttribute(
                    key = key,
                    label = label,
                    value = stored,
                    state = AttributeState.SUPPORTED,
                    source = source,
                    lastVerifiedAt = verifiedAt,
                    confidence = AttributeConfidence.REPORTED
                )
                // R4 — values exist but the overall truth was never confirmed.
                else -> CapabilityAttribute(
                    key = key,
                    label = label,
                    value = stored,
                    state = AttributeState.SUPPORTED,
                    source = source,
                    lastVerifiedAt = verifiedAt,
                    confidence = AttributeConfidence.INFERRED
                )
            }
        }

        return listOf(
            attribute("supportedPaperSources", "مصادر الورق", inputs.supportedPaperSources),
            attribute("supportedPaperSizes", "أحجام الورق", inputs.supportedPaperSizes),
            attribute("supportedQualities", "جودات الطباعة", inputs.supportedQualities),
            attribute("supportedColorModes", "أوضاع الألوان", inputs.supportedColorModes),
            attribute("supportedDuplexModes", "الطباعة على الوجهين", inputs.supportedDuplexModes),
            attribute("supportedResolutions", "الدقة", inputs.supportedResolutions),
            attribute("supportedMediaTypes", "أنواع الورق", inputs.supportedMediaTypes)
        )
    }

    /**
     * Short Arabic summary derived from the attribute list.
     * INFERRED counts as "غير معروفة" because per R1/R4 it means inferred-unknown.
     */
    fun confidenceSummary(attributes: List<CapabilityAttribute>): String {
        val confirmed = attributes.count { it.confidence == AttributeConfidence.CONFIRMED }
        val reported = attributes.count { it.confidence == AttributeConfidence.REPORTED }
        val unknown = attributes.count { it.confidence == AttributeConfidence.INFERRED }
        return "$confirmed خاصية مؤكدة، $reported مبلَّغة، $unknown غير معروفة"
    }

    fun capabilityInputs(printer: PrinterDevice): CapabilityInputs = CapabilityInputs.from(printer)

}
