package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.safeCapabilityAvailability

/**
 * Where a capability value came from (29.5), and how old it is (30.5).
 *
 * The device model records protocol support as five flags: IPP, LPD, SNMP, Web and raw/JetDirect.
 * PJL, PPD, Device ID and the Android PrintService have no flag on [PrinterDevice], so nothing here
 * ever claims them — a protocol the model does not record is not evidence that it answered.
 */
enum class CapabilitySource(val label: String) {
    /** A capability query succeeded and its answer is still inside the freshness window. */
    LIVE_PROTOCOL("قراءة حية من الطابعة"),

    /** Only the vendor profile names the model; the printer itself said nothing. */
    VENDOR_PROFILE("ملف الشركة"),

    /** Only a catalogue or model profile names it: the weakest evidence there is. */
    CATALOG_MODEL("ملف الموديل"),

    /** Values are stored with no record of what produced them or when. */
    STORED_SNAPSHOT("قيم محفوظة بلا مصدر"),

    /** Nothing at all is known about this printer's capabilities. */
    NONE("لا توجد بيانات")
}

enum class CapabilityFreshness { FRESH, STALE, UNKNOWN }

/**
 * 29.5 / 30.5: one printer's capability evidence, in the form the selection decision can score.
 *
 * [source] and [freshness] are deliberately separate: a live read from three days ago is still a
 * live read (source) and is also old (freshness). Collapsing them into one value is how a stale
 * model-file guess ends up looking confirmed.
 */
data class CapabilityTrust(
    val source: CapabilitySource,
    /** The protocols the device declares, comma-separated; "" when none is recorded. */
    val protocol: String,
    val freshness: CapabilityFreshness,
    /** Age of the last capability sync in milliseconds; -1 when there was never one. */
    val ageMs: Long,
    val confidence: AttributeConfidence,
    /** True only for a fresh, successful capability query. Nothing inferred is ever confirmed. */
    val liveConfirmed: Boolean,
    /** One line for the decision explanation, in the user's language. */
    val note: String,
    /**
     * The same line in English (row 50.97). The rule is one rule and it lives here, so its sentence
     * lives here too, in both languages, and the panel picks by locale. Empty means no English was
     * written for this state; the panel then shows [note].
     */
    val noteEn: String = ""
)

object CapabilityTrustRules {

    /** A capability answer older than this is reported as old, whatever it says. */
    const val DEFAULT_STALE_AFTER_MS = 24L * 60L * 60L * 1000L

    /** Protocol tokens the endpoint classification may carry, so only real protocols are named. */
    private val CLASSIFICATION_TOKENS = setOf("IPP", "IPPS", "LPD", "RAW", "JETDIRECT", "9100", "SNMP", "WEB")

    fun resolve(
        printer: PrinterDevice,
        nowMs: Long,
        staleAfterMs: Long = DEFAULT_STALE_AFTER_MS
    ): CapabilityTrust {
        val truth = safeCapabilityAvailability(printer.capabilityTruth)
        val syncedAt = printer.lastCapabilitiesSync
        val ageMs = if (syncedAt <= 0L) -1L else (nowMs - syncedAt).coerceAtLeast(0L)
        val freshness = when {
            ageMs < 0L -> CapabilityFreshness.UNKNOWN
            ageMs <= staleAfterMs.coerceAtLeast(0L) -> CapabilityFreshness.FRESH
            else -> CapabilityFreshness.STALE
        }
        val protocols = declaredProtocols(printer)
        // A recorded sync with a positive truth is provenance, however old it is. Age is handled by
        // freshness and by liveConfirmed, never by pretending the read came from somewhere else.
        val liveAnswered = ageMs >= 0L &&
            (truth == CapabilityAvailability.AVAILABLE || truth == CapabilityAvailability.LIMITED)
        val source = when {
            liveAnswered -> CapabilitySource.LIVE_PROTOCOL
            hasCatalogIdentity(printer) -> CapabilitySource.CATALOG_MODEL
            hasVendorIdentity(printer) -> CapabilitySource.VENDOR_PROFILE
            hasStoredValues(printer) -> CapabilitySource.STORED_SNAPSHOT
            else -> CapabilitySource.NONE
        }
        val liveConfirmed = source == CapabilitySource.LIVE_PROTOCOL &&
            truth == CapabilityAvailability.AVAILABLE &&
            freshness == CapabilityFreshness.FRESH
        val confidence = when {
            liveConfirmed -> AttributeConfidence.CONFIRMED
            source == CapabilitySource.LIVE_PROTOCOL -> AttributeConfidence.REPORTED
            else -> AttributeConfidence.INFERRED
        }
        return CapabilityTrust(
            source = source,
            protocol = protocols.joinToString(","),
            freshness = freshness,
            ageMs = ageMs,
            confidence = confidence,
            liveConfirmed = liveConfirmed,
            note = describe(printer, source, protocols, freshness, ageMs),
            noteEn = describeEn(printer, source, protocols, freshness, ageMs)
        )
    }

    /**
     * 30.5: what a capability claim is worth in the selection score. Only a fresh confirmation from
     * the printer scores above zero; a model-file guess costs the most, because it is the claim most
     * likely to be wrong about this exact device.
     */
    fun scoreAdjustment(trust: CapabilityTrust?): Double = when {
        trust == null -> 0.0
        trust.liveConfirmed -> 2.0
        trust.source == CapabilitySource.LIVE_PROTOCOL -> -1.0
        trust.source == CapabilitySource.STORED_SNAPSHOT -> -2.5
        trust.source == CapabilitySource.VENDOR_PROFILE -> -3.5
        trust.source == CapabilitySource.CATALOG_MODEL -> -4.5
        else -> -6.0
    }

    private fun declaredProtocols(printer: PrinterDevice): List<String> {
        val out = mutableListOf<String>()
        if (printer.ippSupported) out += "IPP"
        if (printer.lpdSupported) out += "LPD"
        if (printer.snmpSupported) out += "SNMP"
        if (printer.webSupported) out += "WEB"
        if (printer.rawSupported) out += "RAW"
        val classification = printer.endpointClassification.trim().uppercase()
        if (classification in CLASSIFICATION_TOKENS && out.none { it == classification }) {
            out += classification
        }
        return out
    }

    private fun hasCatalogIdentity(printer: PrinterDevice): Boolean =
        printer.catalogModelName.isNotBlank() ||
            printer.catalogSource.trim().uppercase().let { it.isNotEmpty() && it != "UNRESOLVED" }

    private fun hasVendorIdentity(printer: PrinterDevice): Boolean =
        printer.modelProfileKey.isNotBlank() ||
            printer.vendorProfile.trim().let { it.isNotEmpty() && it != "عام" }

    private fun hasStoredValues(printer: PrinterDevice): Boolean =
        printer.capabilitiesJson.isNotBlank() ||
            listOf(
                printer.supportedPaperSources,
                printer.supportedPaperSizes,
                printer.supportedQualities,
                printer.supportedColorModes,
                printer.supportedDuplexModes,
                printer.supportedResolutions,
                printer.supportedMediaTypes
            ).any { it.isNotBlank() }

    private fun describe(
        printer: PrinterDevice,
        source: CapabilitySource,
        protocols: List<String>,
        freshness: CapabilityFreshness,
        ageMs: Long
    ): String {
        val via = if (protocols.isEmpty()) "بروتوكول غير مسجل" else protocols.joinToString("، ")
        return when (source) {
            CapabilitySource.LIVE_PROTOCOL -> when (freshness) {
                CapabilityFreshness.FRESH -> "قدرات مقروءة الآن من الطابعة عبر $via."
                CapabilityFreshness.STALE -> "قدرات مقروءة من الطابعة عبر $via قبل ${formatAge(ageMs)}؛ قد تكون تغيّرت."
                CapabilityFreshness.UNKNOWN -> "قدرات مسجّلة من الطابعة عبر $via بلا وقت قراءة."
            }
            CapabilitySource.CATALOG_MODEL -> {
                val named = printer.catalogModelName.trim().ifBlank { printer.catalogSource.trim() }
                "قدرات من ملف الموديل ($named)؛ لم تؤكدها الطابعة، وقد تختلف عن هذا الجهاز."
            }
            CapabilitySource.VENDOR_PROFILE ->
                "قدرات من ملف الشركة (${printer.vendorProfile.trim()})؛ لم تؤكدها الطابعة."
            CapabilitySource.STORED_SNAPSHOT -> "قدرات محفوظة بلا مصدر ولا وقت تحقق."
            CapabilitySource.NONE -> "لا توجد أي بيانات قدرات لهذه الطابعة."
        }
    }

    /** [describe] in English. Same branches, same facts, nothing added. */
    private fun describeEn(
        printer: PrinterDevice,
        source: CapabilitySource,
        protocols: List<String>,
        freshness: CapabilityFreshness,
        ageMs: Long
    ): String {
        val via = if (protocols.isEmpty()) "no recorded protocol" else protocols.joinToString(", ")
        return when (source) {
            CapabilitySource.LIVE_PROTOCOL -> when (freshness) {
                CapabilityFreshness.FRESH -> "Capabilities read from the printer now over $via."
                CapabilityFreshness.STALE -> "Capabilities read from the printer over $via ${formatAgeEn(ageMs)} ago; they may have changed."
                CapabilityFreshness.UNKNOWN -> "Capabilities recorded from the printer over $via with no reading time."
            }
            CapabilitySource.CATALOG_MODEL -> {
                val named = printer.catalogModelName.trim().ifBlank { printer.catalogSource.trim() }
                "Capabilities from the model file ($named); the printer has not confirmed them, and they may differ from this device."
            }
            CapabilitySource.VENDOR_PROFILE ->
                "Capabilities from the vendor profile (${printer.vendorProfile.trim()}); the printer has not confirmed them."
            CapabilitySource.STORED_SNAPSHOT -> "Capabilities stored with no source and no verification time."
            CapabilitySource.NONE -> "There is no capability data at all for this printer."
        }
    }

    private fun formatAgeEn(ageMs: Long): String {
        val minutes = ageMs / 60_000L
        return when {
            minutes < 1L -> "less than a minute"
            minutes < 60L -> "$minutes minutes"
            minutes < 60L * 24L -> "${minutes / 60L} hours"
            else -> "${minutes / (60L * 24L)} days"
        }
    }

    private fun formatAge(ageMs: Long): String {
        val minutes = ageMs / 60_000L
        return when {
            minutes < 1L -> "أقل من دقيقة"
            minutes < 60L -> "$minutes دقيقة"
            minutes < 60L * 24L -> "${minutes / 60L} ساعة"
            else -> "${minutes / (60L * 24L)} يوم"
        }
    }
}
