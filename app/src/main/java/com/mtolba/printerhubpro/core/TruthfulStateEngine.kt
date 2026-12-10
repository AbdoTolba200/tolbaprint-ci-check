package com.mtolba.printerhubpro.core

import com.mtolba.printerhubpro.model.CapabilityAvailability
import com.mtolba.printerhubpro.model.ConsumableState
import com.mtolba.printerhubpro.model.ErrorTelemetryState
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import com.mtolba.printerhubpro.model.TrayTelemetryState
import com.mtolba.printerhubpro.model.parseCapabilityAvailability
import com.mtolba.printerhubpro.model.parseConsumableState
import com.mtolba.printerhubpro.model.parseErrorTelemetryState
import com.mtolba.printerhubpro.model.parseOnlineState
import com.mtolba.printerhubpro.model.parsePaperTelemetryState
import com.mtolba.printerhubpro.model.parseReachabilityTruth
import com.mtolba.printerhubpro.model.parseTrayTelemetryState
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import com.mtolba.printerhubpro.printing.writeReportedMediaDefault
import com.mtolba.printerhubpro.printing.writeReportedMediaReady

/**
 * Stage-1 truthful-state normalization and merge helpers.
 * Unknown/NotReported/Unsupported are preserved as first-class states.
 */
object TruthfulStateEngine {

    data class CoreStatusSnapshot(
        val onlineTruth: PrinterOnlineState,
        val reachabilityTruth: ReachabilityTruth,
        val consumablesTruth: ConsumableState,
        val trayTruth: TrayTelemetryState,
        val paperTruth: PaperTelemetryState,
        val errorTruth: ErrorTelemetryState,
        val capabilityTruth: CapabilityAvailability,
        val capabilitiesJson: String,
        val trayStatusJson: String,
        val diagnosticsJson: String,
        val recommendationLines: List<String>,
        /**
         * I-3 (spec §5.3): K/C/M/Y levels derived from the Rust merge result's real
         * consumable readings. Empty string = the merge carried no real consumable
         * data, in which case applySnapshot preserves the printer's existing
         * inkLevelsJson instead of degrading known levels to sentinels.
         */
        val inkLevelsJson: String = ""
    )

    fun mergeFromRust(
        printer: PrinterDevice,
        ippResult: RustNetBridge.IppOperationResult?,
        snmpResult: RustNetBridge.SnmpProbeResult?,
        pjlResult: RustNetBridge.PjlProbeResult?,
        traceId: String
    ): CoreStatusSnapshot {
        val ippJson = if (ippResult == null) JSONObject().toString() else ippResult.toJson().toString()
        val snmpJson = if (snmpResult == null) JSONObject().toString() else snmpResult.toJson().toString()
        val pjlJson = if (pjlResult == null) JSONObject().toString() else pjlResult.toJson().toString()

        val merged = RustNetBridge.mergeCapabilityStatus(
            ippResultJson = ippJson,
            snmpResultJson = snmpJson,
            pjlResultJson = pjlJson,
            requestTraceId = traceId
        )

        val capabilitiesJson = JSONObject().apply {
            put("copiesSupported", merged.capabilities.copiesSupported)
            val copiesRaw = merged.capabilities.copiesSupported
            // The only writer of these three keys. PresetValidator and PrintFlowModels read them,
            // and a second producer used to exist in PrinterRepository (mergeCapabilitiesWithIppCopies)
            // until it was deleted as dead code: if a field here looks wrong, this is the one place
            // that decides it, not one of two.
            put("ippCopiesSupported", copiesRaw.isNotBlank() && !copiesRaw.equals("NOT_REPORTED", true))
            put("ippCopiesSupportedRaw", copiesRaw)
            val copiesMax = copiesRaw.substringAfter('-', "").trim().toIntOrNull()
            if (copiesMax != null) put("ippCopiesSupportedMax", copiesMax)
            put("paperSizes", JSONArray(merged.capabilities.paperSizes))
            put("trays", JSONArray(merged.capabilities.trays))
            put("duplexModes", JSONArray(merged.capabilities.duplexModes))
            put("colorModes", JSONArray(merged.capabilities.colorModes))
            put("qualityModes", JSONArray(merged.capabilities.qualityModes))
            put("mediaTypes", JSONArray(merged.capabilities.mediaTypes))
            // 6.28-6.33 / 29.12 / 32.7: the finishing operations the printer itself reported, written
            // under the key PrintDecisionInputs already reads. Nothing is written when the printer
            // listed none, so the stored snapshot keeps "not reported" instead of claiming the device
            // cannot finish. This is the writer that was missing: the reader existed, the key was
            // never written, and the selection constraint could only ever see duplex-unit.
            if (merged.capabilities.finishingOptions.isNotEmpty()) {
                put("finishings-supported", JSONArray(merged.capabilities.finishingOptions))
            }
            // Spec 8.30 media-default: the printer's own default media, written through the one
            // place its keys live (printing/CapabilityKeys.kt) so the reader in the brain facts
            // cannot drift from this writer. Nothing is written when the printer reported none.
            writeReportedMediaDefault(
                this,
                merged.capabilities.mediaDefault,
                merged.capabilities.mediaColDefault,
                System.currentTimeMillis()
            )
            // Spec 31.3: which media the printer says is loaded right now, stamped the same way as
            // the default media above and through the same key constants.
            writeReportedMediaReady(this, ippResult?.mediaReady.orEmpty(), System.currentTimeMillis())
            put("capabilityTruth", merged.capabilities.capabilityTruth)
            put("mergedClassification", merged.classification)
            put("mergedReason", merged.reason)
            put("traceRequestId", merged.traceRequestId)
            // Spec 8 honesty: the Rust Get-Printer-Attributes request already asks
            // for document-format-supported, but the merge never persisted it, so
            // nothing could warn BEFORE printing that an image/PDF will be rejected.
            // Persist the raw list now; absent attribute = not written (never
            // claim support the printer did not report).
            val documentFormats = documentFormatsFromIppAttributes(ippResult?.attributes)
            if (documentFormats.isNotEmpty()) {
                put("ippDocumentFormats", JSONArray(documentFormats))
                put("ippDocumentFormatsSource", "IPP_GET_PRINTER_ATTRIBUTES")
                put("ippDocumentFormatsVerifiedAt", System.currentTimeMillis())
            }
        }.toString()

        val trayStatusJson = buildTrayStatusJson(merged.trays, merged.outputTrays, ippResult?.mediaColReady.orEmpty())

        // I-3 (spec §5.3): real SNMP consumable readings become honest K/C/M/Y levels.
        // mergeCapabilityStatus only emits a non-negative levelPercent when the raw
        // SNMP reading had BOTH level and maxCapacity present (Rust merge.rs turns
        // RFC 3805 sentinels -2/-3 and missing capacity into -1), so >= 0 here means
        // real, reported data — never a guess.
        val inkLevelsJson = inkLevelsJsonFromConsumables(merged.consumables)

        val diagnosticsJson = JSONObject().apply {
            put("traceRequestId", merged.traceRequestId)
            put("classification", merged.classification)
            put("reason", merged.reason)
            put("diagnostics", JSONArray(merged.diagnostics))
            put("errors", JSONArray(merged.errors))
            put("recommendations", JSONArray(merged.recommendations))
            if (snmpResult != null) {
                put("snmpClassification", snmpResult.classification)
                put("snmpReason", snmpResult.reason)
                put("snmpRequestCount", snmpResult.requestCount)
            }
            if (pjlResult != null) {
                put("pjlClassification", pjlResult.classification)
                put("pjlReason", pjlResult.reason)
                put("pjlIdentity", pjlResult.identity)
            }
            if (ippResult != null) {
                put("ippClassification", ippResult.classification)
                put("ippReason", ippResult.reason)
                put("ippStatus", ippResult.ippStatusCode)
                put("httpStatus", ippResult.httpStatus)
            }
        }.toString()

        return CoreStatusSnapshot(
            onlineTruth = parseOnlineState(merged.onlineTruth),
            reachabilityTruth = parseReachabilityTruth(merged.reachabilityTruth),
            consumablesTruth = parseConsumableState(merged.consumablesTruth),
            trayTruth = parseTrayTelemetryState(merged.trayTruth),
            paperTruth = parsePaperTelemetryState(merged.paperTruth),
            errorTruth = parseErrorTelemetryState(merged.errorTruth),
            capabilityTruth = parseCapabilityAvailability(merged.capabilityTruth),
            capabilitiesJson = capabilitiesJson,
            trayStatusJson = trayStatusJson,
            diagnosticsJson = diagnosticsJson,
            recommendationLines = merged.recommendations,
            inkLevelsJson = inkLevelsJson
        )
    }

    /**
     * Spec 8: extract the `document-format-supported` values a real
     * Get-Printer-Attributes answer carried. Multi-valued IPP attributes arrive as
     * repeated entries; values are kept verbatim (MIME strings, no normalization)
     * and de-duplicated. Empty when the printer did not report the attribute.
     */
    fun documentFormatsFromIppAttributes(attributes: List<RustNetBridge.IppAttribute>?): List<String> {
        if (attributes.isNullOrEmpty()) return emptyList()
        return attributes
            .asSequence()
            .filter { it.name.equals("document-format-supported", ignoreCase = true) }
            .map { it.value.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .toList()
    }

    fun applySnapshot(printer: PrinterDevice, snapshot: CoreStatusSnapshot): PrinterDevice {
        val recommendation = snapshot.recommendationLines.joinToString(" | ").ifBlank { printer.smartRecommendation }
        return printer.copy(
            status = snapshot.onlineTruth.name,
            endpointReachability = snapshot.reachabilityTruth.name,
            reachabilityTruth = snapshot.reachabilityTruth.name,
            onlineTruth = snapshot.onlineTruth.name,
            consumablesTruth = snapshot.consumablesTruth.name,
            trayTruth = snapshot.trayTruth.name,
            paperTruth = snapshot.paperTruth.name,
            errorTruth = snapshot.errorTruth.name,
            capabilityTruth = snapshot.capabilityTruth.name,
            capabilitiesJson = snapshot.capabilitiesJson,
            trayStatusJson = snapshot.trayStatusJson,
            // I-3 (spec §5.3): write the merge-derived ink levels only when the merge
            // actually reported real consumable data; otherwise keep whatever the
            // printer already carries (never degrade known levels to sentinels).
            inkLevelsJson = snapshot.inkLevelsJson.ifBlank { printer.inkLevelsJson },
            diagnosticsJson = snapshot.diagnosticsJson,
            tonerStatus = snapshot.consumablesTruth.name,
            paperStatus = snapshot.paperTruth.name,
            smartRecommendation = recommendation,
            lastStatusDetails = listOf(printer.lastStatusDetails, recommendation)
                .filter { it.isNotBlank() }
                .joinToString("\n")
        )
    }

    /**
     * I-3 (spec §5.3): maps real consumable entries from a Rust merge result into
     * inkLevelsJson. The legacy flat {"K","C","M","Y"} keys are still written
     * (plus flat keys for non-channel supplies) so existing readers keep working.
     * Alongside them a "v2" object (PVI_DESIGN.md §3) carries the FULL channel
     * set — photoBlack/gray/lightCyan/lightMagenta included — and per-supply
     * entries with level|sentinel(-1/-2/-3), status and source. Sentinels are
     * never mapped to 0 or 100. The legacy flat channel keys keep legacy
     * semantics (real percents only, unmatched = -1); the v2 object preserves
     * UNKNOWN/UNSUPPORTED per channel. Percent = round(level/max*100) as computed
     * by mergeCapabilityStatus, clamped 0..100 upstream. Returns "" when no entry
     * carries a real value, so callers can preserve the printer's existing
     * inkLevelsJson instead of writing all-sentinel data.
     */
    fun inkLevelsJsonFromConsumables(consumables: List<RustNetBridge.MergedConsumable>): String {
        val legacyLevels = linkedMapOf("K" to -1, "C" to -1, "M" to -1, "Y" to -1)
        val channelLevels = linkedMapOf<String, Int>() // colorChannel -> level or sentinel
        val otherLevels = linkedMapOf<String, Int>()
        val supplyEntries = mutableListOf<Triple<String, String, Int>>() // name, type, level
        consumables.forEach { consumable ->
            val name = consumable.name.trim().lowercase(Locale.US)
            if (name.isBlank()) return@forEach
            val percent = consumable.levelPercent
            // Real levels are 0..100; -1/-2/-3 are sentinels; anything else is junk.
            if (percent < -3 || percent > 100) return@forEach
            // Names such as "waste toner" must remain a maintenance supply;
            // the generic toner keyword must not misclassify them as black.
            // A tri-colour cartridge carries three colours in one unit; it is not the
            // black level, so it keeps its own entry (spec 31.7).
            val triColour = Regex("(^|[^a-z])tri[- ]?colou?r").containsMatchIn(name)
            val nonChannel = triColour || listOf("waste", "drum", "fuser", "maintenance", "adf", "roller")
                .any { name.contains(it) }
            // Order matters: "photo black" before "black", "light cyan" before "cyan".
            val colorChannel = when {
                nonChannel -> null
                name.contains("photo") && name.contains("black") -> "photoBlack"
                name.contains("gray") || name.contains("grey") -> "gray"
                name.contains("light") && name.contains("cyan") -> "lightCyan"
                name.contains("light") && name.contains("magenta") -> "lightMagenta"
                name.contains("cyan") -> "cyan"
                name.contains("magenta") -> "magenta"
                name.contains("yellow") -> "yellow"
                name.contains("black") || name.contains("toner") || name.contains("ink") -> "black"
                else -> null
            }
            if (colorChannel != null) {
                if (colorChannel !in channelLevels) channelLevels[colorChannel] = percent
                if (percent in 0..100) {
                    legacyKeyForColorChannel(colorChannel)?.let { legacyKey ->
                        if (legacyLevels[legacyKey] == -1) legacyLevels[legacyKey] = percent
                    }
                }
            } else {
                val key = name.replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { return@forEach }
                supplyEntries.add(Triple(name, supplyTypeFor(name), percent))
                // JSONObject keys are stable across probes and preserve the raw
                // telemetry value for non-ink visual-profile components.
                if (percent in 0..100) otherLevels.putIfAbsent(key, percent)
            }
        }
        if (legacyLevels.values.none { it >= 0 } &&
            channelLevels.values.none { it >= 0 } &&
            otherLevels.isEmpty()
        ) {
            return ""
        }
        val v2 = JSONObject()
            .put(
                "channels",
                JSONArray().apply {
                    channelLevels.forEach { (colorChannel, level) ->
                        put(
                            JSONObject()
                                .put("channel", channelCodeFor(colorChannel))
                                .put("colorChannel", colorChannel)
                                .put("level", level)
                                .put("status", statusForInkLevel(level))
                                .put("source", "PRINTER_TELEMETRY")
                        )
                    }
                }
            )
            .put(
                "consumables",
                JSONArray().apply {
                    supplyEntries.forEach { (name, type, level) ->
                        put(
                            JSONObject()
                                .put("name", name)
                                .put("type", type)
                                .put("level", level)
                                .put("status", statusForInkLevel(level))
                                .put("source", "PRINTER_TELEMETRY")
                        )
                    }
                }
            )
        return JSONObject()
            .put("K", legacyLevels.getValue("K"))
            .put("C", legacyLevels.getValue("C"))
            .put("M", legacyLevels.getValue("M"))
            .put("Y", legacyLevels.getValue("Y"))
            .apply { otherLevels.forEach { (key, value) -> put(key, value) } }
            .put("v2", v2)
            .toString()
    }

    private fun legacyKeyForColorChannel(colorChannel: String): String? = when (colorChannel) {
        "black" -> "K"
        "cyan" -> "C"
        "magenta" -> "M"
        "yellow" -> "Y"
        else -> null
    }

    private fun channelCodeFor(colorChannel: String): String = when (colorChannel) {
        "black" -> "K"
        "cyan" -> "C"
        "magenta" -> "M"
        "yellow" -> "Y"
        "photoBlack" -> "PK"
        "gray" -> "GY"
        "lightCyan" -> "LC"
        "lightMagenta" -> "LM"
        else -> colorChannel
    }

    /** Sentinel-safe status; -1/-2/-3 are never mapped to 0 or 100. */
    private fun statusForInkLevel(level: Int): String = when {
        level == 0 -> "EMPTY"
        level in 1..15 -> "LOW"
        level in 16..100 -> "OK"
        level == -2 -> "UNKNOWN"
        level == -3 -> "UNSUPPORTED"
        else -> "NOT_REPORTED"
    }

    private fun supplyTypeFor(name: String): String = when {
        name.contains("waste") -> "waste"
        name.contains("drum") -> "drum"
        name.contains("fuser") -> "fuser"
        name.contains("maintenance") -> "maintenance"
        name.contains("adf") -> "adf"
        name.contains("roller") -> "roller"
        else -> "other"
    }

    private fun RustNetBridge.IppOperationResult.toJson(): JSONObject {
        return JSONObject().apply {
            put("ok", ok)
            put("operation", operation)
            put("traceRequestId", traceRequestId)
            put("classification", classification)
            put("reason", reason)
            put("httpStatus", httpStatus)
            put("ippStatusCode", ippStatusCode)
            put("ippStatusText", ippStatusText)
            put("requestId", requestId)
            put("attributes", JSONArray().apply {
                attributes.forEach { attr ->
                    put(
                        JSONObject().apply {
                            put("group", attr.group)
                            put("name", attr.name)
                            put("value", attr.value)
                            put("valueTag", attr.valueTag)
                        }
                    )
                }
            })
        }
    }

    private fun RustNetBridge.SnmpProbeResult.toJson(): JSONObject {
        return JSONObject().apply {
            put("ok", ok)
            put("classification", classification)
            put("reason", reason)
            put("traceRequestId", traceRequestId)
            put("onlineState", onlineState)
            put("errorState", errorState)
            put("trays", JSONArray().apply {
                trays.forEach { tray ->
                    put(
                        JSONObject().apply {
                            put("index", tray.index)
                            put("name", tray.name)
                            put("state", tray.state)
                            put("capacity", tray.capacity)
                            put("currentLevel", tray.currentLevel)
                            put("stateCode", tray.stateCode)
                        }
                    )
                }
            })
            put("consumables", JSONArray().apply {
                consumables.forEach { c ->
                    put(
                        JSONObject().apply {
                            put("index", c.index)
                            put("name", c.name)
                            put("state", c.state)
                            put("level", c.level)
                            put("maxCapacity", c.maxCapacity)
                        }
                    )
                }
            })
        }
    }

    private fun RustNetBridge.PjlProbeResult.toJson(): JSONObject {
        return JSONObject().apply {
            put("ok", ok)
            put("classification", classification)
            put("reason", reason)
            put("traceRequestId", traceRequestId)
            put("identity", identity)
            // The payload key stays "statusLines": it is a stored shape, and renaming it would make
            // rows written before this change read as no lines instead of the lines they hold. The
            // field it carries is the answer text to three queries, and is named for that upstream.
            put("statusLines", JSONArray(answerLines))
        }
    }
}
