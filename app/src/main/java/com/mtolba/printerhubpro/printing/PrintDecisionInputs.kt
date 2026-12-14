package com.mtolba.printerhubpro.printing

import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.ReachabilityTruth
import com.mtolba.printerhubpro.model.TrayTelemetryState
import org.json.JSONArray
import org.json.JSONObject

/**
 * Maps what the app already stores on a printer into the inputs of [PrintDecisionEngine].
 *
 * Tolerant on purpose: a value that is missing, blank or -1 becomes `null` ("not reported"), so the
 * engine can say "unknown" instead of inventing 0, 100 or "supported". No network, no probing: this
 * only reads the last stored snapshot, and the snapshot's age travels with it.
 */
object PrintDecisionInputs {

    private val PROBLEM_STATE_TOKENS = listOf(
        "ERROR", "JAM", "OFFLINE", "STOPPED", "COVER", "DOOR", "NO_PAPER", "PAPER_OUT", "TONER"
    )

    private val INK_KEYS = listOf("K", "C", "M", "Y", "photoBlack", "gray", "lightCyan", "lightMagenta")

    fun snapshot(printer: PrinterDevice, nowMs: Long = System.currentTimeMillis()): PrinterSnapshot {
        val trays = mutableListOf<ReportedTray>()
        val bins = mutableListOf<ReportedBin>()
        readTrays(printer.trayStatusJson, trays, bins)
        return PrinterSnapshot(
            printerId = printer.id,
            displayName = printer.customName.ifBlank { printer.name },
            protocol = printer.defaultProtocol,
            reachable = reachable(printer),
            operationalState = operationalState(printer),
            stateReasons = stateReasons(printer),
            trays = trays,
            outputBins = bins,
            supplies = readSupplies(printer.inkLevelsJson, printer.capabilitiesJson),
            supportedMediaSizes = tokens(printer.supportedPaperSizes),
            supportedMediaTypes = tokens(printer.supportedMediaTypes),
            // 6.28-6.33 / 32.5: the finishing operations the printer reported, or null when it reported
            // none. The reader below always existed; until the capability payload carried the values and
            // TruthfulStateEngine wrote them, this field was always null and PrintDecisionEngine's
            // FINISHING_UNSUPPORTED constraint could never fire.
            supportedFinishings = reportedFinishings(printer.capabilitiesJson).takeIf { it.isNotEmpty() },
            supportsColor = colorSupport(printer),
            supportsDuplex = duplexSupport(printer),
            supportedFlipEdges = flipEdges(printer),
            // Queue depth is not stored today. Claiming 0 would be a guess, so it stays unknown.
            queuedJobs = null,
            isDefault = printer.isDefault,
            stateSource = "PrinterDevice.status/onlineTruth/reachabilityTruth (lastSeen)",
            capabilitySource = "PrinterDevice.supported* lists",
            snapshotAgeSeconds = ((nowMs - printer.lastSeen).coerceAtLeast(0L)) / 1000L,
            // 29.5 / 30.5: where the capability values above came from, how old they are, and whether
            // the printer confirmed them. This is the first production caller of the trust rules, so
            // the engine's capability scoring stops being a library and starts being behaviour.
            // expectedRemainingMs stays unset on purpose: the queue estimate comes from the live
            // queue, and inventing one here would be exactly the guess this mapper exists to avoid.
            capabilityTrust = CapabilityTrustRules.resolve(printer, nowMs),
            // 29.3: identity as far as the app knows it. A catalog match beats a hint, and the source
            // says which one it was.
            manufacturer = printer.brandHint.takeIf { it.isNotBlank() },
            model = printer.catalogModelName.takeIf { it.isNotBlank() } ?: printer.modelHint.takeIf { it.isNotBlank() },
            modelSource = when {
                printer.catalogModelName.isNotBlank() -> "catalog"
                printer.modelHint.isNotBlank() -> "hint"
                else -> ""
            },
            // 29.3: the firmware version the printer itself reported, as stored by the capability query
            // (PrinterDevice.firmwareVersion, written only through FirmwareVersionRules.merge). Blank is
            // "never reported", which is not a version, so it stays null.
            firmware = printer.firmwareVersion?.trim()?.takeIf { it.isNotEmpty() },
            // 29.3: accessories, only from what the printer reported about itself.
            accessories = accessories(printer),
            // 29.3: nothing stored names the device's region, so this stays null rather than being guessed.
            region = null,
            supportedResolutionsDpi = parseDpi(printer.supportedResolutions),
            // 32.3: only what the printer itself reported (stored by the Get-Printer-Attributes read at submit).
            // Absent means not reported, which stays null, never "all" and never 0 mm.
            supportedScalings = IppLayoutCapabilities.storedScalings(printer.capabilitiesJson),
            minMarginMm = IppLayoutCapabilities.storedMinMarginMm(printer.capabilitiesJson),
            // 34.26: the per-edge sets, from the same row the whole-millimetre floor comes from.
            marginValues = Margins.stored(printer.capabilitiesJson).values
        )
    }

    /** 30.2: "600x600dpi, 1200" becomes [600, 1200]. null when nothing readable, never a default. */
    internal fun parseDpi(raw: String): List<Int>? =
        Regex("\\d{2,5}").findAll(raw).map { it.value.toInt() }.filter { it in 72..9600 }.distinct().toList()
            .takeIf { it.isNotEmpty() }

    // ---- trays ---------------------------------------------------------------------------

    private fun readTrays(json: String, trays: MutableList<ReportedTray>, bins: MutableList<ReportedBin>) {
        val array = runCatching { JSONArray(json.ifBlank { "[]" }) }.getOrNull() ?: return
        for (index in 0 until array.length()) {
            val entry = array.optJSONObject(index) ?: continue
            if (entry.optString("kind").equals("output", ignoreCase = true)) {
                bins += ReportedBin(
                    name = entry.optString("name").ifBlank { "output-${index + 1}" },
                    state = entry.optString("state").ifBlank { "NOT_REPORTED" },
                    freePercent = percentOrNull(entry, "freePercent"),
                    source = entry.optString("sourceProtocol")
                )
                continue
            }
            val source = entry.optString("source").ifBlank { "tray-${index + 1}" }
            val state = entry.optString("state").trim().uppercase()
            trays += ReportedTray(
                id = source,
                name = source,
                mediaSize = entry.optString("mediaName").takeIf { it.isNotBlank() },
                mediaType = entry.optString("mediaType").takeIf { it.isNotBlank() },
                levelPercent = percentOrNull(entry, "levelPercent"),
                ready = when (state) {
                    "READY", "LOW" -> true
                    "", "UNKNOWN", "NOT_REPORTED" -> null
                    else -> false
                },
                source = entry.optString("sourceProtocol"),
                kind = PrintTrayKinds.classify(source),
                // 31.2: only a stored weight is passed on. The key is the one a tray entry would carry
                // if the protocol layer reported it; absent or non-positive means not reported.
                mediaWeightGsm = entry.optInt("mediaWeightGsm", -1).takeIf { it > 0 }
            )
        }
    }

    // ---- supplies ------------------------------------------------------------------------

    /**
     * 31.7: what the printer last reported about its consumables. inkLevelsJson first, because SNMP gives the
     * live level; the IPP marker answer is used only when nothing was stored there, so a printer that answers
     * Get-Printer-Attributes and nothing else is no longer shown as "not reported".
     */
    private fun readSupplies(inkLevelsJson: String, capabilitiesJson: String = ""): List<ReportedSupply> {
        val fromInk = readInkLevels(inkLevelsJson)
        if (fromInk.isNotEmpty()) return fromInk
        return IppMarkerSupplies.stored(capabilitiesJson).orEmpty()
    }

    private fun readInkLevels(json: String): List<ReportedSupply> {
        val root = runCatching { JSONObject(json.ifBlank { "{}" }) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<ReportedSupply>()
        val channels = root.optJSONArray("channels")
        if (channels != null) {
            for (index in 0 until channels.length()) {
                val entry = channels.optJSONObject(index) ?: continue
                val level = percentOrNull(entry, "level") ?: continue
                out += ReportedSupply(
                    channel = entry.optString("channel").ifBlank {
                        entry.optString("colorChannel").ifBlank { "channel-${index + 1}" }
                    },
                    kind = supplyKind(entry.optString("kind")),
                    levelPercent = level,
                    source = entry.optString("source").ifBlank { "inkLevelsJson" }
                )
            }
        }
        if (out.isEmpty()) {
            INK_KEYS.forEach { key ->
                val level = percentOrNull(root, key) ?: return@forEach
                out += ReportedSupply(
                    channel = key,
                    kind = SupplyKind.INK,
                    levelPercent = level,
                    source = "inkLevelsJson"
                )
            }
        }
        return out
    }

    private fun supplyKind(raw: String): SupplyKind = when (raw.trim().lowercase()) {
        "toner" -> SupplyKind.TONER
        "drum", "photoconductor" -> SupplyKind.DRUM
        "fuser" -> SupplyKind.FUSER
        "waste", "waste_toner", "waste-toner" -> SupplyKind.WASTE_TONER
        "maintenance", "maintenance_kit" -> SupplyKind.MAINTENANCE_KIT
        "ink", "" -> SupplyKind.INK
        else -> SupplyKind.OTHER
    }

    /**
     * 29.3: the accessories the printer reported, or null when it reported none of them.
     *
     * Two sources, both the printer's own answers: a two-sided mode in supportedDuplexModes means a duplex
     * unit is fitted, and the finishing operations in capabilitiesJson are the ones only a finisher can do.
     * Nothing is inferred from the model name. A printer that said neither gives null, which is "not
     * reported" - an empty list would read as "it has no accessories", which is a different claim.
     */
    private fun accessories(printer: PrinterDevice): List<String>? {
        val out = mutableListOf<String>()
        val duplex = tokens(printer.supportedDuplexModes)?.map { it.uppercase() }.orEmpty()
        val twoSided = duplex.any {
            it.contains("TWO_SIDED") || it.contains("TWO-SIDED") || it.contains("DUPLEX") ||
                it.contains("SHORT_EDGE") || it.contains("LONG_EDGE")
        }
        if (twoSided) out += "duplex-unit"
        out += reportedFinishings(printer.capabilitiesJson)
        return out.takeIf { it.isNotEmpty() }
    }

    /**
     * Finishings the printer reported, from finishings-supported (IPP) or finishings, as it named them.
     *
     * Internal because the plan builder reads the same key to fill `PrinterCaps.finishings`: one
     * reader, so the plan's guard and the selection constraint cannot disagree about what the printer
     * reported.
     */
    /**
     * 34.26.b: the output orders the printer itself reported, from `page-delivery-supported` in its
     * Get-Printer-Attributes answer, in the app's own order and only the keywords this app can send.
     *
     * Empty means it reported none, and that is what the setup screen reads as "this printer's connection
     * cannot express output order" - IPP can carry `page-delivery`; RAW, LPD and PJL cannot, and the file's own
     * page order prints. An empty list is therefore a fact to say out loud, not a refusal to record.
     */
    internal fun reportedPageDeliveries(capabilitiesJson: String): List<String> {
        val obj = runCatching { JSONObject(capabilitiesJson.ifBlank { "{}" }) }.getOrNull() ?: return emptyList()
        val raw = mutableListOf<String>()
        val key = "page-delivery-supported"
        if (obj.has(key) && !obj.isNull(key)) {
            val array = obj.optJSONArray(key)
            if (array != null) {
                for (index in 0 until array.length()) raw += array.optString(index)
            } else {
                raw += obj.optString(key).split(',', ';', '|', ' ')
            }
        }
        val reported = raw.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        return PAGE_DELIVERY_KEYWORDS.filter { it in reported }
    }

    /** 34.26.b: the three PWG 5100.1 `page-delivery` keywords, in the order the app offers them. */
    internal val PAGE_DELIVERY_KEYWORDS = listOf("standard", "reverse-order", "same-order-reverse")

    internal fun reportedFinishings(capabilitiesJson: String): List<String> {
        val obj = runCatching { JSONObject(capabilitiesJson.ifBlank { "{}" }) }.getOrNull() ?: return emptyList()
        val raw = mutableListOf<String>()
        for (key in listOf("finishings-supported", "finishings")) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val array = obj.optJSONArray(key)
            if (array != null) {
                for (index in 0 until array.length()) raw += array.optString(index)
            } else {
                raw += obj.optString(key).split(',', ';', '|', ' ')
            }
        }
        return raw.map { it.trim() }.filter { it.isNotEmpty() && !it.equals("none", ignoreCase = true) }.distinct()
    }

    // ---- live state and capabilities -----------------------------------------------------

    private fun reachable(printer: PrinterDevice): Boolean? = when (printer.reachabilityTruth) {
        ReachabilityTruth.REACHABLE.name -> true
        ReachabilityTruth.UNREACHABLE.name -> false
        else -> if (printer.onlineTruth == PrinterOnlineState.OFFLINE.name) false else null
    }

    private fun operationalState(printer: PrinterDevice): String {
        val status = printer.status.trim().uppercase()
        if (status.isNotEmpty() && status != "UNKNOWN") return status
        return when (printer.onlineTruth) {
            PrinterOnlineState.ONLINE.name -> "IDLE"
            PrinterOnlineState.BUSY.name -> "PROCESSING"
            PrinterOnlineState.OFFLINE.name -> "OFFLINE"
            PrinterOnlineState.DEGRADED.name -> "DEGRADED"
            else -> "UNKNOWN"
        }
    }

    private fun stateReasons(printer: PrinterDevice): List<String> {
        val out = mutableListOf<String>()
        val status = printer.status.trim().uppercase()
        if (status.isNotEmpty() && PROBLEM_STATE_TOKENS.any { status.contains(it) }) out += status.lowercase()
        if (printer.trayTruth == TrayTelemetryState.EMPTY.name) out += "media-empty"
        if (printer.onlineTruth == PrinterOnlineState.OFFLINE.name) out += "offline"
        return out.distinct()
    }

    private fun colorSupport(printer: PrinterDevice): Boolean? {
        val values = tokens(printer.supportedColorModes)?.map { it.uppercase() } ?: return null
        val colour = values.any {
            it.contains("COLOR") || it.contains("COLOUR") || it == "RGB" || it == "CMYK"
        }
        val mono = values.any { it.contains("MONO") || it.contains("GRAY") || it.contains("GREY") }
        return when {
            colour -> true
            mono -> false
            else -> null
        }
    }

    /** 34.11: "long"/"short" only when the printer's own duplex modes name them; otherwise unknown (null). */
    internal fun flipEdges(printer: PrinterDevice): Set<String>? {
        val values = tokens(printer.supportedDuplexModes)?.map { it.uppercase() } ?: return null
        val edges = buildSet {
            if (values.any { it.contains("LONG_EDGE") || it.contains("LONG-EDGE") }) add("long")
            if (values.any { it.contains("SHORT_EDGE") || it.contains("SHORT-EDGE") }) add("short")
        }
        return edges.takeIf { it.isNotEmpty() }
    }

    private fun duplexSupport(printer: PrinterDevice): Boolean? {
        val values = tokens(printer.supportedDuplexModes)?.map { it.uppercase() } ?: return null
        val duplex = values.any {
            it.contains("DUPLEX") || it.contains("TWO_SIDED") || it.contains("SHORT_EDGE") || it.contains("LONG_EDGE")
        }
        val simplex = values.any { it.contains("SIMPLEX") || it.contains("ONE_SIDED") }
        return when {
            duplex -> true
            simplex -> false
            else -> null
        }
    }

    private fun tokens(raw: String): List<String>? = raw
        .split(',', ';', '|', '\n')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .takeIf { it.isNotEmpty() }

    private fun percentOrNull(entry: JSONObject, key: String): Int? {
        if (!entry.has(key)) return null
        return entry.optInt(key, -1).takeIf { it in 0..100 }
    }
}
