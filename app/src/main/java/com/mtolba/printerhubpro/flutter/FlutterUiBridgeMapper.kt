package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.protocolReportsJobState
import com.mtolba.printerhubpro.printing.CapabilityConfidence
import com.mtolba.printerhubpro.printing.CapabilityInputs
import com.mtolba.printerhubpro.network.LanSweep
import java.util.Locale

object FlutterUiBridgeMapper {
    fun printerSummary(printer: PrinterDevice): Map<String, Any?> {
        val matchType = CatalogMatchType.of(printer.catalogSource)
        val imageKey = resolveVisualKey(printer)
        val visualLabel = buildVisualLabel(printer)
        return mapOf(
            "id" to printer.id,
            "displayName" to printer.customName.ifBlank { printer.name },
            "vendor" to printer.vendorProfile.ifBlank { printer.brandHint },
            "model" to printer.catalogModelName.ifBlank { printer.modelHint },
            "family" to printer.modelProfileKey,
            // Troubleshooting guide routing only: which family of guide text fits this printer.
            // Derived from the stored profile and identity hints, never from live state, and
            // "generic" whenever nothing identifies the device.
            "printerCategory" to PrinterCategoryResolver.of(
                profileKey = printer.modelProfileKey,
                imageHint = printer.deviceImageHint,
                vendorProfile = printer.vendorProfile,
                deviceKind = printer.deviceKind,
                identity = listOf(
                    printer.catalogModelName,
                    printer.modelHint,
                    printer.brandHint,
                    printer.name,
                    printer.customName,
                    printer.webTitle
                ).joinToString(" ")
            ).key,
            "imageUrl" to printer.catalogImageUrl,
            "imageAssetKey" to imageKey,
            "onlineState" to printer.onlineTruth,
            "readinessState" to printer.healthSummary,
            // M2 (Bridge Contract V2): actionable guidance + state hint derived from the
            // same truth data LocalWebServiceBackend/PrinterRepository use (truth enums,
            // inkLevelsJson sentinels, trayStatusJson, lastSeen staleness, responseTimeMs).
            // Empty recommendedAction = nothing actionable (never synthesized).
            "recommendedAction" to buildRecommendedAction(printer),
            "statusHint" to buildStatusHint(printer),
            "lastSeenMs" to printer.lastSeen,
            // §51.21: the card's confidence wording is the core band's label and nothing else.
            // This used to turn compatibilityScore into four words with its own thresholds
            // (90/70/45 against the core's 85/50), which made a second definition of "confirmed"
            // that drifted from the tested one. Empty when the row has no band, so the card says
            // nothing instead of guessing.
            "confidenceLabel" to DiscoveryFingerprint.bandForRow(
                kindOverride = printer.kindOverride,
                correctedAtMs = printer.kindOverrideAt,
                diagnosticsJson = printer.diagnosticsJson
            ).let { it?.arabicLabel ?: "" },
            // The band itself, so the card can pick a chip colour without re-deriving anything.
            "confidenceBand" to DiscoveryFingerprint.bandForRow(
                kindOverride = printer.kindOverride,
                correctedAtMs = printer.kindOverrideAt,
                diagnosticsJson = printer.diagnosticsJson
            ).let { it?.name ?: "" },
            "confidenceScore" to printer.compatibilityScore / 100.0,
            "connectionKind" to printer.connectionType,
            "primaryProtocol" to printer.defaultProtocol,
            "ipAddress" to printer.ip,
            "lastSeenText" to printer.lastSeen,
            "isDefault" to printer.isDefault,
            "isFavorite" to printer.isFavorite,
            // Phase 2c: never the password itself, only whether one is saved.
            "authRequired" to printer.authRequired,
            "hasSavedCredentials" to printer.authPassword.isNotEmpty(),
            "authUser" to printer.authUser,
            // Screen 06/08 — raw truthful supplies/paper payloads (values may be -1 =
            // NOT REPORTED per RFC 3805 mapping; the UI renders Unknown for those).
            "inkLevelsJson" to printer.inkLevelsJson,
            "trayStatusJson" to printer.trayStatusJson,
            "tonerStatus" to printer.tonerStatus,
            "paperStatus" to printer.paperStatus,
            "serialHint" to printer.serialHint,
            "macHint" to printer.macHint,
            "hostName" to printer.hostName,
            "notes" to printer.notes,
            "lastStatusDetails" to printer.lastStatusDetails,
            "classification" to printer.endpointClassification,
            "endpointHost" to printer.endpointHost,
            "endpointPort" to printer.endpointPort,
            "endpointPath" to printer.endpointPath,
            "endpointReason" to printer.endpointReason,
            "capabilityTruth" to printer.capabilityTruth,
            "diagnosticsJson" to printer.diagnosticsJson,
            "capabilitiesJson" to printer.capabilitiesJson,
            "compatibilityNotes" to printer.compatibilityNotes,
            "evidence" to printer.compatibilityNotes
                .split('|')
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .take(20),
            "detectedProtocols" to buildList {
                if (printer.ippSupported) add("IPP")
                if (printer.rawSupported) add("RAW/JetDirect")
                if (printer.lpdSupported) add("LPD")
                if (printer.snmpSupported) add("SNMP")
                if (printer.webSupported) add("HTTP Printer UI")
            },
            "hasConsumables" to (printer.tonerStatus.isNotBlank() || printer.inkLevelsJson.isNotBlank()),
            "hasTrayData" to printer.trayStatusJson.isNotBlank(),
            "hasLiveStatus" to printer.lastStatusDetails.isNotBlank(),
            "catalogMatchType" to matchType,
            // Do not turn the match category into a fabricated percentage. The
            // stored score is the only score this snapshot actually carries.
            "catalogMatchConfidence" to (printer.compatibilityScore.coerceIn(0, 100) / 100.0),
            "catalogDisplayLabel" to visualLabel,
            "visualRepresentative" to (matchType != "exact_model"),
            "catalogSource" to printer.catalogSource
        )
    }

    fun jobFullSummary(job: PrintJob): Map<String, Any?> {
        val totalPages = job.pageCount.takeIf { it > 0 } ?: 1
        // null = progress NOT reported. 100 is only claimed for a completion the printer
        // confirmed (same two facts PrinterRepository uses for lastSuccessAt); an estimate or
        // an app-side "completed" with no reported percent must not look like 100% / all pages.
        val percent = JobProgress.percent(
            progressPercent = job.progressPercent,
            status = job.status,
            lifecycleState = job.lifecycleState,
            truthfulEstimate = job.truthfulEstimate,
            statusSource = job.statusSource
        )
        val pagesPrinted = percent?.let { ((totalPages * it) / 100.0).toInt().coerceIn(0, totalPages) }
        val normalizedStatus = normalizeJobStatus(job.lifecycleState.ifBlank { job.status })
        val canCancel = normalizedStatus in setOf("queued", "submitted", "processing", "printing")
        return mapOf(
            "id" to job.id,
            "traceId" to job.traceId,
            // 50.45: the key the job was journaled under. The failure block hands it to getRecoveryPlan, so the
            // plan it opens is this job's own; empty means the row recorded none and the surface is not offered.
            "submissionKey" to job.submissionKey,
            "documentName" to job.documentName,
            "fileType" to job.fileType,
            "printerName" to job.printerName,
            "status" to normalizedStatus,
            "protocol" to job.protocolUsed,
            // 34.1: the transport that carried it, null when not recorded. The UX layer needs this to show what
            // actually carried a USB or Bluetooth job instead of a protocol name that was never used.
            "transport" to job.transport,
            "createdAtText" to formatJobTimestamp(job.createdAt),
            // The printer this job was submitted to, as the row holds it (null when none was recorded). Dart
            // matches a job to a printer by this id and never by printerName, which two printers can share.
            "printerId" to job.printerId,
            // Epoch ms of job.createdAt, so "newest" does not depend on list order or on createdAtText.
            "createdAtMs" to job.createdAt,
            "pagesPrinted" to pagesPrinted,
            "totalPages" to totalPages,
            "progress" to percent?.let { it / 100.0 },
            "progressReported" to (percent != null),
            // A failed job's message is the transport's own words - on the IPP path a diagnostic dump
            // ("IPP Print-Job failed: ... [class=..., http=..., ipp=...]"). The screen translates
            // failureReason through its own table and falls back to the raw text, but it returns a
            // non-empty explanation BEFORE reaching that table, so handing the same string over here
            // made the table unreachable for exactly the rows that need it. A failed row therefore
            // carries no explanation; every other row keeps its status line.
            "explanation" to if (normalizedStatus == "failed") "" else job.message,
            // 50.13.a: the keyed form of the same line. The names are new and attach to `explanation`; failureKey
            // on the undo hold is a different concept (the recovery plan's key) and was not reused.
            "explanationKey" to job.explanationKey,
            "explanationParams" to job.explanationParams,
            // The keyed form of the job's own message, carried unconditionally because it is a fact about the row
            // rather than a render decision: a failed row hands its message over as failureReason and the key
            // travels beside it, so the screen can word the line instead of showing the host's English.
            "messageKey" to job.messageKey,
            "messageParams" to job.messageParams,
            "failureReason" to if (normalizedStatus == "failed") job.message else "",
            "canRetry" to (normalizedStatus == "failed"),
            "canCancel" to canCancel,
            // 34.1: whether anything can report this job's state after it left the app. Dart decides when a
            // cancel is real from the stage; this is the protocol-and-transport fact it must not copy.
            "protocolReportsJobState" to protocolReportsJobState(job.protocolUsed, job.transport),
            "truthfulEstimate" to job.truthfulEstimate,
            // The document check this job's file went through, or null when none ran. The row words it; an
            // empty value is the absence of a statement, never a confirmation.
            "documentCheck" to job.documentCheck,
            "statusSource" to job.statusSource,
            // Where the job came from, as the row recorded it: "print_service" for a job another app's print
            // dialog spooled, "app" for one this app started, empty when the row recorded none. The queue draws
            // its origin line for the first of those only, so an empty value is handed over as it is.
            "origin" to job.origin
        )
    }

    private fun formatJobTimestamp(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        // The platform type is nullable in practice: a span the framework cannot resolve comes back as null
        // (Robolectric's shadow returns null for this overload). A row with no readable time reads as empty,
        // which the screen already handles - throwing here would take the whole job row down with it.
        return android.text.format.DateUtils
            .getRelativeTimeSpanString(epochMs, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS)
            ?.toString()
            .orEmpty()
    }

    fun printerCapabilities(printer: PrinterDevice): Map<String, Any?> {
        val attributes = CapabilityConfidence.buildAttributes(CapabilityInputs.from(printer))
        return mapOf(
            "printerId" to printer.id,
            "capabilityTruth" to printer.capabilityTruth,
            "supportedPaperSources" to printer.supportedPaperSources,
            "supportedPaperSizes" to printer.supportedPaperSizes,
            "supportedQualities" to printer.supportedQualities,
            "supportedColorModes" to printer.supportedColorModes,
            "supportedDuplexModes" to printer.supportedDuplexModes,
            "supportedMediaTypes" to printer.supportedMediaTypes,
            "supportedResolutions" to printer.supportedResolutions,
            "capabilitiesJson" to printer.capabilitiesJson,
            // Spec §6 additions: per-attribute confidence derived from stored evidence.
            "attributes" to attributes.map { attribute ->
                mapOf(
                    "key" to attribute.key,
                    "label" to attribute.label,
                    "value" to attribute.value,
                    "state" to attribute.state.name,
                    "source" to attribute.source,
                    "lastVerifiedAt" to attribute.lastVerifiedAt,
                    "confidence" to attribute.confidence.name
                )
            },
            "confidenceSummary" to CapabilityConfidence.confidenceSummary(attributes)
        )
    }

    fun normalizeJobStatus(raw: String): String {
        return when (raw.trim().uppercase(Locale.US)) {
            JobStatus.QUEUED.name -> "queued"
            JobStatus.SUBMITTED.name -> "submitted"
            JobStatus.SPOOLING.name -> "processing"
            JobStatus.PRINTING.name -> "printing"
            JobStatus.COMPLETED.name, JobStatus.SUCCESS.name -> "completed"
            JobStatus.FAILED.name -> "failed"
            JobStatus.CANCELED.name -> "cancelled"
            JobStatus.PENDING.name, JobStatus.UNKNOWN.name -> "unknown"
            else -> "unknown"
        }
    }

    /**
     * A2: what the last sweep covered, for the Dart discovery state. Mapped straight off the engine's
     * answer and the sweep's own report; nothing here is re-derived from strings.
     *
     * Null means no sweep has run this session, which is different from a sweep that found nothing.
     * "none" means the sweep did not run and [reason] says which way; "partial" means the range was one
     * /24 of a larger network, so an empty result is not "no printers on your network".
     */
    fun sweepCoveragePayload(sweep: LanSweep?): Map<String, Any?>? {
        if (sweep == null) return null
        if (sweep.refused) {
            val reason = sweepRefusalReason(sweep)
            return mapOf(
                "kind" to "none",
                "reason" to reason,
                // The consumer switches on this and never needs our code table: two copies of the
                // same knowledge in two languages is the drift this replaces.
                "reasonFamily" to coverageReasonFamily(reason)
            )
        }
        val coverage = sweep.coverage ?: return mapOf(
            "kind" to "none",
            "reason" to "unknown",
            "reasonFamily" to coverageReasonFamily("unknown")
        )
        // Every range this sweep covered. One is the ordinary case; more than one is a phone on more
        // than one network, and a screen that names only the first would be wrong about where the app
        // looked. The joined string is what an older reader shows, and it is true: those are the
        // ranges that were searched, in the order the engine listed them.
        val coverages = sweep.coverages.ifEmpty { listOfNotNull(sweep.coverage) }
        val sweptText = if (coverages.size > 1) {
            coverages.joinToString(" · ") { "${it.prefix}.${it.startHost}-${it.endHost}" }
        } else {
            "${coverage.prefix}.${coverage.startHost}-${coverage.endHost}"
        }
        val payload = linkedMapOf<String, Any?>(
            // Partial means the sweep did not cover the network it set out to cover: a narrowed
            // interface, or (through the separate `truncated` key) a deadline that cut it short.
            // Two networks swept completely are two full sweeps, not one partial one - the count is
            // carried by `ranges`, not by this word.
            "kind" to if (coverages.any { it.narrowed }) "partial" else "full",
            // The range actually swept: .0 and .255 are never probed, so a /24 CIDR string would claim
            // two addresses that were not attempted. With several ranges, all of them, joined.
            "sweptPrefix" to sweptText,
            // Addresses actually probed. A sweep the deadline cut short probed fewer than its range.
            "sweptHosts" to if (sweep.truncated && sweep.hostsInRange > 0) {
                (sweep.hostsInRange - sweep.hostsNotReached).coerceAtLeast(0)
            } else {
                coverage.endHost - coverage.startHost + 1
            },
            // Orthogonal to kind: a truncated sweep is a partial result by another route.
            "truncated" to sweep.truncated,
            "source" to coverage.source,
            // One entry per range, so a screen can name each network separately instead of reading a
            // joined string. Empty never happens here: `coverage` is one of them.
            "ranges" to coverages.map { c ->
                linkedMapOf<String, Any?>(
                    "sweptPrefix" to "${c.prefix}.${c.startHost}-${c.endHost}",
                    "source" to c.source,
                    "narrowed" to c.narrowed,
                    "interfaceName" to c.interfaceName,
                    "interfaceNetwork" to c.interfaceNetwork,
                    // What kind of network this range came from. The screen says "the VPN" or "the
                    // hotspot" from this, never from an interface name.
                    "transport" to c.transport
                )
            }
        )
        if (coverage.narrowed) {
            // The engine's own words: the interface's network, address and mask together. Kotlin
            // computes nothing here.
            if (coverage.interfaceNetwork.isNotBlank()) {
                payload["networkPrefix"] = coverage.interfaceNetwork
            }
            payload["networkPrefixLength"] = coverage.interfacePrefixLength
        }
        return payload
    }

    /**
     * "unavailable" is the group where nothing could be tried (the user did nothing wrong); "refused"
     * is the group where a range was supplied and rejected, usually a stored value that needs fixing.
     * An unrecognised code is "unavailable", never blank.
     */
    fun coverageReasonFamily(reason: String): String = when (reason) {
        "prefixNotPrivate", "rangeInverted", "rangeTooLarge", "hostOutOfRange", "unknownNetworkKind",
        "networkNeedsConfirmation", "noticeNotAcknowledged", "noSession", "mobileData" -> "refused"
        else -> "unavailable"
    }

    private fun sweepRefusalReason(sweep: LanSweep): String {
        val code = sweep.refusalDetail.ifBlank { sweep.refusalCode }
        return when (code) {
            "noActiveInterfaceNamed" -> "noActiveInterfaceNamed"
            "activeInterfaceHasNoSweepableAddress" -> "activeInterfaceHasNoSweepableAddress"
            // A network that hands out only IPv6. Its own token, so the screen can say that rather
            // than "no interface", which is a device problem the person cannot fix.
            "activeInterfaceIsIpv6Only" -> "activeInterfaceIsIpv6Only"
            // Mobile data: the phone is on the carrier's network, so there is no LAN to sweep. Its
            // own code, because "no interface" reads as a device problem.
            "MOBILE_DATA", "mobileData" -> "mobileData"
            "engineUnavailable", "ENGINE_UNAVAILABLE" -> "engineUnavailable"
            "subnetChoiceFailed", "SUBNET_CHOICE_FAILED" -> "subnetChoiceFailed"
            "NETWORK_NEEDS_CONFIRMATION" -> "networkNeedsConfirmation"
            "NOTICE_NOT_ACKNOWLEDGED" -> "noticeNotAcknowledged"
            "PREFIX_NOT_PRIVATE" -> "prefixNotPrivate"
            "RANGE_INVERTED" -> "rangeInverted"
            "RANGE_TOO_LARGE" -> "rangeTooLarge"
            "UNKNOWN_NETWORK_KIND" -> "unknownNetworkKind"
            "HOST_OUT_OF_RANGE" -> "hostOutOfRange"
            "NO_SESSION" -> "noSession"
            else -> "unknown"
        }
    }

    fun settingsSnapshot(
        settings: AppSettings,
        webService: Map<String, Any?>? = null
    ): Map<String, Any?> {
        val base = settingsSnapshotBase(settings)
        return if (webService == null) base else base + mapOf("webService" to webService)
    }

    private fun settingsSnapshotBase(settings: AppSettings): Map<String, Any?> = mapOf(
        "darkMode" to settings.darkMode,
        "themeMode" to settings.themeMode,
        "defaultSubnet" to settings.defaultSubnet,
        "scanStart" to settings.scanStart,
        "scanEnd" to settings.scanEnd,
        "timeoutMs" to settings.timeoutMs,
        "jobRetentionDays" to settings.jobRetentionDays,
        "lanDiscoveryEnabled" to settings.lanDiscoveryEnabled,
        "mdnsEnabled" to settings.mdnsEnabled,
        "wifiDirectEnabled" to settings.wifiDirectEnabled,
        "bluetoothDiscoveryEnabled" to settings.bluetoothDiscoveryEnabled,
        "nfcDiscoveryEnabled" to settings.nfcDiscoveryEnabled,
        "usbDiscoveryEnabled" to settings.usbDiscoveryEnabled,
        "snmpEnabled" to settings.snmpEnabled,
        "snmpCommunity" to settings.snmpCommunity,
        "vendorFallbackEnabled" to settings.vendorFallbackEnabled,
        "advancedWebFingerprint" to settings.advancedWebFingerprint,
        "suggestionsEnabled" to settings.suggestionsEnabled,
        "useLastSettings" to settings.useLastSettings,
        "saveRecentFiles" to settings.saveRecentFiles,
        "preferredVendorFilter" to settings.preferredVendorFilter,
        "securityLockEnabled" to settings.securityLockEnabled,
        "privacyLogEnabled" to settings.privacyLogEnabled,
        "foregroundFriendlyTasks" to settings.foregroundFriendlyTasks,
        "previewBeforePrint" to settings.previewBeforePrint,
        "localWebServiceEnabled" to settings.localWebServiceEnabled,
        "localWebServicePort" to settings.localWebServicePort,
        "localWebServicePairingRequired" to settings.localWebServicePairingRequired,
        "ippAllowSelfSignedTls" to settings.ippAllowSelfSignedTls,
        "ippJobPollingEnabled" to settings.ippJobPollingEnabled,
        "eventNotificationsEnabled" to settings.eventNotificationsEnabled,
        "aiEnabled" to settings.aiEnabled,
        "aiProviderId" to settings.aiProviderId,
        "aiTimeoutMs" to settings.aiTimeoutMs,
        "aiRetryCount" to settings.aiRetryCount,
        "aiAllowRawDocumentContent" to settings.aiAllowRawDocumentContent,
        "pdfPresetName" to settings.pdfPresetName,
        "imagePresetName" to settings.imagePresetName,
        "textPresetName" to settings.textPresetName,
        "recentFilesJson" to settings.recentFilesJson,
        "recentSettingsJson" to settings.recentSettingsJson,
        "lastPrinterId" to settings.lastPrinterId,
        "lastProtocol" to settings.lastProtocol,
        "lastPaperSource" to settings.lastPaperSource,
        "quickTextTemplate" to settings.quickTextTemplate,
        "costCurrency" to settings.costCurrency,
        "paperCostPerSheet" to settings.paperCostPerSheet,
        "pageCost" to settings.pageCost,
        "colorSurchargePerPage" to settings.colorSurchargePerPage,
        "tonerCostPerPercent" to settings.tonerCostPerPercent,
        // 18.1: the switch the user set, or null when they never chose, and the per-type prices.
        "costEstimationEnabled" to settings.costEstimationEnabled,
        "paperCostByType" to settings.paperCostByType,
        "lastJobPrinterId" to settings.lastJobPrinterId,
        "lastJobProtocol" to settings.lastJobProtocol,
        "lastJobType" to settings.lastJobType,
        "lastJobDocumentName" to settings.lastJobDocumentName,
        "lastJobFilePath" to settings.lastJobFilePath,
    )

    private fun resolveVisualKey(printer: PrinterDevice): String {
        val explicit = printer.deviceImageHint.trim()
        if (explicit.isNotBlank()) return explicit
        val text = listOf(
            printer.catalogModelName,
            printer.modelHint,
            printer.brandHint,
            printer.vendorProfile,
            printer.deviceKind
        ).joinToString(" ").lowercase(Locale.US)
        return when {
            "laser" in text || "laserjet" in text -> "laser-office"
            "ecotank" in text || "ink" in text || "officejet" in text -> "inktank"
            "pixma" in text || "photo" in text -> "photo-pixma"
            "mfp" in text || "multifunction" in text || "imagerunner" in text -> "mfp-enterprise"
            "label" in text || "zebra" in text || "thermal" in text -> "label-thermal"
            "brother" in text -> "cube-office"
            else -> "generic"
        }
    }

    private fun buildVisualLabel(printer: PrinterDevice): String {
        return printer.catalogModelName.ifBlank {
            val vendor = printer.vendorProfile.ifBlank { printer.brandHint }.ifBlank { "Generic" }
            val kind = printer.deviceKind.ifBlank { "Printer" }
            "$vendor $kind"
        }
    }

    // ---- M2 (Bridge Contract V2): recommendedAction / statusHint ----
    // Derived ONLY from stored truth data (no synthesis): truth enums
    // (onlineTruth/reachabilityTruth/consumablesTruth/trayTruth/errorTruth/
    // capabilityTruth), inkLevelsJson sentinels, trayStatusJson entries,
    // lastSeen staleness and responseTimeMs — the same inputs the web backend's
    // smartRecommendation logic is built on. Threshold mirrors
    // PrinterRepository.buildSmartRecommendation (responseTimeMs > 1200).
    private fun buildRecommendedAction(printer: PrinterDevice): String {
        val online = printer.onlineTruth.uppercase(Locale.US)
        if (online == "OFFLINE") {
            return "Printer is offline. Check power, network cable/Wi-Fi, then refresh the printer."
        }
        val consumable = printer.consumablesTruth.uppercase(Locale.US)
        if (consumable == "EMPTY") {
            return "A consumable is reported empty. Replace it before submitting print jobs."
        }
        if (consumable == "LOW") {
            return "A consumable is reported low. Prepare a replacement soon."
        }
        val tray = printer.trayTruth.uppercase(Locale.US)
        if (tray == "EMPTY") {
            return "A paper tray is empty. Reload paper before printing."
        }
        if (tray == "JAMMED") {
            return "Paper jam reported. Clear the jammed paper, then refresh the printer."
        }
        if (tray == "OPEN") {
            return "A tray/cover is reported open. Close it before printing."
        }
        val error = printer.errorTruth.uppercase(Locale.US)
        if (error == "ERROR") {
            return "The printer reported an error state. Check the printer panel or run diagnostics."
        }
        if (trayStatusEntries(printer).any { it.second == "EMPTY" || it.second == "JAMMED" || it.second == "OPEN" }) {
            return "Tray telemetry needs attention. Check the affected tray before printing."
        }
        if (reportedInkChannels(printer).any { it.second == "EMPTY" }) {
            return "A reported ink/toner channel is at 0%. Replace the cartridge."
        }
        if (reportedInkChannels(printer).any { it.second == "LOW" }) {
            return "A reported ink/toner channel is low. Prepare a replacement."
        }
        // Protocol guidance uses the exact truth inputs of buildSmartRecommendation.
        if (printer.capabilityTruth.equals("UNKNOWN", true) ||
            printer.capabilityTruth.equals("NOT_REPORTED", true)
        ) {
            return "Run capability verification before printing."
        }
        if (printer.ippSupported && printer.responseTimeMs > 1200 && printer.rawSupported) {
            return "Prefer RAW when IPP on port 631 is slow."
        }
        return ""
    }

    private fun buildStatusHint(printer: PrinterDevice): String {
        val online = printer.onlineTruth.uppercase(Locale.US)
        val ageMs = System.currentTimeMillis() - printer.lastSeen
        val staleness = when {
            printer.lastSeen <= 0L -> ""
            ageMs > 30 * 60 * 1000L -> " Last seen over 30 minutes ago."
            ageMs > 5 * 60 * 1000L -> " Last seen a while ago."
            else -> ""
        }
        val consumable = printer.consumablesTruth.uppercase(Locale.US)
        val consumableHint = when (consumable) {
            "OK" -> " Supplies OK."
            "LOW" -> " Supplies low."
            "EMPTY" -> " Supplies empty."
            "NOT_REPORTED", "UNSUPPORTED", "UNKNOWN" -> ""
            else -> ""
        }
        val latency = if (printer.responseTimeMs > 0) " Response ${printer.responseTimeMs} ms." else ""
        return when {
            online == "OFFLINE" -> "Offline.$staleness"
            online == "BUSY" -> "Busy — a task may be active.$latency"
            online == "DEGRADED" -> "Reachable but degraded.$latency"
            online == "ONLINE" -> "Online and reachable.$latency$consumableHint"
            online == "NOT_REPORTED" || online == "UNSUPPORTED" ->
                "Status not reported yet.$staleness"
            // Nothing has probed this printer yet, so say that. "No confirmed
            // connection" is a reachability verdict, and a verdict needs a
            // probe that failed; the list used to state it before any probe
            // ran, while the details screen showed the same printer Online.
            printer.lastSeen <= 0L ->
                "Not checked yet — open the printer to confirm it is reachable."
            else -> "Status unknown — no confirmed connection.$staleness"
        }
    }

    /**
     * Honest ink channels from the legacy v1 inkLevelsJson ({K,C,M,Y}): values in
     * 0..100 are treated as reported (status OK/LOW/EMPTY by threshold); sentinel
     * values (-1 = not reported, -2 = unknown, -3 = unsupported) never produce a
     * level or a LOW/EMPTY claim.
     */
    internal fun reportedInkChannels(printer: PrinterDevice): List<Pair<String, String>> {
        val obj = runCatching { org.json.JSONObject(printer.inkLevelsJson) }.getOrNull()
            ?: return emptyList()
        return listOf("K", "C", "M", "Y").mapNotNull { channel ->
            if (!obj.has(channel)) return@mapNotNull null
            val value = obj.optInt(channel, -1)
            val status = when {
                value in 0..15 -> if (value == 0) "EMPTY" else "LOW"
                value in 16..100 -> "OK"
                value == -2 -> "UNKNOWN"
                value == -3 -> "UNSUPPORTED"
                else -> null // -1 (or any other sentinel) = never reported
            }
            status?.let { channel to it }
        }
    }

    private fun trayStatusEntries(printer: PrinterDevice): List<Pair<String, String>> {
        val arr = runCatching { org.json.JSONArray(printer.trayStatusJson) }.getOrNull()
            ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val name = entry.optString("source").trim()
                val state = entry.optString("state", entry.optString("status", "")).trim().uppercase(Locale.US)
                if (name.isNotBlank() && state.isNotBlank()) add(name to state)
            }
        }
    }
}
