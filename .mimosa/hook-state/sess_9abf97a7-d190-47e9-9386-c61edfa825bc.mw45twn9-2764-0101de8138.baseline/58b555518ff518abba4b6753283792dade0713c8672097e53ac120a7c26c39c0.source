
package com.mtolba.printerhubpro.repo

import android.Manifest
import android.content.Context
import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import com.mtolba.printerhubpro.ai.AiAuditLogger
import com.mtolba.printerhubpro.ai.AiAvailabilityService
import com.mtolba.printerhubpro.ai.AiAvailabilitySnapshot
import com.mtolba.printerhubpro.ai.AiExplainRequest
import com.mtolba.printerhubpro.ai.AiExplainResponse
import com.mtolba.printerhubpro.ai.AiPromptBuilder
import com.mtolba.printerhubpro.ai.AiResponseSanitizer
import com.mtolba.printerhubpro.ai.AiSecureStore
import com.mtolba.printerhubpro.ai.AiService
import com.mtolba.printerhubpro.ai.AiSettingsRepository
import com.mtolba.printerhubpro.ai.DeepSeekAiProvider
import com.mtolba.printerhubpro.ai.newAiTraceId
import com.mtolba.printerhubpro.ai.toAttemptSnapshot
import com.mtolba.printerhubpro.ai.toCapabilitySnapshot
import com.mtolba.printerhubpro.ai.toDiagnosticSnapshot
import com.mtolba.printerhubpro.ai.toIdentitySnapshot
import com.mtolba.printerhubpro.ai.toStatusSnapshot
import com.mtolba.printerhubpro.core.DiagnosticsEngine
import com.mtolba.printerhubpro.core.DiscoveryCoreEngine
import com.mtolba.printerhubpro.core.JobTrackingEngine
import com.mtolba.printerhubpro.core.PrinterKnowledgeCatalog
import com.mtolba.printerhubpro.core.RuntimeCoreOrchestrator
import com.mtolba.printerhubpro.core.web.LocalWebBackendApi
import com.mtolba.printerhubpro.core.web.LocalWebServiceBackend
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.data.SettingsStore
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.JobStatus
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PaperTelemetryState
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterHealthResult
import com.mtolba.printerhubpro.model.PrinterOnlineState
import com.mtolba.printerhubpro.model.PrinterProtocol
import com.mtolba.printerhubpro.model.TrayTelemetryState
import com.mtolba.printerhubpro.model.endpointHostResolved
import com.mtolba.printerhubpro.model.endpointPathResolved
import com.mtolba.printerhubpro.model.endpointPortResolved
import com.mtolba.printerhubpro.model.parseOnlineState
import com.mtolba.printerhubpro.model.parsePaperTelemetryState
import com.mtolba.printerhubpro.model.parseTrayTelemetryState
import com.mtolba.printerhubpro.model.protocolGuessResolved
import com.mtolba.printerhubpro.model.resolvedIppUrl
import com.mtolba.printerhubpro.model.safeColorMode
import com.mtolba.printerhubpro.model.safeDuplexMode
import com.mtolba.printerhubpro.model.safeOrientation
import com.mtolba.printerhubpro.model.safePaperSize
import com.mtolba.printerhubpro.model.safePaperSource
import com.mtolba.printerhubpro.model.safeProtocol
import com.mtolba.printerhubpro.model.safeQuality
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.network.AndroidDiscoveryTools
import com.mtolba.printerhubpro.service.PrintTaskService
import com.mtolba.printerhubpro.network.PrinterNetworkTools
import com.mtolba.printerhubpro.network.readFully
import com.mtolba.printerhubpro.util.PrintDocumentHelper.PreparedPrintFile
import java.io.File
import java.net.ConnectException
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.NoRouteToHostException
import java.net.URI
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

class PrinterRepository(private val context: Context) : LocalWebBackendApi {
    private val db = AppDatabase.get(context)
    private val printerDao = db.printerDao()
    private val jobDao = db.printJobDao()
    private val settingsStore = SettingsStore(context)
    private val knowledgeCatalog = PrinterKnowledgeCatalog.load(context)
    private val discoveryCoreEngine = DiscoveryCoreEngine(knowledgeCatalog)
    private val runtimeCoreOrchestrator = RuntimeCoreOrchestrator()
    private val localWebServiceBackend by lazy { LocalWebServiceBackend(context, this) }
    private val aiSettingsRepository by lazy { AiSettingsRepository(AiSecureStore(context)) }
    private val aiProviders by lazy {
        listOf(DeepSeekAiProvider()).associateBy { it.id }
    }
    private val aiAvailabilityService by lazy {
        AiAvailabilityService(
            aiSettingsRepository = aiSettingsRepository,
            providers = aiProviders
        )
    }
    private val aiService by lazy {
        AiService(
            providers = aiProviders,
            settingsRepository = aiSettingsRepository,
            availabilityService = aiAvailabilityService,
            promptBuilder = AiPromptBuilder(),
            responseSanitizer = AiResponseSanitizer(),
            auditLogger = AiAuditLogger()
        )
    }

    val printers: Flow<List<PrinterDevice>> = printerDao.observeAll()
    val jobs: Flow<List<PrintJob>> = jobDao.observeAll()
    val settings: Flow<AppSettings> = settingsStore.settings
    private val printGuardMutex = Mutex()
    private val activeSubmissionKeys = mutableSetOf<String>()
    private val recentSuccessfulSubmissionAt = linkedMapOf<String, Long>()
    private val duplicateGuardWindowMs = 7000L
    private val maxStoredRecentSubmissionKeys = 200
    private val pipelineLogTag = "PrintPipeline"
    private val nativeIppGuardLock = Any()
    private val activeNativeIppSubmissionKeys = mutableSetOf<String>()
    private val recentNativeIppSuccessAt = linkedMapOf<String, Long>()
    private val nativeIppDuplicateWindowMs = 7000L
    private val printJobInvocationCountByTrace = linkedMapOf<String, Int>()

    init {
        runCatching {
            val initialSettings = runBlocking { settingsStore.settings.first() }
            if (initialSettings.localWebServiceEnabled) {
                startLocalWebService(
                    port = initialSettings.localWebServicePort,
                    requirePairing = initialSettings.localWebServicePairingRequired
                )
            }
        }
    }

    private data class IppEndpointConfig(
        val host: String,
        val resolvedIp: String,
        val port: Int,
        val path: String,
        val serviceType: String,
        val protocolHint: String
    )

    private data class IppEndpointCandidate(
        val host: String,
        val source: String
    )

    private data class IppEndpointPlan(
        val discoveredHost: String,
        val discoveredResolvedIp: String,
        val port: Int,
        val path: String,
        val serviceType: String,
        val protocolHint: String,
        val candidates: List<IppEndpointCandidate>,
        val hostnameResolutionFailed: Boolean,
        val hostnameResolutionError: String,
        val hostnameResolvedIp: String
    )

    private data class CopiesSupportInfo(
        val reported: Boolean,
        val supportsRequestedCopies: Boolean,
        val maxSupportedCopies: Int?,
        val rawValues: List<String>
    )

    private fun hasBluetoothPermissions(): Boolean {
        val hasConnect = ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        val hasScan = if (Build.VERSION.SDK_INT >= 31) ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED else true
        return hasConnect && hasScan
    }

    private fun hasUsbPermission(printer: PrinterDevice): Boolean {
        val target = extractUsbTarget(printer) ?: return false
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        val device = manager.deviceList.values.firstOrNull {
            (target.deviceId != null && it.deviceId == target.deviceId) ||
                (it.vendorId == target.vendorId && it.productId == target.productId)
        } ?: return false
        return manager.hasPermission(device)
    }

    suspend fun buildPrinterCardText(printer: PrinterDevice, allJobs: List<PrintJob> = emptyList()): String {
        val successCount = allJobs.count { it.status == JobStatus.SUCCESS.name }
        val failCount = allJobs.count { it.status == JobStatus.FAILED.name }
        return buildString {
            appendLine("TolbaPrint")
            appendLine("Ã˜ÂªÃ™â€¦ Ã˜Â§Ã™â€žÃ˜ÂªÃ˜Â·Ã™Ë†Ã™Å Ã˜Â± Ã˜Â¨Ã™Ë†Ã˜Â§Ã˜Â³Ã˜Â·Ã˜Â© : Abdul-Rahman Tolba Mohamed")
            appendLine("Printer: ${printer.customName.ifBlank { printer.name }}")
            appendLine("IP: ${printer.ip}")
            appendLine("Status: ${printer.status}")
            appendLine("Connection: ${printer.connectionType}")
            appendLine("Discovery Channels: ${printer.discoveryChannels}")
            appendLine("Endpoint: ${printer.connectionAddress.ifBlank { "-" }}")
            appendLine("Type: ${printer.deviceKind}")
            appendLine("Brand/Model: ${listOf(printer.brandHint, printer.modelHint).filter { it.isNotBlank() }.joinToString(" / ").ifBlank { "-" }}")
            appendLine("Host: ${printer.hostName.ifBlank { printer.mdnsName.ifBlank { "-" } }}")
            appendLine("Ports: ${printer.lastOpenPorts.ifBlank { "-" }}")
            appendLine("Endpoint Host/IP: ${printer.endpointHostResolved().ifBlank { "-" }}")
            appendLine("Endpoint Service: ${printer.endpointServiceType.ifBlank { "-" }}")
            appendLine("Endpoint Port: ${printer.endpointPortResolved().takeIf { it > 0 } ?: "-"}")
            appendLine("Endpoint Path: ${printer.endpointPathResolved().ifBlank { "-" }}")
            appendLine("Endpoint Protocol Guess: ${printer.protocolGuessResolved()}")
            appendLine("Endpoint Reachability: ${printer.endpointReachability.ifBlank { "-" }}")
            appendLine("Endpoint Classification: ${printer.endpointClassification.ifBlank { "-" }}")
            appendLine("Endpoint Reason: ${printer.endpointReason.ifBlank { "-" }}")
            appendLine("Truth Reachability: ${printer.reachabilityTruth}")
            appendLine("Truth Online: ${printer.onlineTruth}")
            appendLine("Truth Consumables: ${printer.consumablesTruth}")
            appendLine("Truth Tray: ${printer.trayTruth}")
            appendLine("Truth Paper: ${printer.paperTruth}")
            appendLine("Truth Error: ${printer.errorTruth}")
            appendLine("Truth Capabilities: ${printer.capabilityTruth}")
            appendLine("Capabilities: ${printer.capabilitiesJson.ifBlank { "-" }}")
            appendLine("Media: ${printer.supportedMediaTypes}")
            appendLine("Resolution: ${printer.supportedResolutions}")
            appendLine("Toner: ${printer.tonerStatus}")
            appendLine("Paper: ${printer.paperStatus}")
            appendLine("Ink: ${printer.inkLevelsJson}")
            appendLine("Trays: ${printer.trayStatusJson}")
            appendLine("Recommendation: ${printer.smartRecommendation.ifBlank { "-" }}")
            appendLine("Jobs: success=$successCount failed=$failCount total=${allJobs.size}")
        }
    }

    suspend fun savePrinter(printer: PrinterDevice) {
        val currentByIp = printerDao.getByIp(printer.ip)
        val mergedEndpointHost = printer.endpointHost.ifBlank { currentByIp?.endpointHost.orEmpty() }
            .ifBlank { printer.hostName.ifBlank { currentByIp?.hostName.orEmpty() } }
            .trim()
            .trimEnd('.')
        val mergedEndpointPath = printer.endpointPath.ifBlank { currentByIp?.endpointPath.orEmpty() }
        val mergedEndpointServiceType = listOf(currentByIp?.endpointServiceType.orEmpty(), printer.endpointServiceType)
            .flatMap { it.split('|') }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" | ")
        val mergedEndpointProtocolGuess = printer.endpointProtocolGuess.ifBlank { currentByIp?.endpointProtocolGuess.orEmpty() }
            .ifBlank {
                when {
                    printer.ippSupported || currentByIp?.ippSupported == true -> "IPP"
                    printer.rawSupported || currentByIp?.rawSupported == true -> "RAW"
                    printer.lpdSupported || currentByIp?.lpdSupported == true -> "LPD"
                    else -> "UNKNOWN"
                }
            }
        val mergedEndpointPort = when {
            printer.endpointPort > 0 -> printer.endpointPort
            currentByIp?.endpointPort ?: 0 > 0 -> currentByIp?.endpointPort ?: 0
            mergedEndpointProtocolGuess.equals("IPP", true) || mergedEndpointProtocolGuess.equals("IPPS", true) -> {
                when {
                    printer.ippPort > 0 -> printer.ippPort
                    currentByIp?.ippPort ?: 0 > 0 -> currentByIp?.ippPort ?: 0
                    else -> 631
                }
            }
            mergedEndpointProtocolGuess.equals("RAW", true) -> 9100
            mergedEndpointProtocolGuess.equals("LPD", true) -> 515
            else -> 0
        }
        val mergedEndpointReachability = printer.endpointReachability.ifBlank { currentByIp?.endpointReachability.orEmpty() }
            .ifBlank { if (printer.lastPingOk || currentByIp?.lastPingOk == true) "Reachable" else "Unknown" }
        val mergedEndpointClassification = printer.endpointClassification.ifBlank { currentByIp?.endpointClassification.orEmpty() }
            .ifBlank {
                if (mergedEndpointProtocolGuess.equals("IPP", true) || mergedEndpointProtocolGuess.equals("IPPS", true)) {
                    if (mergedEndpointPort == 631 && isStandardIppPath(mergedEndpointPath)) "StandardIPP" else "CustomIPP"
                } else if (mergedEndpointPort > 0 || mergedEndpointServiceType.isNotBlank()) {
                    "ReachableButUnconfirmed"
                } else {
                    "Unsupported"
                }
            }
        val mergedEndpointReason = printer.endpointReason.ifBlank { currentByIp?.endpointReason.orEmpty() }
            .ifBlank {
                if (mergedEndpointPort > 0 || mergedEndpointServiceType.isNotBlank()) {
                    "Endpoint hint preserved from discovery."
                } else {
                    "No endpoint hint reported."
                }
            }
        val mergedEndpointTxt = listOf(currentByIp?.endpointTxtRecords.orEmpty(), printer.endpointTxtRecords)
            .flatMap { it.split('\n') }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString("\n")

        val endpointAware = printer.copy(
            endpointHost = mergedEndpointHost,
            endpointPort = mergedEndpointPort,
            endpointPath = mergedEndpointPath,
            endpointServiceType = mergedEndpointServiceType,
            endpointProtocolGuess = mergedEndpointProtocolGuess,
            endpointReachability = mergedEndpointReachability,
            endpointClassification = mergedEndpointClassification,
            endpointReason = mergedEndpointReason,
            endpointTxtRecords = mergedEndpointTxt,
            ippPort = when {
                mergedEndpointPort > 0 && (mergedEndpointProtocolGuess.equals("IPP", true) || mergedEndpointProtocolGuess.equals("IPPS", true)) -> mergedEndpointPort
                printer.ippPort > 0 -> printer.ippPort
                currentByIp?.ippPort ?: 0 > 0 -> currentByIp?.ippPort ?: 631
                else -> 631
            }
        )
        val resolvedIppUrl = endpointAware.resolvedIppUrl()
        val normalized = endpointAware.copy(
            id = currentByIp?.id ?: printer.id,
            ippUrl = printer.ippUrl.ifBlank { resolvedIppUrl }.ifBlank { currentByIp?.ippUrl.orEmpty() },
            webUrl = printer.webUrl.ifBlank { if (printer.webSupported) "http://${printer.ip}" else currentByIp?.webUrl.orEmpty() },
            customName = printer.customName.ifBlank { currentByIp?.customName.orEmpty() },
            connectionType = printer.connectionType.ifBlank { currentByIp?.connectionType ?: deriveConnectionType(printer) },
            rawSupported = printer.rawSupported || currentByIp?.rawSupported == true || mergedEndpointProtocolGuess.equals("RAW", true),
            ippSupported = printer.ippSupported || currentByIp?.ippSupported == true || mergedEndpointProtocolGuess.equals("IPP", true) || mergedEndpointProtocolGuess.equals("IPPS", true),
            lpdSupported = printer.lpdSupported || currentByIp?.lpdSupported == true || mergedEndpointProtocolGuess.equals("LPD", true),
            status = printer.status.ifBlank { currentByIp?.status ?: deriveStatus(printer.lastPingOk, printer.responseTimeMs, printer.lastOpenPorts) },
            deviceKind = printer.deviceKind.ifBlank { currentByIp?.deviceKind ?: deriveDeviceKind(printer) },
            serviceSummary = printer.serviceSummary.ifBlank { currentByIp?.serviceSummary ?: deriveServiceSummary(printer.lastOpenPorts.split(',').mapNotNull { it.trim().toIntOrNull() }) },
            supportedPaperSources = printer.supportedPaperSources.ifBlank { currentByIp?.supportedPaperSources.orEmpty() },
            supportedPaperSizes = printer.supportedPaperSizes.ifBlank { currentByIp?.supportedPaperSizes.orEmpty() },
            supportedQualities = printer.supportedQualities.ifBlank { currentByIp?.supportedQualities.orEmpty() },
            supportedColorModes = printer.supportedColorModes.ifBlank { currentByIp?.supportedColorModes.orEmpty() },
            supportedDuplexModes = printer.supportedDuplexModes.ifBlank { currentByIp?.supportedDuplexModes.orEmpty() },
            supportedResolutions = printer.supportedResolutions.ifBlank { currentByIp?.supportedResolutions.orEmpty() },
            supportedMediaTypes = printer.supportedMediaTypes.ifBlank { currentByIp?.supportedMediaTypes.orEmpty() },
            vendorProfile = printer.vendorProfile.ifBlank { currentByIp?.vendorProfile ?: deriveVendorProfile(printer) },
            modelProfileKey = printer.modelProfileKey.ifBlank { currentByIp?.modelProfileKey.orEmpty() },
            deviceImageHint = printer.deviceImageHint.ifBlank { currentByIp?.deviceImageHint.orEmpty() },
            discoveryChannels = printer.discoveryChannels.ifBlank { currentByIp?.discoveryChannels ?: "LAN" },
            connectionAddress = printer.connectionAddress.ifBlank {
                currentByIp?.connectionAddress.orEmpty().ifBlank {
                    if (mergedEndpointHost.isNotBlank() && mergedEndpointPort > 0) {
                        "$mergedEndpointHost:$mergedEndpointPort${mergedEndpointPath.ifBlank { "" }}"
                    } else {
                        ""
                    }
                }
            },
            compatibilityNotes = printer.compatibilityNotes.ifBlank { currentByIp?.compatibilityNotes ?: buildCompatibilityNotes(printer) },
            smartRecommendation = printer.smartRecommendation.ifBlank { currentByIp?.smartRecommendation ?: buildSmartRecommendation(printer) },
            tonerStatus = printer.tonerStatus.ifBlank { currentByIp?.tonerStatus ?: "Unknown" },
            paperStatus = printer.paperStatus.ifBlank { currentByIp?.paperStatus ?: "Unknown" },
            trayStatusJson = printer.trayStatusJson.ifBlank { currentByIp?.trayStatusJson ?: "[]" },
            inkLevelsJson = printer.inkLevelsJson.ifBlank { currentByIp?.inkLevelsJson ?: "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}" },
            reachabilityTruth = printer.reachabilityTruth.ifBlank { currentByIp?.reachabilityTruth ?: mergedEndpointReachability.uppercase(Locale.US) },
            onlineTruth = printer.onlineTruth.ifBlank { currentByIp?.onlineTruth ?: printer.status.ifBlank { "UNKNOWN" } },
            consumablesTruth = printer.consumablesTruth.ifBlank { currentByIp?.consumablesTruth ?: "NOT_REPORTED" },
            trayTruth = printer.trayTruth.ifBlank { currentByIp?.trayTruth ?: "NOT_REPORTED" },
            paperTruth = printer.paperTruth.ifBlank { currentByIp?.paperTruth ?: "NOT_REPORTED" },
            errorTruth = printer.errorTruth.ifBlank { currentByIp?.errorTruth ?: "NOT_REPORTED" },
            capabilityTruth = printer.capabilityTruth.ifBlank { currentByIp?.capabilityTruth ?: "UNKNOWN" },
            diagnosticsJson = printer.diagnosticsJson.ifBlank { currentByIp?.diagnosticsJson ?: "{}" },
            jobTrackingJson = printer.jobTrackingJson.ifBlank { currentByIp?.jobTrackingJson ?: "{}" },
            tag = printer.tag.ifBlank { currentByIp?.tag.orEmpty() },
            authUser = printer.authUser.ifBlank { currentByIp?.authUser.orEmpty() },
            authPassword = printer.authPassword.ifBlank { currentByIp?.authPassword.orEmpty() },
            authRequired = printer.authRequired || (currentByIp?.authRequired == true),
            sensitiveLocked = printer.sensitiveLocked || (currentByIp?.sensitiveLocked == true),
            lastSeen = System.currentTimeMillis(),
            isFavorite = printer.isFavorite || (currentByIp?.isFavorite == true),
            isDefault = printer.isDefault || (currentByIp?.isDefault == true),
            ignored = printer.ignored || (currentByIp?.ignored == true),
            notes = printer.notes.ifBlank { currentByIp?.notes.orEmpty() },
            category = printer.category.ifBlank { currentByIp?.category ?: "Ã˜Â¹Ã˜Â§Ã™â€¦" },
            lastSuccessAt = maxOf(printer.lastSuccessAt, currentByIp?.lastSuccessAt ?: 0L),
            lastCapabilitiesSync = maxOf(printer.lastCapabilitiesSync, currentByIp?.lastCapabilitiesSync ?: 0L)
        )
        val profiled = PrinterProfileEngine.apply(normalized)
        if (profiled.isDefault) {
            printerDao.clearDefault()
            settingsStore.update { it.copy(lastPrinterId = profiled.id) }
        }
        printerDao.upsert(profiled)
    }

    suspend fun deletePrinter(id: String) {
        printerDao.deleteById(id)
    }

    suspend fun toggleFavorite(id: String) {
        printerDao.toggleFavorite(id)
    }

    suspend fun setDefaultPrinter(id: String) {
        val item = printerDao.getById(id) ?: return
        printerDao.clearDefault()
        printerDao.upsert(item.copy(isDefault = true))
        settingsStore.update { it.copy(lastPrinterId = id) }
    }

    suspend fun scanNow(currentSettings: AppSettings): List<PrinterDevice> {
        android.util.Log.d(
            "PrinterRepository",
            "Scan started with settings: LAN=${currentSettings.lanDiscoveryEnabled}, mDNS=${currentSettings.mdnsEnabled}, WiFiDirect=${currentSettings.wifiDirectEnabled}"
        )
        val traceId = nextSubmissionId("DISCOVERY")
        DiagnosticsEngine.log(
            traceId,
            "discovery",
            "scanNow started",
            mapOf(
                "lanEnabled" to currentSettings.lanDiscoveryEnabled.toString(),
                "mdnsEnabled" to currentSettings.mdnsEnabled.toString(),
                "wifiDirectEnabled" to currentSettings.wifiDirectEnabled.toString(),
                "bluetoothEnabled" to currentSettings.bluetoothDiscoveryEnabled.toString(),
                "usbEnabled" to currentSettings.usbDiscoveryEnabled.toString()
            )
        )
        val discovered = AndroidDiscoveryTools.discoverAll(context, currentSettings)
        val hardened = discoveryCoreEngine.harden(discovered)
        return hardened.map { item ->
            runCatching { PrinterProfileEngine.apply(item) }.getOrElse { error ->
                DiagnosticsEngine.log(
                    traceId,
                    "discovery",
                    "profile application failed",
                    mapOf("printer" to item.name, "error" to (error.message ?: "unknown"))
                )
                item.copy(
                    healthSummary = "Profiling failed: ${error.message}",
                    lastStatusDetails = listOf(
                        item.lastStatusDetails,
                        "Core discovery fallback preserved candidate for truthful diagnostics."
                    ).filter { it.isNotBlank() }.joinToString("\n")
                )
            }
        }
    }

    suspend fun saveDiscoveredPrinter(printer: PrinterDevice) {
        val existing = printerDao.getByIp(printer.ip)
        savePrinter(
            if (existing == null) printer else printer.copy(
                id = existing.id,
                customName = existing.customName,
                notes = existing.notes,
                category = if (existing.category == "Ã˜Â¹Ã˜Â§Ã™â€¦") printer.category else existing.category,
                tag = existing.tag,
                isFavorite = existing.isFavorite,
                isDefault = existing.isDefault,
                ignored = existing.ignored,
                presetName = if (existing.presetName != "Custom") existing.presetName else printer.presetName,
                authRequired = existing.authRequired,
                authUser = existing.authUser,
                authPassword = existing.authPassword,
                sensitiveLocked = existing.sensitiveLocked
            )
        )
    }

    suspend fun testPrinter(printer: PrinterDevice, currentSettings: AppSettings, saveResult: Boolean = true): PrinterHealthResult {
        val traceId = nextSubmissionId("HEALTH")
        DiagnosticsEngine.log(
            traceId,
            "health",
            "testPrinter started",
            mapOf(
                "printerId" to printer.id,
                "ip" to printer.ip,
                "snmpEnabled" to currentSettings.snmpEnabled.toString()
            )
        )

        val health = PrinterNetworkTools.health(
            ip = printer.ip,
            timeoutMs = currentSettings.timeoutMs,
            snmpEnabled = false, // Rust SNMP owns deep status path in Stage 1 core.
            snmpCommunity = currentSettings.snmpCommunity,
            aggressiveWebFingerprint = currentSettings.advancedWebFingerprint
        )

        val coreBundle = runtimeCoreOrchestrator.probeAndMerge(
            printer = printer,
            timeoutMs = currentSettings.timeoutMs.coerceAtLeast(1200),
            snmpEnabled = currentSettings.snmpEnabled,
            snmpCommunity = currentSettings.snmpCommunity,
            traceId = traceId
        )

        val ippDiagnostic = coreBundle.ippResult
        val endpointClassification = ippDiagnostic?.classification
            ?: coreBundle.printer.endpointClassification.ifBlank { "ReachableButUnconfirmed" }
        val endpointReason = ippDiagnostic?.reason
            ?: coreBundle.printer.endpointReason.ifBlank { "No protocol-level endpoint confirmation available." }

        val updated = coreBundle.printer.copy(
            lastSeen = System.currentTimeMillis(),
            lastPingOk = health.pingOk,
            lastOpenPorts = health.openPorts.joinToString(","),
            responseTimeMs = health.responseMs,
            healthSummary = listOf(
                health.summary,
                "Core: ${coreBundle.printer.onlineTruth}/${coreBundle.printer.reachabilityTruth}"
            ).filter { it.isNotBlank() }.joinToString(" | "),
            webUrl = printer.webUrl.ifBlank { health.webUrl },
            brandHint = listOf(coreBundle.printer.brandHint, health.brand).firstOrNull { it.isNotBlank() }.orEmpty(),
            modelHint = listOf(coreBundle.printer.modelHint, health.model).firstOrNull { it.isNotBlank() }.orEmpty(),
            hostName = health.hostName.ifBlank { coreBundle.printer.hostName },
            mdnsName = health.mdnsName.ifBlank { coreBundle.printer.mdnsName },
            locationHint = health.location.ifBlank { coreBundle.printer.locationHint },
            serialHint = health.serial.ifBlank { coreBundle.printer.serialHint },
            macHint = health.mac.ifBlank { coreBundle.printer.macHint },
            webTitle = health.webTitle.ifBlank { coreBundle.printer.webTitle },
            webServer = health.webServer.ifBlank { coreBundle.printer.webServer },
            snmpSupported = coreBundle.snmpResult?.ok == true || coreBundle.printer.snmpSupported,
            ippSupported = coreBundle.printer.ippSupported || ippDiagnostic?.ok == true,
            endpointClassification = endpointClassification,
            endpointReason = endpointReason,
            lastStatusDetails = listOf(
                coreBundle.printer.lastStatusDetails,
                health.detailLines.joinToString("\n"),
                DiagnosticsEngine.asText(traceId)
            ).filter { it.isNotBlank() }.joinToString("\n")
        )

        if (saveResult) savePrinter(PrinterProfileEngine.apply(updated))

        return health.copy(
            summary = updated.healthSummary,
            detailLines = health.detailLines + listOf(
                "Core online truth: ${updated.onlineTruth}",
                "Core reachability truth: ${updated.reachabilityTruth}",
                "Endpoint class: ${updated.endpointClassification}",
                "Endpoint reason: ${updated.endpointReason}"
            )
        )
    }

    suspend fun testIppPrintJob(
        printer: PrinterDevice,
        currentSettings: AppSettings,
        diagnosticPayload: ByteArray = "TolbaPrint IPP diagnostic\n\u000C".toByteArray(Charsets.UTF_8)
    ): RustNetBridge.IppOperationResult {
        val endpoint = resolveIppEndpointConfig(printer)
            ?: return RustNetBridge.IppOperationResult(
                ok = false,
                operation = "Print-Job",
                traceRequestId = "",
                classification = "Unsupported",
                reason = "IPP endpoint is missing for ${printer.customName.ifBlank { printer.name }}",
                scheme = "",
                host = "",
                port = 0,
                path = "",
                endpointUrl = "",
                printerUri = "",
                serviceType = printer.endpointServiceType,
                protocolHint = printer.protocolGuessResolved(),
                httpStatus = 0,
                ippStatusCode = -1,
                ippStatusText = "",
                requestId = 0,
                tcpReachable = false,
                httpPostCount = 0,
                requestHasCopies = false,
                requestHasMediaSource = false,
                requestHasSides = false,
                requestHasPrintColorMode = false,
                requestHasPrintQuality = false,
                requestHasPrintScaling = false,
                requestHasPageRanges = false,
                requestedCopies = 0,
                copiesSupportedReported = false,
                copiesSupportedValues = "",
                attributes = emptyList(),
                jobId = -1,
                error = "Missing endpoint"
            )
        val submissionId = nextSubmissionId("MANUAL_IPP_TEST")
        logPipeline(submissionId, "user action received: manual IPP Print-Job diagnostic")
        val result = sendIppPrintJob(
            printer = printer,
            endpoint = endpoint,
            documentName = "TolbaPrint-Diagnostic",
            mimeType = "text/plain",
            bytes = diagnosticPayload,
            timeoutMs = currentSettings.timeoutMs.coerceAtLeast(5000),
            copies = 1,
            submissionId = submissionId
        )
        val details = buildList {
            add("Manual Print-Job diagnostic: ${if (result.ok) "OK" else "FAILED"}")
            add("Classification: ${result.classification}")
            add("Reason: ${result.reason}")
            add("HTTP status: ${if (result.httpStatus > 0) result.httpStatus else "-"}")
            add(
                "IPP status: ${
                    if (result.ippStatusCode >= 0) {
                        "${result.ippStatusCode} (${result.ippStatusText.ifBlank { "unknown" }})"
                    } else {
                        "-"
                    }
                }"
            )
        }.joinToString("\n")
        savePrinter(
            printer.copy(
                endpointClassification = result.classification,
                endpointReason = result.reason,
                lastStatusDetails = listOf(printer.lastStatusDetails, details).filter { it.isNotBlank() }.joinToString("\n")
            )
        )
        return result
    }

    suspend fun refreshAllPrinters(printers: List<PrinterDevice>, currentSettings: AppSettings): Int {
        printers.forEach { testPrinter(it, currentSettings, saveResult = true) }
        return printers.size
    }

    suspend fun saveSettings(settings: AppSettings) {
        settingsStore.save(settings)
        if (settings.localWebServiceEnabled) {
            startLocalWebService(
                port = settings.localWebServicePort,
                requirePairing = settings.localWebServicePairingRequired
            )
        } else {
            stopLocalWebService()
        }
    }

    fun startLocalWebService(
        port: Int = 18737,
        requirePairing: Boolean = true
    ): LocalWebServiceBackend.RuntimeState {
        val config = LocalWebServiceBackend.Config(
            host = "0.0.0.0",
            port = port.coerceIn(1025, 65535),
            enabled = true,
            requirePairing = requirePairing
        )
        val state = localWebServiceBackend.start(config)
        DiagnosticsEngine.log(
            "WEB_SERVICE",
            "web",
            "local web service start",
            mapOf("running" to state.running.toString(), "port" to state.port.toString(), "pairing" to state.pairingCode)
        )
        return state
    }

    fun stopLocalWebService(): LocalWebServiceBackend.RuntimeState {
        val state = localWebServiceBackend.stop()
        DiagnosticsEngine.log("WEB_SERVICE", "web", "local web service stopped", mapOf("running" to state.running.toString()))
        return state
    }

    fun localWebServiceState(): LocalWebServiceBackend.RuntimeState = localWebServiceBackend.state()

    fun localWebConsoleHintUrl(port: Int = localWebServiceState().port): String {
        val ip = localIpv4Address()
        return if (ip.isBlank()) {
            "http://<phone-ip>:$port"
        } else {
            "http://$ip:$port"
        }
    }

    private fun localIpv4Address(): String {
        return runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            interfaces
                .asSequence()
                .filter { !it.isLoopback && it.isUp }
                .flatMap { it.inetAddresses.toList().asSequence() }
                .mapNotNull { address ->
                    val host = address.hostAddress.orEmpty()
                    if (address.isLoopbackAddress || host.contains(':')) null else host
                }
                .firstOrNull()
        }.getOrNull().orEmpty()
    }

    fun hasAiApiKey(): Boolean = aiSettingsRepository.hasStoredApiKey()

    fun aiMaskedKeyPreview(): String = aiSettingsRepository.maskedKeyPreview()

    fun saveAiApiKey(apiKey: String): Result<Unit> = aiSettingsRepository.saveApiKey(apiKey)

    fun clearAiApiKey(): Result<Unit> = aiSettingsRepository.clearApiKey()

    suspend fun checkAiAvailability(settingsOverride: AppSettings? = null): AiAvailabilitySnapshot {
        val current = settingsOverride ?: settingsStore.settings.first()
        return aiAvailabilityService.evaluate(current, health = null)
    }

    suspend fun runAiHealthCheck(settingsOverride: AppSettings? = null): AiAvailabilitySnapshot {
        val current = settingsOverride ?: settingsStore.settings.first()
        return aiService.checkHealth(current)
    }

    suspend fun aiExplainPrinter(
        printer: PrinterDevice,
        settingsOverride: AppSettings? = null
    ): Result<AiExplainResponse> {
        val current = settingsOverride ?: settingsStore.settings.first()
        val latestJob = jobDao.getAllOnce()
            .filter { it.printerId == printer.id || it.printerIp == printer.ip }
            .maxByOrNull { it.createdAt }
        val traceId = newAiTraceId("AI_PRINTER")
        val request = AiExplainRequest(
            identity = printer.toIdentitySnapshot(),
            capabilities = printer.toCapabilitySnapshot(),
            status = printer.toStatusSnapshot(),
            diagnostics = printer.toDiagnosticSnapshot(traceId),
            recentAttempt = latestJob?.toAttemptSnapshot(),
            includeRawDocumentContent = false
        )
        return aiService.explain(
            settings = current,
            request = request,
            traceId = traceId
        )
    }

    suspend fun printTextToFavorites(
        favorites: List<PrinterDevice>,
        text: String,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val targets = favorites.filter { it.isFavorite || it.isDefault }
        if (targets.isEmpty()) return Result.failure(IllegalStateException("No favorite printers"))
        return runCatching {
            targets.forEach { printText(it, text, protocol, payload, currentSettings).getOrThrow() }
        }
    }

    suspend fun printFilesToFavorites(
        favorites: List<PrinterDevice>,
        resolver: ContentResolver,
        uris: List<Uri>,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val targets = favorites.filter { it.isFavorite || it.isDefault }
        if (targets.isEmpty()) return Result.failure(IllegalStateException("No favorite printers"))
        return runCatching {
            targets.forEach { printFiles(it, resolver, uris, protocol, payload, currentSettings).getOrThrow() }
        }
    }

    suspend fun rescanPrinter(printer: PrinterDevice, currentSettings: AppSettings): PrinterHealthResult {
        return testPrinter(printer, currentSettings, saveResult = true)
    }

    suspend fun printText(
        printer: PrinterDevice,
        text: String,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        // Check if printer has ANY real protocol endpoint before attempting
        val hasRealEndpoint = printer.rawSupported || printer.ippSupported || printer.lpdSupported ||
            printer.resolvedIppUrl().isNotBlank() ||
            printer.endpointPortResolved() > 0 ||
            printer.endpointServiceType.isNotBlank() ||
            printer.connectionType.contains("USB", true) ||
            printer.connectionType.contains("Bluetooth", true)
        
        if (!hasRealEndpoint && printer.ip == "0.0.0.0" && printer.connectionAddress.isBlank()) {
            android.util.Log.w("PrinterRepository", "Printer ${printer.name} has no real protocol endpoint")
            return Result.failure(IllegalStateException(
                "This printer (${printer.name}) has no supported protocol endpoint. " +
                "It may be incomplete, virtual, or disconnected. Please verify the printer supports IPP, RAW, LPD, or is connected via USB/Bluetooth."
            ))
        }
        
        val safePayload = payload.withSafeCopies()
        val submissionKey = buildSubmissionKey(
            printer = printer,
            kind = "TEXT",
            protocol = protocol,
            payload = safePayload,
            documentIdentity = sha1Hex(text.toByteArray(Charsets.UTF_8))
        )
        val submissionId = safePayload.requestTraceId.takeIf { it.isNotBlank() } ?: nextSubmissionId("TEXT")
        val trackedPayload = safePayload.copy(requestTraceId = submissionId)
        JobTrackingEngine.markQueued(submissionId, "Text job queued")
        logPipeline(
            submissionId,
            "user action received: printText printer=${printer.customName.ifBlank { printer.name }} (${printer.id}) requestedProtocol=${protocol.name} copies=${safePayload.copies}"
        )
        logPipeline(submissionId, "submission request created key=$submissionKey")
        return runWithSubmissionGuard(submissionKey) {
            val started = System.currentTimeMillis()
            val protocols = fallbackSequence(printer, protocol, currentSettings?.vendorFallbackEnabled ?: true)
            logPipeline(submissionId, "protocol sequence=${protocols.joinToString(">") { it.name }}")
            runCatching {
                paperPreflightMessage(printer, safePayload)?.let { error(it) }
                var used: PrinterProtocol? = null
                var lastError: Throwable? = null
                var retried = false
                for (candidate in protocols) {
                    try {
                        retried = retried || candidate != protocols.first()
                        JobTrackingEngine.markSubmitted(submissionId, "Submitting text through ${candidate.name}")
                        logPipeline(
                            submissionId,
                            "protocol selected attempt=${protocols.indexOf(candidate) + 1}/${protocols.size} protocol=${candidate.name}"
                        )
                        sendTextByProtocol(printer, candidate, text, trackedPayload, submissionId)
                        used = candidate
                        logPipeline(submissionId, "protocol completed protocol=${candidate.name} success=true")
                        break
                    } catch (t: Throwable) {
                        lastError = t
                        val willFallback = shouldAttemptProtocolFallback(t)
                        logPipeline(
                            submissionId,
                            "retry/fallback decision protocol=${candidate.name} willFallback=$willFallback error=${t.message ?: t.javaClass.simpleName}"
                        )
                        if (!willFallback) break
                    }
                }
                val finalProtocol = used ?: throw (lastError ?: IllegalStateException("No protocol succeeded"))
                registerSuccess(
                    printer,
                    "Text",
                    finalProtocol,
                    "text/plain",
                    trackedPayload.copies,
                    "Text sent",
                    System.currentTimeMillis() - started,
                    text.toByteArray().size.toLong(),
                    text.lineSequence().count().coerceAtLeast(1),
                    trackedPayload,
                    retried,
                    "Queue Ã˜Â§Ã™â€žÃ˜Â¯Ã˜Â§Ã˜Â®Ã™â€žÃ™Å : immediate"
                )
                rememberLastTextJob(printer.id, finalProtocol, text)
                logPipeline(submissionId, "submission finished status=SUCCESS protocol=$finalProtocol durationMs=${System.currentTimeMillis() - started}")
            }.onFailure {
                logPipeline(submissionId, "submission finished status=FAILED error=${it.message ?: it.javaClass.simpleName}")
                registerFailure(
                    printer,
                    "Text",
                    protocols.first(),
                    "text/plain",
                    trackedPayload.copies,
                    it.message ?: "Failed",
                    System.currentTimeMillis() - started,
                    text.toByteArray().size.toLong(),
                    text.lineSequence().count().coerceAtLeast(1),
                    trackedPayload,
                    protocols.size > 1,
                    it.stackTraceToString().take(1200)
                )
            }
        }
    }

    suspend fun printPreparedFiles(
        printer: PrinterDevice,
        files: List<PreparedPrintFile>,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val safePayload = payload.withSafeCopies()
        val docsIdentity = files.joinToString("|") {
            listOf(
                it.displayName,
                it.mimeType,
                if (it.sizeBytes >= 0) it.sizeBytes.toString() else (it.tempFile?.length() ?: -1).toString(),
                it.sourceUri?.toString().orEmpty()
            ).joinToString("#")
        }
        val submissionKey = buildSubmissionKey(
            printer = printer,
            kind = "PREPARED_FILES",
            protocol = protocol,
            payload = safePayload,
            documentIdentity = sha1Hex(docsIdentity.toByteArray(Charsets.UTF_8))
        )
        val submissionId = safePayload.requestTraceId.takeIf { it.isNotBlank() } ?: nextSubmissionId("PREPARED_FILES")
        val trackedPayload = safePayload.copy(requestTraceId = submissionId)
        JobTrackingEngine.markQueued(submissionId, "Prepared file job queued")
        logPipeline(
            submissionId,
            "user action received: printPreparedFiles printer=${printer.customName.ifBlank { printer.name }} (${printer.id}) requestedProtocol=${protocol.name} files=${files.size} copies=${safePayload.copies}"
        )
        logPipeline(submissionId, "submission request created key=$submissionKey")
        return runWithSubmissionGuard(submissionKey) {
            val started = System.currentTimeMillis()
            val protocols = fallbackSequence(printer, protocol, currentSettings?.vendorFallbackEnabled ?: true)
            logPipeline(submissionId, "protocol sequence=${protocols.joinToString(">") { it.name }}")
            runCatching {
                paperPreflightMessage(printer, safePayload)?.let { error(it) }
                files.forEach { file ->
                    val bytes = when {
                        file.tempFile != null -> file.tempFile.readBytes()
                        file.sourceUri != null -> context.contentResolver.openInputStream(file.sourceUri)?.use { it.readFully() }
                        else -> null
                    } ?: error("Cannot read prepared file")
                    var used: PrinterProtocol? = null
                    var lastError: Throwable? = null
                    var retried = false
                    for (candidate in protocols) {
                        try {
                            retried = retried || candidate != protocols.first()
                            JobTrackingEngine.markSubmitted(submissionId, "Submitting ${file.displayName} via ${candidate.name}")
                            logPipeline(
                                submissionId,
                                "protocol selected file=${file.displayName} attempt=${protocols.indexOf(candidate) + 1}/${protocols.size} protocol=${candidate.name}"
                            )
                            sendFileByProtocol(printer, candidate, bytes, trackedPayload, file.displayName, submissionId)
                            used = candidate
                            logPipeline(submissionId, "protocol completed file=${file.displayName} protocol=${candidate.name} success=true")
                            break
                        } catch (t: Throwable) {
                            lastError = t
                            val willFallback = shouldAttemptProtocolFallback(t)
                            logPipeline(
                                submissionId,
                                "retry/fallback decision file=${file.displayName} protocol=${candidate.name} willFallback=$willFallback error=${t.message ?: t.javaClass.simpleName}"
                            )
                            if (!willFallback) break
                        }
                    }
                    val finalProtocol = used ?: throw (lastError ?: IllegalStateException("No protocol succeeded"))
                    registerSuccess(
                        printer = printer,
                        documentName = file.displayName,
                        protocol = finalProtocol,
                        fileType = file.mimeType,
                        copies = trackedPayload.copies,
                        message = "Prepared file sent",
                        durationMs = System.currentTimeMillis() - started,
                        fileSizeBytes = if (file.sizeBytes >= 0) file.sizeBytes else bytes.size.toLong(),
                        pageCount = file.pageCount ?: guessPageCount(file.displayName, bytes),
                        payload = trackedPayload,
                        retried = retried,
                        diagnosticLog = "Queue Ã˜Â§Ã™â€žÃ˜Â¯Ã˜Â§Ã˜Â®Ã™â€žÃ™Å : prepared file"
                    )
                    rememberLastFileJob(printer.id, finalProtocol, file.displayName, bytes)
                }
                logPipeline(submissionId, "submission finished status=SUCCESS protocol=${protocols.firstOrNull()?.name ?: protocol.name} durationMs=${System.currentTimeMillis() - started}")
            }.onFailure {
                logPipeline(submissionId, "submission finished status=FAILED error=${it.message ?: it.javaClass.simpleName}")
                registerFailure(
                    printer,
                    "Prepared files",
                    protocols.first(),
                    "mixed",
                    trackedPayload.copies,
                    it.message ?: "Failed",
                    System.currentTimeMillis() - started,
                    0,
                    0,
                    trackedPayload,
                    protocols.size > 1,
                    it.stackTraceToString().take(1200)
                )
            }
        }
    }

    suspend fun printPreparedFilesToFavorites(
        favorites: List<PrinterDevice>,
        files: List<PreparedPrintFile>,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val targets = favorites.filter { it.isFavorite || it.isDefault }
        if (targets.isEmpty()) return Result.failure(IllegalStateException("No favorite printers"))
        return runCatching {
            targets.forEach { printPreparedFiles(it, files, protocol, payload, currentSettings).getOrThrow() }
        }
    }

    suspend fun printFiles(
        printer: PrinterDevice,
        resolver: ContentResolver,
        uris: List<Uri>,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        currentSettings: AppSettings? = null
    ): Result<Unit> {
        val safePayload = payload.withSafeCopies()
        val docsIdentity = uris.joinToString("|") { it.toString() }
        val submissionKey = buildSubmissionKey(
            printer = printer,
            kind = "FILES",
            protocol = protocol,
            payload = safePayload,
            documentIdentity = sha1Hex(docsIdentity.toByteArray(Charsets.UTF_8))
        )
        val submissionId = safePayload.requestTraceId.takeIf { it.isNotBlank() } ?: nextSubmissionId("FILES")
        val trackedPayload = safePayload.copy(requestTraceId = submissionId)
        JobTrackingEngine.markQueued(submissionId, "File job queued")
        logPipeline(
            submissionId,
            "user action received: printFiles printer=${printer.customName.ifBlank { printer.name }} (${printer.id}) requestedProtocol=${protocol.name} files=${uris.size} copies=${safePayload.copies}"
        )
        logPipeline(submissionId, "submission request created key=$submissionKey")
        return runWithSubmissionGuard(submissionKey) {
            val started = System.currentTimeMillis()
            val protocols = fallbackSequence(printer, protocol, currentSettings?.vendorFallbackEnabled ?: true)
            logPipeline(submissionId, "protocol sequence=${protocols.joinToString(">") { it.name }}")
            runCatching {
                paperPreflightMessage(printer, safePayload)?.let { error(it) }
                uris.forEachIndexed { index, uri ->
                    val bytes = resolver.openInputStream(uri)?.use { it.readFully() } ?: error("Cannot read file")
                    val name = guessFileName(uri, index)
                    var used: PrinterProtocol? = null
                    var lastError: Throwable? = null
                    var retried = false
                    for (candidate in protocols) {
                        try {
                            retried = retried || candidate != protocols.first()
                            JobTrackingEngine.markSubmitted(submissionId, "Submitting $name via ${candidate.name}")
                            logPipeline(
                                submissionId,
                                "protocol selected file=$name attempt=${protocols.indexOf(candidate) + 1}/${protocols.size} protocol=${candidate.name}"
                            )
                            sendFileByProtocol(printer, candidate, bytes, trackedPayload, name, submissionId)
                            used = candidate
                            logPipeline(submissionId, "protocol completed file=$name protocol=${candidate.name} success=true")
                            break
                        } catch (t: Throwable) {
                            lastError = t
                            val willFallback = shouldAttemptProtocolFallback(t)
                            logPipeline(
                                submissionId,
                                "retry/fallback decision file=$name protocol=${candidate.name} willFallback=$willFallback error=${t.message ?: t.javaClass.simpleName}"
                            )
                            if (!willFallback) break
                        }
                    }
                    val finalProtocol = used ?: throw (lastError ?: IllegalStateException("No protocol succeeded"))
                    registerSuccess(
                        printer,
                        name,
                        finalProtocol,
                        resolver.getType(uri).orEmpty(),
                        trackedPayload.copies,
                        "File sent",
                        System.currentTimeMillis() - started,
                        bytes.size.toLong(),
                        guessPageCount(name, bytes),
                        trackedPayload,
                        retried,
                        "Queue Ã˜Â§Ã™â€žÃ˜Â¯Ã˜Â§Ã˜Â®Ã™â€žÃ™Å : immediate"
                    )
                    rememberLastFileJob(printer.id, finalProtocol, name, bytes)
                }
                logPipeline(submissionId, "submission finished status=SUCCESS durationMs=${System.currentTimeMillis() - started}")
            }.onFailure {
                logPipeline(submissionId, "submission finished status=FAILED error=${it.message ?: it.javaClass.simpleName}")
                registerFailure(
                    printer,
                    "Files",
                    protocols.first(),
                    "mixed",
                    trackedPayload.copies,
                    it.message ?: "Failed",
                    System.currentTimeMillis() - started,
                    0,
                    0,
                    trackedPayload,
                    protocols.size > 1,
                    it.stackTraceToString().take(1200)
                )
            }
        }
    }

    suspend fun quickPrintText(text: String, printers: List<PrinterDevice>, settings: AppSettings): Result<Unit> {
        val printer = resolveQuickPrinter(printers, settings) ?: return Result.failure(IllegalStateException("No printer available"))
        val payload = printer.buildPayload(copies = printer.defaultCopies)
        return printText(printer, text, safeProtocol(printer.defaultProtocol), payload, settings)
    }

    suspend fun printTestPage(printer: PrinterDevice, settings: AppSettings? = null): Result<Unit> {
        android.util.Log.d("PrinterRepository", "Test print initiated for ${printer.name} (${printer.ip}) protocol=${printer.defaultProtocol}")
        
        // Check if printer has any real protocol endpoint
        val hasRealEndpoint = printer.rawSupported || printer.ippSupported || printer.lpdSupported ||
            printer.resolvedIppUrl().isNotBlank() ||
            printer.endpointPortResolved() > 0 ||
            printer.endpointServiceType.isNotBlank() ||
            printer.connectionType.contains("USB", true) ||
            printer.connectionType.contains("Bluetooth", true)
        
        if (!hasRealEndpoint) {
            android.util.Log.w("PrinterRepository", "Test print unavailable: ${printer.name} has no protocol endpoint")
            return Result.failure(IllegalStateException(
                "Test print unavailable for ${printer.name}. " +
                "This device does not support any known print protocol (IPP, RAW, LPD) and is not connected via USB or Bluetooth. " +
                "It may be a virtual printer that requires additional setup or connection."
            ))
        }
        
        val payload = printer.buildPayload(copies = 1)
        val test = buildString {
            appendLine("TolbaPrint Test Page")
            appendLine("IP: ${printer.ip}")
            appendLine("Name: ${printer.name}")
            appendLine("Brand: ${printer.brandHint}")
            appendLine("Model: ${printer.modelHint}")
            appendLine("Protocol: ${printer.defaultProtocol}")
            appendLine("RAW: ${printer.rawSupported} | IPP: ${printer.ippSupported} | LPD: ${printer.lpdSupported}")
            appendLine("Developed by: Abdul-Rahman Tolba Mohamed")
        }
        return printText(printer, test, safeProtocol(printer.defaultProtocol), payload, settings)
    }

    suspend fun printDiagnosticReport(printer: PrinterDevice, reportText: String, settings: AppSettings? = null): Result<Unit> {
        val payload = printer.buildPayload(copies = 1)
        val body = reportText.ifBlank {
            buildString {
                appendLine("TolbaPrint Diagnostic Report")
                appendLine("Printer: ${printer.customName.ifBlank { printer.name }}")
                appendLine("IP: ${printer.ip}")
                appendLine("Status: ${printer.status}")
                appendLine("Toner: ${printer.tonerStatus}")
                appendLine("Paper: ${printer.paperStatus}")
                appendLine("Developed by: Abdul-Rahman Tolba Mohamed")
            }
        }
        return printText(printer, body, safeProtocol(printer.defaultProtocol), payload, settings)
    }

    suspend fun reprintLastJob(printers: List<PrinterDevice>, settings: AppSettings): Result<Unit> {
        val printerId = settings.lastJobPrinterId ?: return Result.failure(IllegalStateException("No previous job"))
        val printer = printers.firstOrNull { it.id == printerId } ?: return Result.failure(IllegalStateException("Printer not found"))
        val protocol = safeProtocol(settings.lastJobProtocol)
        return when (settings.lastJobType) {
            "text" -> {
                val text = settings.quickTextTemplate
                printText(printer, text, protocol, printer.buildPayload(), settings)
            }
            "file" -> {
                val path = settings.lastJobFilePath ?: return Result.failure(IllegalStateException("Last file missing"))
                val file = File(path)
                if (!file.exists()) return Result.failure(IllegalStateException("Last file no longer exists"))
                val submissionId = nextSubmissionId("REPRINT")
                runCatching {
                    val bytes = file.readBytes()
                    val safePayload = printer.buildPayload().withSafeCopies()
                    logPipeline(
                        submissionId,
                        "user action received: reprintLastJob printer=${printer.customName.ifBlank { printer.name }} (${printer.id}) requestedProtocol=${protocol.name} copies=${safePayload.copies}"
                    )
                    paperPreflightMessage(printer, safePayload)?.let { error(it) }
                    val protocols = fallbackSequence(printer, protocol, settings.vendorFallbackEnabled)
                    var used: PrinterProtocol? = null
                    var lastError: Throwable? = null
                    for (candidate in protocols) {
                        try {
                            logPipeline(
                                submissionId,
                                "protocol selected file=${settings.lastJobDocumentName ?: file.name} attempt=${protocols.indexOf(candidate) + 1}/${protocols.size} protocol=${candidate.name}"
                            )
                            sendFileByProtocol(
                                printer,
                                candidate,
                                bytes,
                                safePayload,
                                settings.lastJobDocumentName ?: file.name,
                                submissionId
                            )
                            used = candidate
                            logPipeline(submissionId, "protocol completed file=${settings.lastJobDocumentName ?: file.name} protocol=${candidate.name} success=true")
                            break
                        } catch (t: Throwable) {
                            lastError = t
                            val willFallback = shouldAttemptProtocolFallback(t)
                            logPipeline(
                                submissionId,
                                "retry/fallback decision file=${settings.lastJobDocumentName ?: file.name} protocol=${candidate.name} willFallback=$willFallback error=${t.message ?: t.javaClass.simpleName}"
                            )
                            if (!willFallback) break
                        }
                    }
                    val finalProtocol = used ?: throw (lastError ?: IllegalStateException("No protocol succeeded"))
                    registerSuccess(printer, settings.lastJobDocumentName ?: file.name, finalProtocol, "reprint", safePayload.copies, "Reprinted successfully", 0, file.length(), guessPageCount(file.name, bytes), safePayload, false, "Reprint job")
                    logPipeline(submissionId, "submission finished status=SUCCESS protocol=$finalProtocol")
                }.onFailure {
                    val safePayload = printer.buildPayload().withSafeCopies()
                    registerFailure(printer, settings.lastJobDocumentName ?: file.name, protocol, "reprint", safePayload.copies, it.message ?: "Failed", 0, file.length(), 0, safePayload, false, it.stackTraceToString().take(1200))
                    logPipeline(submissionId, "submission finished status=FAILED error=${it.message ?: it.javaClass.simpleName}")
                }
            }
            else -> Result.failure(IllegalStateException("No reprintable job available"))
        }
    }

    suspend fun exportPrintersJson(printers: List<PrinterDevice>): String {
        val root = JSONObject()
        root.put("app", "TolbaPrint")
        root.put("version", 3)
        root.put("printers", JSONArray().apply { printers.forEach { put(it.toJson()) } })
        return root.toString(2)
    }

    suspend fun exportJobsCsv(jobs: List<PrintJob>): String {
        val header =
            "document_name,printer_name,printer_ip,protocol,status,lifecycle_state,progress_percent,truthful_estimate,trace_id,status_source,submitted_at,completed_at,message,created_at,file_type,copies,duration_ms,file_size_bytes,page_count,preset_name,retried,page_range,scaling_mode,target_group"
        val lines = jobs.map {
            listOf(
                it.documentName.csv(),
                it.printerName.csv(),
                it.printerIp.csv(),
                it.protocolUsed.csv(),
                it.status.csv(),
                it.lifecycleState.csv(),
                it.progressPercent.toString().csv(),
                it.truthfulEstimate.toString().csv(),
                it.traceId.csv(),
                it.statusSource.csv(),
                it.submittedAt.toString().csv(),
                it.completedAt.toString().csv(),
                it.message.csv(),
                it.createdAt.toString().csv(),
                it.fileType.csv(),
                it.copies.toString().csv(),
                it.durationMs.toString().csv(),
                it.fileSizeBytes.toString().csv(),
                it.pageCount.toString().csv(),
                it.presetName.csv(),
                it.retried.toString().csv(),
                it.pageRange.csv(),
                it.scalingMode.csv(),
                it.targetGroup.csv()
            ).joinToString(",")
        }
        return (listOf(header) + lines).joinToString("\n")
    }

    suspend fun exportJobsJson(jobs: List<PrintJob>): String {
        val root = JSONObject()
        root.put("app", "TolbaPrint")
        root.put("type", "jobs")
        root.put("jobs", JSONArray().apply { jobs.forEach { put(it.toJson()) } })
        return root.toString(2)
    }

    suspend fun exportJobsHtmlReport(jobs: List<PrintJob>): String {
        val rows = jobs.joinToString("\n") {
            "<tr><td>${it.documentName}</td><td>${it.printerName}</td><td>${it.protocolUsed}</td><td>${it.status}</td><td>${it.lifecycleState}</td><td>${it.progressPercent}</td><td>${it.copies}</td><td>${it.pageCount}</td><td>${it.durationMs} ms</td></tr>"
        }
        return """
            <html><head><meta charset="utf-8"><title>TolbaPrint Jobs</title></head>
            <body>
            <h2>TolbaPrint Jobs Report</h2>
            <p>Developer: Abdul-Rahman Tolba Mohamed</p>
            <table border="1" cellspacing="0" cellpadding="6">
            <tr><th>Document</th><th>Printer</th><th>Protocol</th><th>Status</th><th>Lifecycle</th><th>Progress</th><th>Copies</th><th>Pages</th><th>Duration</th></tr>
            $rows
            </table>
            </body></html>
        """.trimIndent()
    }

    suspend fun exportBackup(printers: List<PrinterDevice>, jobs: List<PrintJob>, settings: AppSettings): String {
        val root = JSONObject()
        root.put("app", "TolbaPrint")
        root.put("developer", "Abdul-Rahman Tolba Mohamed")
        root.put("settings", settings.toJson())
        root.put("printers", JSONArray().apply { printers.forEach { put(it.toJson()) } })
        root.put("jobs", JSONArray().apply { jobs.forEach { put(it.toJson()) } })
        return root.toString(2)
    }

    suspend fun importPrintersJson(json: String): Int {
        val root = JSONObject(json)
        val arr = root.optJSONArray("printers") ?: JSONArray()
        var count = 0
        for (i in 0 until arr.length()) {
            savePrinter(arr.getJSONObject(i).toPrinter())
            count++
        }
        return count
    }

    suspend fun restoreBackup(json: String): Pair<Int, Int> {
        val root = JSONObject(json)
        val printersArr = root.optJSONArray("printers") ?: JSONArray()
        val jobsArr = root.optJSONArray("jobs") ?: JSONArray()
        val settingsObj = root.optJSONObject("settings")

        var printersCount = 0
        var jobsCount = 0

        for (i in 0 until printersArr.length()) {
            savePrinter(printersArr.getJSONObject(i).toPrinter())
            printersCount++
        }
        for (i in 0 until jobsArr.length()) {
            jobDao.upsert(jobsArr.getJSONObject(i).toJob())
            jobsCount++
        }
        settingsObj?.let { saveSettings(it.toSettings()) }
        return printersCount to jobsCount
    }

    suspend fun deleteJob(id: String) {
        jobDao.deleteById(id)
    }

    suspend fun clearJobs() {
        jobDao.clearAll()
    }

    override suspend fun listPrinters(): List<PrinterDevice> {
        return printerDao.getAllOnce().filter { !it.ignored }
    }

    override suspend fun getPrinter(printerId: String): PrinterDevice? {
        return printerDao.getById(printerId)
    }

    override suspend fun listJobs(): List<PrintJob> {
        return jobDao.getAllOnce()
    }

    override suspend fun submitPrint(
        printerId: String,
        filePath: String,
        copies: Int,
        pageRange: String,
        traceId: String
    ): Result<String> {
        val printer = printerDao.getById(printerId)
            ?: return Result.failure(IllegalStateException("Printer not found: $printerId"))
        val file = File(filePath)
        if (!file.exists() || !file.isFile) {
            return Result.failure(IllegalStateException("File not found: $filePath"))
        }

        val payload = printer.buildPayload(copies = copies.coerceIn(1, 999)).copy(
            pageRange = pageRange.ifBlank { "All" },
            requestTraceId = traceId
        )
        val protocol = safeProtocol(printer.defaultProtocol)
        val prepared = PreparedPrintFile(
            displayName = file.name,
            mimeType = guessMimeType(file.name, byteArrayOf()),
            sizeBytes = file.length(),
            tempFile = file,
            pageCount = null
        )

        return runCatching {
            printPreparedFiles(
                printer = printer,
                files = listOf(prepared),
                protocol = protocol,
                payload = payload,
                currentSettings = null
            ).getOrThrow()
            val latest = jobDao.getLastJob()
            latest?.id ?: UUID.randomUUID().toString()
        }
    }

    override fun listFilesForWeb(): List<File> {
        val candidates = buildList {
            add(context.filesDir)
            add(context.cacheDir)
            context.getExternalFilesDir(null)?.let { add(it) }
            context.getExternalFilesDir("documents")?.let { add(it) }
            context.getExternalFilesDir("downloads")?.let { add(it) }
        }.filter { it.exists() && it.isDirectory }

        return candidates.flatMap { dir ->
            dir.listFiles()?.toList().orEmpty()
        }.filter { file ->
            file.isFile &&
                file.canRead() &&
                file.length() > 0 &&
                file.length() <= (120L * 1024L * 1024L)
        }.sortedByDescending { it.lastModified() }
            .take(200)
    }

    override fun uploadTargetDir(): File {
        return File(context.filesDir, "web_uploads").apply { mkdirs() }
    }

    private suspend fun registerSuccess(
        printer: PrinterDevice,
        documentName: String,
        protocol: PrinterProtocol,
        fileType: String,
        copies: Int,
        message: String,
        durationMs: Long,
        fileSizeBytes: Long,
        pageCount: Int,
        payload: PrintPayload,
        retried: Boolean,
        diagnosticLog: String
    ) {
        val traceId = payload.requestTraceId.ifBlank { nextSubmissionId("JOB_TRACE") }
        JobTrackingEngine.markCompleted(traceId, message)
        val completedEvent = JobTrackingEngine.snapshot(traceId)
        val updatedPrinter = printer.copy(
            lastSuccessAt = System.currentTimeMillis(),
            status = PrinterOnlineState.ONLINE.name,
            jobTrackingJson = completedEvent?.let { event ->
                JSONObject().apply {
                    put("traceId", event.traceId)
                    put("state", event.state.name)
                    put("progressPercent", event.progressPercent)
                    put("truthfulEstimate", event.truthfulEstimate)
                    put("statusSource", event.statusSource)
                    put("updatedAt", event.updatedAt)
                    put("message", event.message)
                }.toString()
            } ?: printer.jobTrackingJson
        )
        savePrinter(updatedPrinter)
        settingsStore.update {
            it.copy(
                lastPrinterId = printer.id,
                lastProtocol = protocol.name,
                lastPaperSource = payload.paperSource.name,
                lastJobPrinterId = printer.id,
                lastJobProtocol = protocol.name,
                lastJobDocumentName = documentName
            )
        }
        jobDao.upsert(
            PrintJob(
                id = UUID.randomUUID().toString(),
                printerId = printer.id,
                printerName = printer.customName.ifBlank { printer.name },
                printerIp = printer.ip,
                documentName = documentName,
                protocolUsed = protocol.name,
                createdAt = System.currentTimeMillis(),
                status = JobStatus.SUCCESS.name,
                lifecycleState = completedEvent?.state?.name ?: JobStatus.COMPLETED.name,
                progressPercent = completedEvent?.progressPercent ?: 100,
                truthfulEstimate = completedEvent?.truthfulEstimate ?: false,
                submittedAt = completedEvent?.updatedAt ?: System.currentTimeMillis(),
                completedAt = System.currentTimeMillis(),
                statusSource = completedEvent?.statusSource ?: "PRINTER",
                traceId = traceId,
                message = message,
                fileType = fileType,
                copies = copies,
                durationMs = durationMs,
                fileSizeBytes = fileSizeBytes,
                pageCount = pageCount,
                presetName = printer.presetName,
                retried = retried,
                diagnosticLog = listOf(
                    diagnosticLog,
                    DiagnosticsEngine.asText(traceId)
                ).filter { it.isNotBlank() }.joinToString("\n"),
                pageRange = payload.pageRange,
                scalingMode = payload.scalingMode,
                targetGroup = if (printer.isFavorite) "Favorite" else "Single"
            )
        )
    }

    private suspend fun registerFailure(
        printer: PrinterDevice,
        documentName: String,
        protocol: PrinterProtocol,
        fileType: String,
        copies: Int,
        message: String,
        durationMs: Long,
        fileSizeBytes: Long,
        pageCount: Int,
        payload: PrintPayload,
        retried: Boolean,
        diagnosticLog: String
    ) {
        val traceId = payload.requestTraceId.ifBlank { nextSubmissionId("JOB_TRACE") }
        JobTrackingEngine.markFailed(traceId, message)
        val failedEvent = JobTrackingEngine.snapshot(traceId)
        val preservedStatus = when (parseOnlineState(printer.status)) {
            PrinterOnlineState.ONLINE,
            PrinterOnlineState.OFFLINE,
            PrinterOnlineState.BUSY,
            PrinterOnlineState.DEGRADED -> printer.status
            else -> PrinterOnlineState.UNKNOWN.name
        }
        savePrinter(
            printer.copy(
                status = preservedStatus,
                jobTrackingJson = failedEvent?.let { event ->
                    JSONObject().apply {
                        put("traceId", event.traceId)
                        put("state", event.state.name)
                        put("progressPercent", event.progressPercent)
                        put("truthfulEstimate", event.truthfulEstimate)
                        put("statusSource", event.statusSource)
                        put("updatedAt", event.updatedAt)
                        put("message", event.message)
                    }.toString()
                } ?: printer.jobTrackingJson
            )
        )
        jobDao.upsert(
            PrintJob(
                id = UUID.randomUUID().toString(),
                printerId = printer.id,
                printerName = printer.customName.ifBlank { printer.name },
                printerIp = printer.ip,
                documentName = documentName,
                protocolUsed = protocol.name,
                createdAt = System.currentTimeMillis(),
                status = JobStatus.FAILED.name,
                lifecycleState = failedEvent?.state?.name ?: JobStatus.FAILED.name,
                progressPercent = failedEvent?.progressPercent ?: -1,
                truthfulEstimate = failedEvent?.truthfulEstimate ?: false,
                submittedAt = failedEvent?.updatedAt ?: 0L,
                completedAt = System.currentTimeMillis(),
                statusSource = failedEvent?.statusSource ?: "PRINTER",
                traceId = traceId,
                message = message,
                fileType = fileType,
                copies = copies,
                durationMs = durationMs,
                fileSizeBytes = fileSizeBytes,
                pageCount = pageCount,
                presetName = printer.presetName,
                retried = retried,
                diagnosticLog = listOf(
                    diagnosticLog,
                    DiagnosticsEngine.asText(traceId)
                ).filter { it.isNotBlank() }.joinToString("\n"),
                pageRange = payload.pageRange,
                scalingMode = payload.scalingMode,
                targetGroup = if (printer.isFavorite) "Favorite" else "Single"
            )
        )
    }

    private suspend fun rememberLastTextJob(printerId: String, protocol: PrinterProtocol, text: String) {
        settingsStore.update {
            val recentFiles = updateRecentJson(it.recentFilesJson, "Text document")
            val recentSettings = updateRecentJson(it.recentSettingsJson, "${protocol.name}|$printerId")
            it.copy(
                quickTextTemplate = text,
                recentFilesJson = recentFiles,
                recentSettingsJson = recentSettings,
                lastJobPrinterId = printerId,
                lastJobProtocol = protocol.name,
                lastJobType = "text",
                lastJobDocumentName = "Text",
                lastJobFilePath = null
            )
        }
    }

    private suspend fun rememberLastFileJob(printerId: String, protocol: PrinterProtocol, name: String, bytes: ByteArray) {
        val file = File(context.filesDir, "last_job_payload.bin")
        PrinterNetworkTools.writeBytesToFile(file, bytes)
        settingsStore.update {
            val recentFiles = updateRecentJson(it.recentFilesJson, name)
            val recentSettings = updateRecentJson(it.recentSettingsJson, "${protocol.name}|$printerId")
            it.copy(
                recentFilesJson = recentFiles,
                recentSettingsJson = recentSettings,
                lastJobPrinterId = printerId,
                lastJobProtocol = protocol.name,
                lastJobType = "file",
                lastJobDocumentName = name,
                lastJobFilePath = file.absolutePath
            )
        }
    }

    private fun fallbackSequence(printer: PrinterDevice, selected: PrinterProtocol, allowFallback: Boolean): List<PrinterProtocol> {
        val supported = buildList {
            val ippHinted = printer.ippSupported ||
                printer.resolvedIppUrl().isNotBlank() ||
                printer.endpointServiceType.contains("ipp", true) ||
                printer.protocolGuessResolved().contains("IPP", true)
            if (ippHinted) add(PrinterProtocol.IPP)
            if (printer.rawSupported) add(PrinterProtocol.RAW)
            if (printer.lpdSupported) add(PrinterProtocol.LPD)
            if (isEmpty()) add(PrinterProtocol.RAW)
        }
        val vendorPreferred = when {
            printer.brandHint.contains("Brother", true) && printer.rawSupported -> PrinterProtocol.RAW
            printer.brandHint.contains("Samsung", true) && printer.rawSupported -> PrinterProtocol.RAW
            printer.brandHint.contains("Canon", true) && printer.ippSupported -> PrinterProtocol.IPP
            printer.brandHint.contains("HP", true) && printer.ippSupported -> PrinterProtocol.IPP
            else -> supported.first()
        }
        val primary = if (selected == PrinterProtocol.AUTO) vendorPreferred else selected
        return if (!allowFallback) listOf(primary) else listOf(primary) + supported.filter { it != primary }
    }

    private fun paperPreflightMessage(printer: PrinterDevice, payload: PrintPayload): String? {
        val paperState = parsePaperTelemetryState(printer.paperStatus)
        if (paperState != PaperTelemetryState.EMPTY &&
            paperState != PaperTelemetryState.LOW) {
            return null
        }
        if (payload.paperSource == PaperSource.AUTO) {
            return "Printer reports a paper issue. Auto tray selection may fail. Choose a specific tray or refill paper."
        }
        return if (isTrayReportedEmpty(printer, payload.paperSource)) {
            "Selected tray (${payload.paperSource.label}) is reported empty. Switch tray or refill paper."
        } else {
            "Printer reports a general paper issue. Check trays before sending the job."
        }
    }

    private fun isTrayReportedEmpty(printer: PrinterDevice, source: PaperSource): Boolean {
        if (source == PaperSource.AUTO) return false
        val arr = runCatching { JSONArray(printer.trayStatusJson) }.getOrNull() ?: return false
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val sourceRaw = obj.optString("source", obj.optString("name", "")).trim()
            if (!sourceRaw.equals(source.name, ignoreCase = true)) continue
            val state = parseTrayTelemetryState(obj.optString("state", obj.optString("status", "")))
            if (state == TrayTelemetryState.EMPTY) return true
            val levelPercent = obj.optInt("levelPercent", -1)
            if (levelPercent in 0..1) return true
        }
        return false
    }

    private fun sanitizeCopies(copies: Int): Int = copies.coerceIn(1, 100)

    private fun PrintPayload.withSafeCopies(): PrintPayload = copy(copies = sanitizeCopies(copies))

    private fun buildSubmissionKey(
        printer: PrinterDevice,
        kind: String,
        protocol: PrinterProtocol,
        payload: PrintPayload,
        documentIdentity: String
    ): String {
        return listOf(
            kind,
            printer.id,
            protocol.name,
            payload.paperSource.name,
            payload.copies.toString(),
            payload.orientation.name,
            payload.paperSize.name,
            payload.quality.name,
            payload.colorMode.name,
            payload.duplexMode.name,
            payload.pageRange.trim(),
            payload.scalingMode.trim(),
            payload.mediaType.trim(),
            documentIdentity
        ).joinToString("|")
    }

    private suspend fun <T> runWithSubmissionGuard(
        key: String,
        block: suspend () -> Result<T>
    ): Result<T> {
        val now = System.currentTimeMillis()
        var rejection: Result<T>? = null
        printGuardMutex.withLock {
            trimRecentSubmissions(now)
            val recentlySucceededAt = recentSuccessfulSubmissionAt[key]
            if (key in activeSubmissionKeys) {
                rejection = Result.failure(IllegalStateException("Ã˜ÂªÃ™â€¦ Ã˜Â­Ã˜Â¸Ã˜Â± Ã˜Â§Ã™â€žÃ˜Â¥Ã˜Â±Ã˜Â³Ã˜Â§Ã™â€ž Ã˜Â§Ã™â€žÃ™â€¦Ã˜ÂªÃ™Æ’Ã˜Â±Ã˜Â±: Ã™â€ Ã™ÂÃ˜Â³ Ã˜Â§Ã™â€žÃ™â€¦Ã™â€¡Ã™â€¦Ã˜Â© Ã™â€šÃ™Å Ã˜Â¯ Ã˜Â§Ã™â€žÃ˜ÂªÃ™â€ Ã™ÂÃ™Å Ã˜Â° Ã˜Â§Ã™â€žÃ˜Â¢Ã™â€ ."))
            } else if (recentlySucceededAt != null && (now - recentlySucceededAt) < duplicateGuardWindowMs) {
                rejection = Result.failure(IllegalStateException("Ã˜ÂªÃ™â€¦ Ã˜Â­Ã˜Â¸Ã˜Â± Ã˜Â§Ã™â€žÃ˜Â¥Ã˜Â±Ã˜Â³Ã˜Â§Ã™â€ž Ã˜Â§Ã™â€žÃ™â€¦Ã˜ÂªÃ™Æ’Ã˜Â±Ã˜Â±: Ã˜ÂªÃ™â€¦ Ã˜Â¥Ã˜Â±Ã˜Â³Ã˜Â§Ã™â€ž Ã™â€ Ã™ÂÃ˜Â³ Ã˜Â§Ã™â€žÃ™â€¦Ã™â€¡Ã™â€¦Ã˜Â© Ã™â€¦Ã™â€ Ã˜Â° Ã™â€žÃ˜Â­Ã˜Â¸Ã˜Â§Ã˜Âª."))
            } else {
                activeSubmissionKeys += key
            }
        }
        rejection?.let { return it }

        var success = false
        return try {
            block().also { success = it.isSuccess }
        } finally {
            printGuardMutex.withLock {
                activeSubmissionKeys -= key
                if (success) {
                    recentSuccessfulSubmissionAt[key] = System.currentTimeMillis()
                    trimRecentSubmissions(System.currentTimeMillis())
                    while (recentSuccessfulSubmissionAt.size > maxStoredRecentSubmissionKeys) {
                        val oldestKey = recentSuccessfulSubmissionAt.entries.firstOrNull()?.key ?: break
                        recentSuccessfulSubmissionAt.remove(oldestKey)
                    }
                }
            }
        }
    }

    private fun trimRecentSubmissions(now: Long) {
        val expiredKeys = recentSuccessfulSubmissionAt
            .filterValues { now - it >= duplicateGuardWindowMs }
            .keys
            .toList()
        expiredKeys.forEach { recentSuccessfulSubmissionAt.remove(it) }
    }

    private fun trimRecentNativeIppSubmissions(now: Long) {
        val expiredKeys = recentNativeIppSuccessAt
            .filterValues { now - it >= nativeIppDuplicateWindowMs }
            .keys
            .toList()
        expiredKeys.forEach { recentNativeIppSuccessAt.remove(it) }
    }

    private fun nextSubmissionId(prefix: String): String {
        return "${prefix.take(24)}-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}"
    }

    private fun logPipeline(submissionId: String, message: String) {
        android.util.Log.i(pipelineLogTag, "[$submissionId] $message")
        DiagnosticsEngine.log(submissionId, "pipeline", message)
    }

    private fun shouldAttemptProtocolFallback(error: Throwable): Boolean {
        val root = rootCause(error)
        return root is ConnectException ||
            root is UnknownHostException ||
            root is NoRouteToHostException ||
            root is SocketTimeoutException
    }

    private fun rootCause(error: Throwable): Throwable {
        var current = error
        while (current.cause != null && current.cause !== current) {
            current = current.cause!!
        }
        return current
    }

    private fun sha1Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-1")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }

    private fun updateServiceProgress(text: String, current: Int, total: Int) {
        val intent = Intent(context, PrintTaskService::class.java).apply {
            putExtra(PrintTaskService.EXTRA_TEXT, text)
            putExtra(PrintTaskService.EXTRA_PROGRESS, current)
            putExtra(PrintTaskService.EXTRA_TOTAL, total)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    private fun stopServiceProgress() {
        context.stopService(Intent(context, PrintTaskService::class.java))
    }

    private fun sendTextByProtocol(
        printer: PrinterDevice,
        protocol: PrinterProtocol,
        text: String,
        payload: PrintPayload,
        submissionId: String
    ) {
        android.util.Log.d("PrinterRepository", "Sending text via $protocol to ${printer.ip}")
        JobTrackingEngine.markSpooling(submissionId, 10, truthfulEstimate = false, message = "Preparing text payload for ${protocol.name}")
        val copies = sanitizeCopies(payload.copies)
        val docName = "Text Document"
        val pageCount = 1
        val transportCopies = if (protocol == PrinterProtocol.IPP) 1 else copies
        val totalSteps = transportCopies * pageCount
        var currentStep = 0

        val progressCallback: ((Long, Long) -> Unit) = { _, _ ->
            // In a single page text doc, each copy is a step
        }

        val stepInc: () -> Unit = {
            currentStep++
            updateServiceProgress("$docName (Ã˜Â§Ã™â€žÃ™â€ Ã˜Â³Ã˜Â®Ã˜Â© $currentStep Ã™â€¦Ã™â€  $copies)", currentStep, totalSteps)
        }

        if (isUsbPrinter(printer)) {
            android.util.Log.d("PrinterRepository", "USB printer detected")
            val target = extractUsbTarget(printer)
                ?: throw IllegalStateException("USB printer identity is missing. Re-discover the printer from the USB scan tab.")
            if (!hasUsbPermission(printer)) {
                throw IllegalStateException("USB permission not granted. Reconnect the USB printer and allow TolbaPrint to access it.")
            }
            PrinterNetworkTools.sendUsbText(context, target.vendorId, target.productId, target.deviceId, text, payload) { _, _ ->
                // Since sendUsbText handles copies internally now if we pass payload,
                // but we want granular progress, we might need to change how we call it.
                // However, let's keep it simple: one callback for data transfer.
            }
            JobTrackingEngine.markPrinting(submissionId, 70, truthfulEstimate = true, message = "USB transport accepted text job")
            stopServiceProgress()
            return
        }
        if (printer.connectionType.contains("Bluetooth", true)) {
            android.util.Log.d("PrinterRepository", "Bluetooth printer detected")
            if (!hasBluetoothPermissions()) {
                throw IllegalStateException("Bluetooth permissions not granted. Required: BLUETOOTH_CONNECT${if (Build.VERSION.SDK_INT >= 31) " and BLUETOOTH_SCAN" else ""}")
            }
            val address = extractBluetoothAddress(printer)
            PrinterNetworkTools.sendBluetoothText(address, text, payload)
            JobTrackingEngine.markPrinting(submissionId, 70, truthfulEstimate = true, message = "Bluetooth transport accepted text job")
            stopServiceProgress()
            return
        }
        when (protocol) {
            PrinterProtocol.RAW, PrinterProtocol.AUTO -> {
                android.util.Log.d("PrinterRepository", "Using RAW protocol on port ${printer.rawPort}")
                PrinterNetworkTools.sendRawText(printer.ip, printer.rawPort, text, payload)
                JobTrackingEngine.markPrinting(submissionId, 80, truthfulEstimate = true, message = "RAW transport delivered text job")
            }
            PrinterProtocol.LPD -> {
                android.util.Log.d("PrinterRepository", "Using LPD protocol")
                val bytes = (text + "\n\u000c").toByteArray(Charsets.UTF_8)
                repeat(copies) { i ->
                    updateServiceProgress("$docName (Ã˜Â§Ã™â€žÃ™â€ Ã˜Â³Ã˜Â®Ã˜Â© ${i + 1} Ã™â€¦Ã™â€  $copies)", i + 1, copies)
                    PrinterNetworkTools.sendLpdBytes(printer.ip, bytes, "TolbaPrint-Text")
                }
                JobTrackingEngine.markPrinting(submissionId, 80, truthfulEstimate = true, message = "LPD transport delivered text job")
            }
            PrinterProtocol.IPP -> {
                val endpoint = resolveIppEndpointConfig(printer)
                    ?: throw IllegalStateException("IPP endpoint is missing for ${printer.customName.ifBlank { printer.name }}")
                android.util.Log.i(
                    "PrinterRepository",
                    "Using Rust IPP protocol with discoveredHost=${endpoint.host}, discoveredResolvedIp=${endpoint.resolvedIp.ifBlank { "-" }}, port=${endpoint.port}, path=${endpoint.path}"
                )
                val bytes = (text + "\n\u000c").toByteArray(Charsets.UTF_8)
                updateServiceProgress("$docName copy 1/1", 1, totalSteps.coerceAtLeast(1))
                val result = sendIppPrintJob(
                    printer = printer,
                    endpoint = endpoint,
                    documentName = "TolbaPrint-Text",
                    mimeType = "text/plain",
                    bytes = bytes,
                    timeoutMs = 5000,
                    copies = copies,
                    payloadOptions = payload,
                    submissionId = submissionId
                )
                if (!result.ok) {
                    throw IllegalStateException(
                        "IPP Print-Job failed: ${result.reason} [class=${result.classification}, http=${result.httpStatus}, ipp=${result.ippStatusCode}:${result.ippStatusText}]"
                    )
                }
                JobTrackingEngine.markPrinting(submissionId, 90, truthfulEstimate = false, message = "IPP Print-Job accepted by printer")
            }
        }
        stopServiceProgress()
    }
    private fun sendFileByProtocol(
        printer: PrinterDevice,
        protocol: PrinterProtocol,
        bytes: ByteArray,
        payload: PrintPayload,
        name: String,
        submissionId: String
    ) {
        JobTrackingEngine.markSpooling(submissionId, 12, truthfulEstimate = false, message = "Preparing file payload for ${protocol.name}")
        val copies = sanitizeCopies(payload.copies)
        val pageCount = guessPageCount(name, bytes).coerceAtLeast(1)
        val transportCopies = if (protocol == PrinterProtocol.IPP) 1 else copies
        val totalSteps = transportCopies * pageCount
        var lastReportedStep = 0

        val progressCallback: (Int, Long, Long) -> Unit = { copyIdx, currentByte, totalByte ->
            val bytesProgress = if (totalByte > 0) currentByte.toDouble() / totalByte.toDouble() else 1.0
            val currentProgressInStep = (copyIdx * pageCount) + (bytesProgress * pageCount)
            val currentStep = currentProgressInStep.toInt().coerceIn(1, totalSteps)
            if (currentStep != lastReportedStep) {
                lastReportedStep = currentStep
                val displayPage = ((currentStep - 1) % pageCount) + 1
                val displayCopy = ((currentStep - 1) / pageCount) + 1
                val percent = ((currentStep.toDouble() / totalSteps.toDouble()) * 100.0).toInt().coerceIn(1, 99)
                JobTrackingEngine.markPrinting(
                    submissionId,
                    progressPercent = percent,
                    truthfulEstimate = true,
                    message = "Spooling $name copy $displayCopy/$copies page $displayPage/$pageCount"
                )
                val statusText = if (pageCount > 1) {
                    "$name copy $displayCopy/$copies - page $displayPage/$pageCount"
                } else {
                    "$name copy $displayCopy/$copies"
                }
                updateServiceProgress(statusText, currentStep, totalSteps)
            }
        }

        if (isUsbPrinter(printer)) {
            val target = extractUsbTarget(printer)
                ?: throw IllegalStateException("USB printer identity is missing. Re-discover the printer from the USB scan tab.")
            if (!hasUsbPermission(printer)) {
                throw IllegalStateException("USB permission not granted. Reconnect the USB printer and allow TolbaPrint to access it.")
            }
            repeat(copies) { i ->
                PrinterNetworkTools.sendUsbBytes(context, target.vendorId, target.productId, target.deviceId, bytes, payload.copy(copies = 1)) { curr, total ->
                    progressCallback(i, curr, total)
                }
            }
            JobTrackingEngine.markPrinting(submissionId, 90, truthfulEstimate = true, message = "USB transport delivered file payload")
            stopServiceProgress()
            return
        }
        if (printer.connectionType.contains("Bluetooth", true)) {
            if (!hasBluetoothPermissions()) {
                throw IllegalStateException("Bluetooth permissions not granted. Required: BLUETOOTH_CONNECT${if (Build.VERSION.SDK_INT >= 31) " and BLUETOOTH_SCAN" else ""}")
            }
            val address = extractBluetoothAddress(printer)
            repeat(copies) { i ->
                PrinterNetworkTools.sendBluetoothBytes(address, bytes, payload.copy(copies = 1)) { curr, total ->
                    progressCallback(i, curr, total)
                }
            }
            JobTrackingEngine.markPrinting(submissionId, 90, truthfulEstimate = true, message = "Bluetooth transport delivered file payload")
            stopServiceProgress()
            return
        }

        when (protocol) {
            PrinterProtocol.IPP -> {
                val endpoint = resolveIppEndpointConfig(printer)
                    ?: throw IllegalStateException("IPP endpoint is missing for ${printer.customName.ifBlank { printer.name }}")
                val mimeType = guessMimeType(name, bytes)
                val result = sendIppPrintJob(
                    printer = printer,
                    endpoint = endpoint,
                    documentName = name.ifBlank { "TolbaPrint-File" },
                    mimeType = mimeType,
                    bytes = bytes,
                    timeoutMs = 7000,
                    copies = copies,
                    payloadOptions = payload,
                    submissionId = submissionId
                ) { curr, total ->
                    progressCallback(0, curr, total)
                }
                if (!result.ok) {
                    throw IllegalStateException(
                        "IPP Print-Job failed: ${result.reason} [class=${result.classification}, http=${result.httpStatus}, ipp=${result.ippStatusCode}:${result.ippStatusText}]"
                    )
                }
                JobTrackingEngine.markPrinting(submissionId, 95, truthfulEstimate = false, message = "IPP Print-Job accepted by printer")
            }
            PrinterProtocol.RAW, PrinterProtocol.AUTO -> repeat(copies) { i ->
                PrinterNetworkTools.sendRawBytes(printer.ip, printer.rawPort, bytes, payload.copy(copies = 1)) { curr, total ->
                    progressCallback(i, curr, total)
                }
            }
            PrinterProtocol.LPD -> repeat(copies) { i ->
                PrinterNetworkTools.sendLpdBytes(printer.ip, bytes, name) { curr, total ->
                    progressCallback(i, curr, total)
                }
            }
        }
        JobTrackingEngine.markPrinting(submissionId, 90, truthfulEstimate = true, message = "${protocol.name} transport delivered file payload")
        stopServiceProgress()
    }

    private fun resolveIppEndpointConfig(printer: PrinterDevice): IppEndpointConfig? {
        var host = normalizeHostToken(printer.endpointHostResolved())
        var port = printer.endpointPortResolved()
        var path = printer.endpointPathResolved()
        var protocolHint = printer.protocolGuessResolved()

        val resolvedUrl = printer.resolvedIppUrl().trim()
        if (resolvedUrl.isNotBlank()) {
            runCatching { URI(resolvedUrl) }.getOrNull()?.let { uri ->
                if (!uri.host.isNullOrBlank()) {
                    host = normalizeHostToken(uri.host.orEmpty())
                }
                if (uri.port > 0) {
                    port = uri.port
                } else if (uri.scheme.equals("https", true) || uri.scheme.equals("ipps", true)) {
                    port = 443
                } else if (port <= 0) {
                    port = 631
                }
                val uriPath = uri.path.orEmpty().trim()
                if (uriPath.isNotBlank()) {
                    path = if (uriPath.startsWith("/")) uriPath else "/$uriPath"
                }
                protocolHint = when {
                    uri.scheme.equals("https", true) || uri.scheme.equals("ipps", true) -> "IPPS"
                    uri.scheme.equals("http", true) || uri.scheme.equals("ipp", true) -> "IPP"
                    else -> protocolHint
                }
            }
        }

        if (host.isBlank() || host == "0.0.0.0") return null
        val discoveredResolvedIp = normalizeIpToken(printer.ip).ifBlank {
            if (isLiteralIpAddress(host)) normalizeIpToken(host) else ""
        }
        if (port <= 0) {
            port = if (protocolHint.equals("IPPS", true)) 443 else 631
        }
        if (path.isBlank()) path = "/"
        val serviceType = printer.endpointServiceType.ifBlank { "_ipp._tcp.local" }
        return IppEndpointConfig(
            host = host,
            resolvedIp = discoveredResolvedIp,
            port = port,
            path = path,
            serviceType = serviceType,
            protocolHint = protocolHint
        )
    }

    private fun sendIppPrintJob(
        printer: PrinterDevice,
        endpoint: IppEndpointConfig,
        documentName: String,
        mimeType: String,
        bytes: ByteArray,
        timeoutMs: Int,
        copies: Int = 1,
        payloadOptions: PrintPayload? = null,
        submissionId: String = nextSubmissionId("IPP_INTERNAL"),
        onProgress: ((Long, Long) -> Unit)? = null
    ): RustNetBridge.IppOperationResult {
        val safeCopies = sanitizeCopies(copies)
        val ippJobOptions = payloadOptions?.toIppJobOptions() ?: RustNetBridge.IppJobOptions()
        val copiesSupport = if (safeCopies > 1) {
            resolveIppCopiesSupport(
                printer = printer,
                endpoint = endpoint,
                requestedCopies = safeCopies,
                timeoutMs = timeoutMs.coerceAtLeast(2500),
                submissionId = submissionId
            )
        } else {
            null
        }
        val effectiveCopies = when {
            safeCopies <= 1 -> 1
            copiesSupport?.reported == true && !copiesSupport.supportsRequestedCopies -> 1
            else -> safeCopies
        }
        if (copiesSupport != null) {
            logPipeline(
                submissionId,
                "copies capability check requested=$safeCopies supportsRequested=${copiesSupport.supportsRequestedCopies} reported=${copiesSupport.reported} maxSupported=${copiesSupport.maxSupportedCopies?.toString() ?: "-"} raw=${copiesSupport.rawValues.joinToString(",").ifBlank { "-" }}"
            )
            persistIppCopiesCapability(printer, copiesSupport, submissionId)
        }
        if (effectiveCopies != safeCopies) {
            logPipeline(
                submissionId,
                "copies adjusted requested=$safeCopies effective=$effectiveCopies reason=endpoint_did_not_report_support_for_requested_copies"
            )
        }
        val documentHash = sha1Hex(bytes)
        val nativeCallKey = listOf(
            printer.id,
            endpoint.host.lowercase(Locale.US),
            endpoint.port.toString(),
            endpoint.path,
            mimeType.lowercase(Locale.US),
            effectiveCopies.toString(),
            documentName.trim(),
            documentHash
        ).joinToString("|")

        val now = System.currentTimeMillis()
        synchronized(nativeIppGuardLock) {
            trimRecentNativeIppSubmissions(now)
            if (nativeCallKey in activeNativeIppSubmissionKeys) {
                logPipeline(
                    submissionId,
                    "native call blocked reason=active_duplicate key=${nativeCallKey.take(96)}"
                )
                return createIppBridgeFailureResult(
                    operationName = "Print-Job",
                    endpoint = endpoint,
                    attemptedHost = endpoint.host,
                    classification = baseIppClassification(endpoint),
                    reason = "Duplicate native IPP Print-Job blocked: active submission for same job payload.",
                    traceRequestId = submissionId
                )
            }
            val recentSuccessAt = recentNativeIppSuccessAt[nativeCallKey]
            if (recentSuccessAt != null && (now - recentSuccessAt) < nativeIppDuplicateWindowMs) {
                logPipeline(
                    submissionId,
                    "native call blocked reason=recent_duplicate key=${nativeCallKey.take(96)} ageMs=${now - recentSuccessAt}"
                )
                return createIppBridgeFailureResult(
                    operationName = "Print-Job",
                    endpoint = endpoint,
                    attemptedHost = endpoint.host,
                    classification = baseIppClassification(endpoint),
                    reason = "Duplicate native IPP Print-Job blocked: identical job already submitted recently.",
                    traceRequestId = submissionId
                )
            }
            activeNativeIppSubmissionKeys += nativeCallKey
            val invocationCount = (printJobInvocationCountByTrace[submissionId] ?: 0) + 1
            printJobInvocationCountByTrace[submissionId] = invocationCount
            logPipeline(
                submissionId,
                "print-job invocation counter incremented count=$invocationCount"
            )
        }

        var success = false
        onProgress?.invoke(0L, bytes.size.toLong())
        val startedAt = System.currentTimeMillis()
        logPipeline(
            submissionId,
            "native bridge call start operation=Print-Job requestId=$submissionId printer=${printer.id} host=${endpoint.host} resolvedIp=${endpoint.resolvedIp.ifBlank { "-" }} port=${endpoint.port} path=${endpoint.path} requestedCopies=$safeCopies effectiveCopies=$effectiveCopies documentHash=${documentHash.take(12)}"
        )
        val result = try {
            runIppOperationWithEndpointFallback(
                printer = printer,
                endpoint = endpoint,
                operationName = "Print-Job",
                timeoutMs = timeoutMs.coerceAtLeast(2500),
                bridgeFailureClassification = baseIppClassification(endpoint),
                traceRequestId = submissionId
            ) { rustEndpoint, timeout ->
                RustNetBridge.ippPrintJob(
                    endpoint = rustEndpoint,
                    documentName = documentName,
                    mimeType = mimeType,
                    copies = effectiveCopies,
                    jobOptions = ippJobOptions,
                    payload = bytes,
                    timeoutMs = timeout,
                    requestTraceId = submissionId
                )
            }
        } finally {
            synchronized(nativeIppGuardLock) {
                activeNativeIppSubmissionKeys -= nativeCallKey
            }
        }
        var finalResult = result
        if (safeCopies > 1 && effectiveCopies == 1 && result.ok) {
            finalResult = result.copy(
                reason = buildString {
                    append(result.reason.ifBlank { "Print-Job accepted." })
                    append(" Requested copies=$safeCopies but endpoint did not confirm support; submitted with copies=1.")
                }
            )
        }
        success = finalResult.ok
        onProgress?.invoke(bytes.size.toLong(), bytes.size.toLong())
        synchronized(nativeIppGuardLock) {
            if (success) {
                recentNativeIppSuccessAt[nativeCallKey] = System.currentTimeMillis()
                trimRecentNativeIppSubmissions(System.currentTimeMillis())
            }
            printJobInvocationCountByTrace.remove(submissionId)
        }
        logPipeline(
            submissionId,
            "native bridge call finish operation=Print-Job requestId=$submissionId rustTraceId=${finalResult.traceRequestId.ifBlank { "-" }} ok=${finalResult.ok} classification=${finalResult.classification} endpoint=${finalResult.endpointUrl.ifBlank { "${finalResult.host}:${finalResult.port}${finalResult.path}" }} http=${finalResult.httpStatus} ipp=${finalResult.ippStatusCode}:${finalResult.ippStatusText} requestIdNative=${finalResult.requestId} attrs(copies=${finalResult.requestHasCopies},mediaSource=${finalResult.requestHasMediaSource},sides=${finalResult.requestHasSides},colorMode=${finalResult.requestHasPrintColorMode},quality=${finalResult.requestHasPrintQuality},scaling=${finalResult.requestHasPrintScaling},pageRanges=${finalResult.requestHasPageRanges}) requestedCopiesEncoded=${finalResult.requestedCopies} copiesSupportedReported=${finalResult.copiesSupportedReported} copiesSupportedValues=${finalResult.copiesSupportedValues.ifBlank { "-" }} httpPostCount=${finalResult.httpPostCount} durationMs=${System.currentTimeMillis() - startedAt}"
        )
        return finalResult
    }

    private fun resolveIppCopiesSupport(
        printer: PrinterDevice,
        endpoint: IppEndpointConfig,
        requestedCopies: Int,
        timeoutMs: Int,
        submissionId: String
    ): CopiesSupportInfo {
        val diagnostic = runIppOperationWithEndpointFallback(
            printer = printer,
            endpoint = endpoint,
            operationName = "Get-Printer-Attributes",
            timeoutMs = timeoutMs,
            bridgeFailureClassification = baseIppClassification(endpoint),
            traceRequestId = submissionId
        ) { rustEndpoint, timeout ->
            RustNetBridge.ippGetPrinterAttributes(
                endpoint = rustEndpoint,
                timeoutMs = timeout,
                requestTraceId = submissionId
            )
        }
        val copiesValues = diagnostic.attributes
            .filter { it.name.equals("copies-supported", true) }
            .map { it.value.trim() }
            .filter { it.isNotBlank() }
        val maxSupported = copiesValues.mapNotNull { parseCopiesSupportedMax(it) }.maxOrNull()
        val supportsRequested = when {
            copiesValues.isEmpty() -> false
            maxSupported != null -> requestedCopies <= maxSupported
            else -> copiesValues.any { value ->
                value.equals("true", true) ||
                    value.equals("yes", true) ||
                    value.equals("supported", true)
            }
        }
        return CopiesSupportInfo(
            reported = copiesValues.isNotEmpty(),
            supportsRequestedCopies = supportsRequested,
            maxSupportedCopies = maxSupported,
            rawValues = copiesValues
        )
    }

    private fun parseCopiesSupportedMax(raw: String): Int? {
        val token = raw.trim()
        if (token.isBlank()) return null
        if ('-' in token) {
            return token.substringAfter('-').trim().toIntOrNull()
        }
        if (',' in token) {
            return token.split(',').mapNotNull { it.trim().toIntOrNull() }.maxOrNull()
        }
        return token.toIntOrNull()
    }

    private fun mergeCapabilitiesWithIppCopies(
        baseCapabilities: String,
        ippDiagnostic: RustNetBridge.IppOperationResult?
    ): String {
        val copiesValues = ippDiagnostic?.attributes
            ?.filter { it.name.equals("copies-supported", true) }
            ?.map { it.value.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        if (copiesValues.isEmpty()) return baseCapabilities
        val maxCopies = copiesValues.mapNotNull { parseCopiesSupportedMax(it) }.maxOrNull()
        val obj = runCatching {
            if (baseCapabilities.isBlank()) JSONObject() else JSONObject(baseCapabilities)
        }.getOrElse { JSONObject() }
        obj.put("ippCopiesSupported", true)
        obj.put("ippCopiesSupportedRaw", copiesValues.joinToString(","))
        if (maxCopies != null) obj.put("ippCopiesSupportedMax", maxCopies)
        return obj.toString()
    }

    private fun persistIppCopiesCapability(
        printer: PrinterDevice,
        info: CopiesSupportInfo,
        submissionId: String
    ) {
        if (!info.reported) return
        runCatching {
            runBlocking {
                val latest = printerDao.getById(printer.id) ?: printer
                val capabilities = runCatching {
                    if (latest.capabilitiesJson.isBlank()) JSONObject() else JSONObject(latest.capabilitiesJson)
                }.getOrElse { JSONObject() }
                capabilities.put("ippCopiesSupported", true)
                capabilities.put("ippCopiesSupportedRaw", info.rawValues.joinToString(","))
                if (info.maxSupportedCopies != null) {
                    capabilities.put("ippCopiesSupportedMax", info.maxSupportedCopies)
                }
                printerDao.upsert(latest.copy(capabilitiesJson = capabilities.toString()))
            }
        }.onFailure { error ->
            logPipeline(
                submissionId,
                "copies capability persistence failed error=${error.message ?: error.javaClass.simpleName}"
            )
        }
    }

    private fun runIppOperationWithEndpointFallback(
        printer: PrinterDevice,
        endpoint: IppEndpointConfig,
        operationName: String,
        timeoutMs: Int,
        bridgeFailureClassification: String = baseIppClassification(endpoint),
        traceRequestId: String = "",
        operation: (RustNetBridge.IppEndpoint, Int) -> RustNetBridge.IppOperationResult
    ): RustNetBridge.IppOperationResult {
        val traceId = traceRequestId.ifBlank { nextSubmissionId("IPP_RUNTIME") }
        val plan = buildIppEndpointPlan(printer, endpoint)
        android.util.Log.i(
            "PrinterRepository",
            "[${traceId}] IPP $operationName discovery endpoint: host=${plan.discoveredHost.ifBlank { "-" }}, resolvedIp=${plan.discoveredResolvedIp.ifBlank { "-" }}, port=${plan.port}, path=${plan.path}, serviceType=${plan.serviceType.ifBlank { "-" }}, protocol=${plan.protocolHint.ifBlank { "-" }}"
        )
        if (plan.hostnameResolutionFailed) {
            android.util.Log.w(
                "PrinterRepository",
                "[${traceId}] IPP $operationName hostname resolution failed for ${plan.discoveredHost}: ${plan.hostnameResolutionError}"
            )
        } else if (plan.hostnameResolvedIp.isNotBlank()) {
            android.util.Log.i(
                "PrinterRepository",
                "[${traceId}] IPP $operationName hostname resolved: ${plan.discoveredHost} -> ${plan.hostnameResolvedIp}"
            )
        }
        if (plan.candidates.isEmpty()) {
            val noCandidateReason = buildString {
                append("No usable endpoint candidates")
                append(" (host=${plan.discoveredHost.ifBlank { "-" }}, resolvedIp=${plan.discoveredResolvedIp.ifBlank { "-" }}, port=${plan.port}, path=${plan.path})")
                if (plan.hostnameResolutionFailed) {
                    append("; hostname resolution failed: ${plan.hostnameResolutionError}")
                }
            }
            return createIppBridgeFailureResult(
                operationName = operationName,
                endpoint = endpoint,
                attemptedHost = endpoint.host,
                classification = bridgeFailureClassification,
                reason = noCandidateReason,
                traceRequestId = traceId
            )
        }

        var lastFailure: RustNetBridge.IppOperationResult? = null
        val failureSummaries = mutableListOf<String>()
        val candidatePlan = if (operationName.equals("Print-Job", ignoreCase = true)) {
            plan.candidates.take(1)
        } else {
            plan.candidates
        }
        if (operationName.equals("Print-Job", ignoreCase = true) && plan.candidates.size > candidatePlan.size) {
            android.util.Log.i(
                "PrinterRepository",
                "[${traceId}] IPP Print-Job retry/fallback decision: disabled secondary endpoint attempts to enforce single-submit semantics"
            )
        }

        candidatePlan.forEachIndexed { index, candidate ->
            val ipFallbackUsed = candidate.source == "discovery-ip" &&
                plan.discoveredHost.isNotBlank() &&
                !candidate.host.equals(plan.discoveredHost, ignoreCase = true)
            val rustEndpoint = RustNetBridge.IppEndpoint(
                host = candidate.host,
                port = endpoint.port,
                path = endpoint.path,
                serviceType = endpoint.serviceType,
                protocolHint = endpoint.protocolHint
            )
            android.util.Log.i(
                "PrinterRepository",
                "[${traceId}] IPP $operationName attempt ${index + 1}/${candidatePlan.size}: host=${rustEndpoint.host}, port=${rustEndpoint.port}, path=${rustEndpoint.path}, source=${candidate.source}, ipFallbackUsed=$ipFallbackUsed"
            )

            val result = runCatching {
                operation(rustEndpoint, timeoutMs.coerceAtLeast(2500))
            }.getOrElse { error ->
                createIppBridgeFailureResult(
                    operationName = operationName,
                    endpoint = endpoint,
                    attemptedHost = candidate.host,
                    classification = bridgeFailureClassification,
                    reason = "Rust $operationName bridge failed: ${error.message}",
                    error = error.message ?: "Unknown bridge error",
                    traceRequestId = traceId
                )
            }

            if (result.ok) {
                android.util.Log.i(
                    "PrinterRepository",
                    "[${traceId}] IPP $operationName success endpoint used: host=${result.host.ifBlank { rustEndpoint.host }}, port=${result.port.takeIf { it > 0 } ?: rustEndpoint.port}, path=${result.path.ifBlank { rustEndpoint.path }}, source=${candidate.source}, ipFallbackUsed=$ipFallbackUsed"
                )
                return result
            }

            val failureText = result.error.ifBlank { result.reason.ifBlank { "Unknown failure" } }
            failureSummaries += "host=${candidate.host},source=${candidate.source},error=$failureText"
            lastFailure = result
            android.util.Log.w(
                "PrinterRepository",
                "[${traceId}] IPP $operationName failed on host=${candidate.host}, source=${candidate.source}, reason=${result.reason.ifBlank { "-" }}, error=${result.error.ifBlank { "-" }}"
            )

            val mayRetryAnotherCandidate = if (!operationName.equals("Print-Job", ignoreCase = true)) {
                true
            } else {
                // Print-Job is side-effectful. If endpoint was reached, avoid another candidate submission.
                !result.tcpReachable &&
                    result.httpStatus <= 0 &&
                    result.requestId <= 0 &&
                    result.ippStatusCode < 0
            }
            if (!mayRetryAnotherCandidate) {
                return result.copy(
                    reason = buildString {
                        append(result.reason.ifBlank { "Print-Job failed." })
                        append(" Additional endpoint attempts were skipped to avoid duplicate print submission.")
                    },
                    error = result.error.ifBlank { result.reason }
                )
            }
        }

        val attemptsSummary = failureSummaries.joinToString(" | ")
        val failure = lastFailure ?: createIppBridgeFailureResult(
            operationName = operationName,
            endpoint = endpoint,
            attemptedHost = endpoint.host,
            classification = bridgeFailureClassification,
            reason = "IPP $operationName failed without any execution details.",
            traceRequestId = traceId
        )
        val combinedReason = buildString {
            append(failure.reason.ifBlank { "IPP $operationName failed." })
            if (attemptsSummary.isNotBlank()) {
                append(" Attempted endpoints: $attemptsSummary")
            }
            if (plan.hostnameResolutionFailed) {
                append(" Hostname resolution failed: ${plan.hostnameResolutionError}")
            }
        }
        return failure.copy(
            reason = combinedReason,
            error = failure.error.ifBlank { combinedReason }
        )
    }

    private fun buildIppEndpointPlan(printer: PrinterDevice, endpoint: IppEndpointConfig): IppEndpointPlan {
        val discoveredHost = normalizeHostToken(endpoint.host)
        val discoveredResolvedIp = normalizeIpToken(endpoint.resolvedIp).ifBlank { normalizeIpToken(printer.ip) }
        val candidates = mutableListOf<IppEndpointCandidate>()

        if (discoveredResolvedIp.isNotBlank()) {
            candidates += IppEndpointCandidate(host = discoveredResolvedIp, source = "discovery-ip")
        }

        var hostnameResolutionFailed = false
        var hostnameResolutionError = ""
        var hostnameResolvedIp = ""
        if (discoveredHost.isNotBlank()) {
            if (isLiteralIpAddress(discoveredHost)) {
                val literal = normalizeIpToken(discoveredHost).ifBlank { discoveredHost }
                candidates += IppEndpointCandidate(host = literal, source = "discovered-host-ip")
            } else {
                val resolved = runCatching {
                    InetAddress.getByName(discoveredHost).hostAddress.orEmpty().substringBefore('%')
                }.getOrElse { error ->
                    hostnameResolutionFailed = true
                    hostnameResolutionError = error.message ?: error.javaClass.simpleName
                    ""
                }
                if (resolved.isNotBlank()) {
                    hostnameResolvedIp = resolved
                    candidates += IppEndpointCandidate(host = resolved, source = "hostname-resolved-ip")
                    // Hostname is only attempted when it remains resolvable at runtime.
                    candidates += IppEndpointCandidate(host = discoveredHost, source = "hostname-direct")
                }
            }
        }

        val uniqueCandidates = linkedMapOf<String, IppEndpointCandidate>()
        candidates.forEach { candidate ->
            val key = normalizeHostToken(candidate.host).lowercase(Locale.US)
            if (key.isNotBlank() && !uniqueCandidates.containsKey(key)) {
                uniqueCandidates[key] = candidate.copy(host = normalizeHostToken(candidate.host))
            }
        }

        return IppEndpointPlan(
            discoveredHost = discoveredHost,
            discoveredResolvedIp = discoveredResolvedIp,
            port = endpoint.port,
            path = endpoint.path,
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            candidates = uniqueCandidates.values.toList(),
            hostnameResolutionFailed = hostnameResolutionFailed,
            hostnameResolutionError = hostnameResolutionError,
            hostnameResolvedIp = hostnameResolvedIp
        )
    }

    private fun createIppBridgeFailureResult(
        operationName: String,
        endpoint: IppEndpointConfig,
        attemptedHost: String,
        classification: String,
        reason: String,
        error: String = "",
        traceRequestId: String = ""
    ): RustNetBridge.IppOperationResult {
        return RustNetBridge.IppOperationResult(
            ok = false,
            operation = operationName,
            traceRequestId = traceRequestId,
            classification = classification,
            reason = reason,
            scheme = "",
            host = attemptedHost,
            port = endpoint.port,
            path = endpoint.path,
            endpointUrl = "",
            printerUri = "",
            serviceType = endpoint.serviceType,
            protocolHint = endpoint.protocolHint,
            httpStatus = 0,
            ippStatusCode = -1,
            ippStatusText = "",
            requestId = 0,
            tcpReachable = false,
            httpPostCount = 0,
            requestHasCopies = false,
            requestHasMediaSource = false,
            requestHasSides = false,
            requestHasPrintColorMode = false,
            requestHasPrintQuality = false,
            requestHasPrintScaling = false,
            requestHasPageRanges = false,
            requestedCopies = 0,
            copiesSupportedReported = false,
            copiesSupportedValues = "",
            attributes = emptyList(),
            jobId = -1,
            error = error.ifBlank { reason }
        )
    }

    private fun baseIppClassification(endpoint: IppEndpointConfig): String {
        return when {
            endpoint.protocolHint.equals("IPPS", true) -> "ReachableButUnconfirmed"
            endpoint.port == 631 && isStandardIppPath(endpoint.path) -> "StandardIPP"
            else -> "CustomIPP"
        }
    }

    private fun normalizeHostToken(raw: String): String {
        return raw.trim().trimStart('[').trimEnd(']').trimEnd('.')
    }

    private fun normalizeIpToken(raw: String): String {
        return normalizeHostToken(raw).substringBefore('%').takeUnless { it == "0.0.0.0" }.orEmpty()
    }

    private fun PrintPayload.toIppJobOptions(): RustNetBridge.IppJobOptions {
        val mediaKeyword = when (paperSize) {
            PaperSize.A4 -> "iso_a4_210x297mm"
            PaperSize.LETTER -> "na_letter_8.5x11in"
            PaperSize.LEGAL -> "na_legal_8.5x14in"
            PaperSize.A5 -> "iso_a5_148x210mm"
        }
        val mediaSourceKeyword = when (paperSource) {
            PaperSource.TRAY1 -> "tray-1"
            PaperSource.TRAY2 -> "tray-2"
            PaperSource.MP -> "manual"
            PaperSource.AUTO -> ""
        }
        val sidesKeyword = when (duplexMode) {
            DuplexMode.SIMPLEX -> "one-sided"
            DuplexMode.DUPLEX_LONG -> "two-sided-long-edge"
            DuplexMode.DUPLEX_SHORT -> "two-sided-short-edge"
            DuplexMode.AUTO -> ""
        }
        val colorKeyword = when (colorMode) {
            ColorMode.MONO -> "monochrome"
            ColorMode.COLOR -> "color"
            ColorMode.AUTO -> ""
        }
        val qualityEnum = when (quality) {
            PrintQuality.DRAFT -> 3
            PrintQuality.NORMAL -> 4
            PrintQuality.HIGH -> 5
        }
        val scalingKeyword = when (scalingMode.trim().lowercase(Locale.US)) {
            "fit to page", "fit", "auto" -> "auto"
            "fill" -> "fill"
            "actual size", "actual", "none" -> "none"
            else -> ""
        }
        return RustNetBridge.IppJobOptions(
            media = mediaKeyword,
            mediaSource = mediaSourceKeyword,
            sides = sidesKeyword,
            printColorMode = colorKeyword,
            printQuality = qualityEnum,
            printScaling = scalingKeyword,
            pageRange = pageRange.trim(),
            marginsPreset = margins.trim()
        )
    }

    private fun isLiteralIpAddress(raw: String): Boolean {
        val token = normalizeHostToken(raw)
        if (token.isBlank()) return false
        val ipv4Pattern = Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$")
        if (ipv4Pattern.matches(token)) return true
        if (!token.contains(':')) return false
        return token.all { it.isDigit() || it in "abcdefABCDEF:." }
    }

    private fun isStandardIppPath(path: String): Boolean {
        val token = path.trim().ifBlank { "/" }.lowercase(Locale.US)
        return token == "/" ||
            token == "/ipp/print" ||
            token == "/ipp/printer" ||
            token == "/printers" ||
            token == "/printers/"
    }

    private fun guessMimeType(name: String, bytes: ByteArray): String {
        if (bytes.size >= 4 &&
            bytes[0] == 0x25.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x44.toByte() &&
            bytes[3] == 0x46.toByte()
        ) {
            return "application/pdf"
        }
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            return "image/png"
        }
        if (bytes.size >= 3 &&
            bytes[0] == 0xFF.toByte() &&
            bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        ) {
            return "image/jpeg"
        }
        val lower = name.trim().lowercase(Locale.US)
        return when {
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".txt") -> "text/plain"
            lower.endsWith(".ps") -> "application/postscript"
            else -> "application/octet-stream"
        }
    }

    private fun resolveQuickPrinter(printers: List<PrinterDevice>, settings: AppSettings): PrinterDevice? {
        return printers.firstOrNull { it.id == settings.lastPrinterId }
            ?: printers.firstOrNull { it.isDefault }
            ?: printers.firstOrNull { it.isFavorite }
            ?: printers.firstOrNull()
    }

    private fun extractBluetoothAddress(printer: PrinterDevice): String {
        val raw = listOf(printer.connectionAddress, printer.ip, printer.hostName, printer.notes).joinToString(" ")
        val regex = Regex("([0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2}:[0-9A-Fa-f]{2})")
        return regex.find(raw)?.groupValues?.getOrNull(1) ?: error("Bluetooth address is missing for printer ${printer.customName.ifBlank { printer.name }}")
    }

    private fun isUsbPrinter(printer: PrinterDevice): Boolean {
        return printer.connectionType.contains("USB", true) || printer.discoveryChannels.contains("USB", true)
    }

    private fun extractUsbTarget(printer: PrinterDevice): UsbTarget? {
        val raw = listOf(printer.connectionAddress, printer.notes, printer.lastStatusDetails).joinToString(" ")
        val match = Regex("usb:(\\d+):(\\d+):(\\d+)").find(raw) ?: return null
        return UsbTarget(
            vendorId = match.groupValues[1].toIntOrNull() ?: return null,
            productId = match.groupValues[2].toIntOrNull() ?: return null,
            deviceId = match.groupValues[3].toIntOrNull()
        )
    }

    private data class UsbTarget(
        val vendorId: Int,
        val productId: Int,
        val deviceId: Int?
    )

    private fun guessFileName(uri: Uri, index: Int): String {
        return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "file_${index + 1}"
    }

    private fun guessPageCount(name: String, bytes: ByteArray): Int {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".pdf") -> Regex("/Type\\s*/Page[^s]").findAll(bytes.toString(Charsets.ISO_8859_1)).count().coerceAtLeast(1)
            lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".webp") -> 1
            else -> 1
        }
    }

    private fun deriveStatus(pingOk: Boolean, responseMs: Long, ports: String): String {
        return when {
            pingOk || ports.isNotBlank() -> {
                if (responseMs > 1500) PrinterOnlineState.DEGRADED.name else PrinterOnlineState.ONLINE.name
            }
            else -> PrinterOnlineState.NOT_REPORTED.name
        }
    }

    private fun deriveServiceSummary(openPorts: List<Int>): String {
        return when {
            openPorts.containsAll(listOf(9100, 631)) -> "Print + IPP"
            9100 in openPorts -> "Print only"
            631 in openPorts -> "IPP print"
            515 in openPorts -> "LPD print"
            80 in openPorts || 443 in openPorts -> "Web only"
            else -> "Unknown device"
        }
    }

    private fun deriveDeviceKind(printer: PrinterDevice): String {
        val hasPrint = printer.rawSupported || printer.ippSupported || printer.lpdSupported
        val hasWeb = printer.webSupported
        val text = listOf(printer.brandHint, printer.modelHint, printer.capabilitiesJson, printer.webTitle, printer.webServer).joinToString(" ")
        return when {
            hasPrint && hasWeb && text.contains("scan", true) -> "Multi-function printer"
            hasPrint && hasWeb -> "Network printer"
            hasPrint -> "Print only"
            hasWeb -> "Web only"
            else -> "Unknown device"
        }
    }

    private fun deriveConnectionType(printer: PrinterDevice): String {
        val text = listOf(printer.mdnsName, printer.hostName, printer.brandHint, printer.modelHint, printer.capabilitiesJson).joinToString(" ")
        return when {
            text.contains("wifi", true) || text.contains("wireless", true) || text.contains("wlan", true) -> "Wi-Fi"
            printer.mdnsName.isNotBlank() || printer.hostName.isNotBlank() -> "Ethernet"
            else -> "Manual"
        }
    }

    private fun inferTonerStatus(details: List<String>, capabilities: String): String {
        val textBlock = (details + capabilities).joinToString(" ")
        return when {
            textBlock.contains("low toner", true) -> "Low"
            textBlock.contains("toner", true) -> "OK"
            else -> "Unknown"
        }
    }

    private fun inferPaperStatus(details: List<String>, capabilities: String): String {
        val textBlock = (details + capabilities).joinToString(" ")
        return when {
            textBlock.contains("out of paper", true) || textBlock.contains("paper empty", true) -> "Empty"
            textBlock.contains("paper", true) -> "OK"
            else -> "Unknown"
        }
    }

    private fun deriveVendorProfile(printer: PrinterDevice): String {
        val text = listOf(printer.brandHint, printer.modelHint, printer.capabilitiesJson).joinToString(" ")
        return when {
            text.contains("HP", true) -> "HP Network Printer"
            text.contains("Brother", true) -> "Brother Office Printer"
            text.contains("Canon", true) -> "Canon Color Printer"
            text.contains("Samsung", true) -> "Samsung Legacy Printer"
            else -> "Generic Network Printer"
        }
    }

    private fun buildCompatibilityNotes(printer: PrinterDevice): String {
        return when {
            printer.ippSupported && printer.rawSupported -> "IPP Ã˜Â£Ã™Ë†Ã™â€žÃ™â€¹Ã˜Â§ Ã˜Â«Ã™â€¦ RAW Ã™Æ’Ã˜Â®Ã˜Â·Ã˜Â© Ã˜Â¨Ã˜Â¯Ã™Å Ã™â€žÃ˜Â©"
            printer.rawSupported -> "Ã˜Â§Ã™â€žÃ˜Â·Ã˜Â¨Ã˜Â§Ã˜Â¹Ã˜Â© Ã˜Â§Ã™â€žÃ™â€¦Ã˜Â¨Ã˜Â§Ã˜Â´Ã˜Â±Ã˜Â© Ã˜Â¹Ã˜Â¨Ã˜Â± RAW Ã™â€¦Ã˜Â³Ã˜ÂªÃ™â€šÃ˜Â±Ã˜Â© Ã™â€žÃ™â€¡Ã˜Â°Ã˜Â§ Ã˜Â§Ã™â€žÃ˜Â¬Ã™â€¡Ã˜Â§Ã˜Â²"
            printer.lpdSupported -> "Ã˜Â§Ã˜Â³Ã˜ÂªÃ˜Â®Ã˜Â¯Ã™â€¦ LPD Ã˜Â¹Ã™â€ Ã˜Â¯ Ã™ÂÃ˜Â´Ã™â€ž RAW/IPP"
            else -> "Ã˜ÂªÃ™â€¦ Ã˜Â­Ã™ÂÃ˜Â¸ Ã˜Â§Ã™â€žÃ˜Â¬Ã™â€¡Ã˜Â§Ã˜Â² Ã™â€žÃ™Æ’Ã™â€  Ã˜Â¨Ã˜Â±Ã™Ë†Ã˜ÂªÃ™Ë†Ã™Æ’Ã™Ë†Ã™â€žÃ˜Â§Ã˜Âª Ã˜Â§Ã™â€žÃ˜Â·Ã˜Â¨Ã˜Â§Ã˜Â¹Ã˜Â© Ã™â€¦Ã˜Â§ Ã˜Â²Ã˜Â§Ã™â€žÃ˜Âª Ã˜ÂªÃ˜Â­Ã˜ÂªÃ˜Â§Ã˜Â¬ Ã˜ÂªÃ˜Â­Ã™â€šÃ™â€š"
        }
    }

    private fun buildSmartRecommendation(printer: PrinterDevice): String {
        return when {
            printer.ippSupported && printer.responseTimeMs > 1200 && printer.rawSupported -> "Ã˜Â§Ã˜Â³Ã˜ÂªÃ˜Â®Ã˜Â¯Ã™â€¦ RAW Ã˜Â¨Ã˜Â¯Ã™â€ž IPP Ã™â€žÃ˜Â£Ã™â€  631 Ã˜Â¨Ã˜Â·Ã™Å Ã˜Â¡"
            printer.ippSupported -> "Ã˜Â§Ã˜Â¨Ã˜Â¯Ã˜Â£ Ã˜Â¨Ã™â‚¬ IPP Ã˜Â«Ã™â€¦ Ã˜Â¬Ã˜Â±Ã™â€˜Ã˜Â¨ RAW Ã˜Â¹Ã™â€ Ã˜Â¯ Ã˜Â§Ã™â€žÃ˜Â­Ã˜Â§Ã˜Â¬Ã˜Â©"
            printer.rawSupported -> "RAW Ã™â€¡Ã™Ë† Ã˜Â§Ã™â€žÃ˜Â®Ã™Å Ã˜Â§Ã˜Â± Ã˜Â§Ã™â€žÃ˜Â£Ã™â€ Ã˜Â³Ã˜Â¨ Ã™â€žÃ™â€¡Ã˜Â°Ã˜Â§ Ã˜Â§Ã™â€žÃ˜Â¬Ã™â€¡Ã˜Â§Ã˜Â²"
            printer.lpdSupported -> "Ã˜Â¬Ã˜Â±Ã™â€˜Ã˜Â¨ LPD Ã™â€žÃ™â€žÃ˜Â·Ã˜Â§Ã˜Â¨Ã˜Â¹Ã˜Â§Ã˜Âª Ã˜Â§Ã™â€žÃ™â€šÃ˜Â¯Ã™Å Ã™â€¦Ã˜Â©"
            else -> "Ã˜Â£Ã˜Â¹Ã˜Â¯ Ã™â€¦Ã˜Â²Ã˜Â§Ã™â€¦Ã™â€ Ã˜Â© Ã˜Â§Ã™â€žÃ™â€šÃ˜Â¯Ã˜Â±Ã˜Â§Ã˜Âª Ã™â€šÃ˜Â¨Ã™â€ž Ã˜Â§Ã™â€žÃ˜Â·Ã˜Â¨Ã˜Â§Ã˜Â¹Ã˜Â©"
        }
    }

    private fun updateRecentJson(current: String, value: String): String {
        val arr = runCatching { JSONArray(current) }.getOrElse { JSONArray() }
        val items = mutableListOf<String>()
        items += value
        for (i in 0 until arr.length()) {
            arr.optString(i).takeIf { it.isNotBlank() && it != value }?.let { items += it }
        }
        return JSONArray(items.take(10)).toString()
    }

    private fun String.csv() = "\"${replace("\"", "\"\"")}\""

    private fun PrinterDevice.buildPayload(copies: Int = defaultCopies): PrintPayload {
        return PrintPayload(
            protocol = safeProtocol(defaultProtocol),
            paperSource = safePaperSource(defaultPaperSource),
            copies = copies.coerceAtLeast(1),
            orientation = safeOrientation(defaultOrientation),
            paperSize = safePaperSize(defaultPaperSize),
            quality = safeQuality(defaultQuality),
            colorMode = safeColorMode(defaultColorMode),
            duplexMode = safeDuplexMode(defaultDuplexMode),
            margins = defaultMargins
        )
    }

    private fun PrinterDevice.toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("name", name)
            put("ip", ip)
            put("customName", customName)
            put("category", category)
            put("tag", tag)
            put("connectionType", connectionType)
            put("status", status)
            put("deviceKind", deviceKind)
            put("serviceSummary", serviceSummary)
            put("notes", notes)
            put("brandHint", brandHint)
            put("modelHint", modelHint)
            put("rawSupported", rawSupported)
            put("ippSupported", ippSupported)
            put("lpdSupported", lpdSupported)
            put("webSupported", webSupported)
            put("snmpSupported", snmpSupported)
            put("rawPort", rawPort)
            put("ippPort", ippPort)
            put("lpdPort", lpdPort)
            put("webPort", webPort)
            put("webUrl", webUrl)
            put("ippUrl", ippUrl)
            put("endpointHost", endpointHost)
            put("endpointPort", endpointPort)
            put("endpointPath", endpointPath)
            put("endpointServiceType", endpointServiceType)
            put("endpointProtocolGuess", endpointProtocolGuess)
            put("endpointReachability", endpointReachability)
            put("endpointClassification", endpointClassification)
            put("endpointReason", endpointReason)
            put("endpointTxtRecords", endpointTxtRecords)
            put("reachabilityTruth", reachabilityTruth)
            put("onlineTruth", onlineTruth)
            put("consumablesTruth", consumablesTruth)
            put("trayTruth", trayTruth)
            put("paperTruth", paperTruth)
            put("errorTruth", errorTruth)
            put("capabilityTruth", capabilityTruth)
            put("diagnosticsJson", diagnosticsJson)
            put("jobTrackingJson", jobTrackingJson)
            put("mdnsName", mdnsName)
            put("hostName", hostName)
            put("locationHint", locationHint)
            put("serialHint", serialHint)
            put("macHint", macHint)
            put("webTitle", webTitle)
            put("webServer", webServer)
            put("presetName", presetName)
            put("capabilitiesJson", capabilitiesJson)
            put("supportedPaperSources", supportedPaperSources)
            put("supportedPaperSizes", supportedPaperSizes)
            put("supportedQualities", supportedQualities)
            put("supportedColorModes", supportedColorModes)
            put("supportedDuplexModes", supportedDuplexModes)
            put("supportedResolutions", supportedResolutions)
            put("supportedMediaTypes", supportedMediaTypes)
            put("vendorProfile", vendorProfile)
            put("modelProfileKey", modelProfileKey)
            put("deviceImageHint", deviceImageHint)
            put("discoveryChannels", discoveryChannels)
            put("connectionAddress", connectionAddress)
            put("compatibilityNotes", compatibilityNotes)
            put("smartRecommendation", smartRecommendation)
            put("tonerStatus", tonerStatus)
            put("paperStatus", paperStatus)
            put("trayStatusJson", trayStatusJson)
            put("inkLevelsJson", inkLevelsJson)
            put("isFavorite", isFavorite)
            put("isDefault", isDefault)
            put("ignored", ignored)
            put("authRequired", authRequired)
            put("authUser", authUser)
            put("authPassword", authPassword)
            put("sensitiveLocked", sensitiveLocked)
            put("defaultProtocol", defaultProtocol)
            put("defaultPaperSource", defaultPaperSource)
            put("defaultCopies", defaultCopies)
            put("defaultOrientation", defaultOrientation)
            put("defaultPaperSize", defaultPaperSize)
            put("defaultQuality", defaultQuality)
            put("defaultColorMode", defaultColorMode)
            put("defaultDuplexMode", defaultDuplexMode)
            put("defaultMargins", defaultMargins)
            put("lastSeen", lastSeen)
            put("lastSuccessAt", lastSuccessAt)
            put("lastCapabilitiesSync", lastCapabilitiesSync)
            put("lastPingOk", lastPingOk)
            put("lastOpenPorts", lastOpenPorts)
            put("responseTimeMs", responseTimeMs)
            put("healthSummary", healthSummary)
            put("lastStatusDetails", lastStatusDetails)
        }
    }

    private fun PrintJob.toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("printerId", printerId)
            put("printerName", printerName)
            put("printerIp", printerIp)
            put("documentName", documentName)
            put("protocolUsed", protocolUsed)
            put("createdAt", createdAt)
            put("status", status)
            put("lifecycleState", lifecycleState)
            put("progressPercent", progressPercent)
            put("truthfulEstimate", truthfulEstimate)
            put("submittedAt", submittedAt)
            put("completedAt", completedAt)
            put("statusSource", statusSource)
            put("traceId", traceId)
            put("message", message)
            put("fileType", fileType)
            put("copies", copies)
            put("durationMs", durationMs)
            put("fileSizeBytes", fileSizeBytes)
            put("pageCount", pageCount)
            put("presetName", presetName)
            put("retried", retried)
            put("diagnosticLog", diagnosticLog)
            put("pageRange", pageRange)
            put("scalingMode", scalingMode)
            put("targetGroup", targetGroup)
        }
    }

    private fun AppSettings.toJson(): JSONObject {
        return JSONObject().apply {
            put("darkMode", darkMode)
            put("defaultSubnet", defaultSubnet)
            put("scanStart", scanStart)
            put("scanEnd", scanEnd)
            put("timeoutMs", timeoutMs)
            put("lanDiscoveryEnabled", lanDiscoveryEnabled)
            put("mdnsEnabled", mdnsEnabled)
            put("wifiDirectEnabled", wifiDirectEnabled)
            put("bluetoothDiscoveryEnabled", bluetoothDiscoveryEnabled)
            put("nfcDiscoveryEnabled", nfcDiscoveryEnabled)
            put("usbDiscoveryEnabled", usbDiscoveryEnabled)
            put("snmpEnabled", snmpEnabled)
            put("snmpCommunity", snmpCommunity)
            put("vendorFallbackEnabled", vendorFallbackEnabled)
            put("advancedWebFingerprint", advancedWebFingerprint)
            put("askBeforePrinting", askBeforePrinting)
            put("useLastSettings", useLastSettings)
            put("saveRecentFiles", saveRecentFiles)
            put("preferredVendorFilter", preferredVendorFilter)
            put("securityLockEnabled", securityLockEnabled)
            put("privacyLogEnabled", privacyLogEnabled)
            put("foregroundFriendlyTasks", foregroundFriendlyTasks)
            put("showDynamicCapabilities", showDynamicCapabilities)
            put("autoRotate", autoRotate)
            put("previewBeforePrint", previewBeforePrint)
            put("printFrameworkEnabled", printFrameworkEnabled)
            put("localWebServiceEnabled", localWebServiceEnabled)
            put("localWebServicePort", localWebServicePort)
            put("localWebServicePairingRequired", localWebServicePairingRequired)
            put("aiEnabled", aiEnabled)
            put("aiProviderId", aiProviderId)
            put("aiTimeoutMs", aiTimeoutMs)
            put("aiRetryCount", aiRetryCount)
            put("aiAllowRawDocumentContent", aiAllowRawDocumentContent)
            put("pdfPresetName", pdfPresetName)
            put("imagePresetName", imagePresetName)
            put("textPresetName", textPresetName)
            put("recentFilesJson", recentFilesJson)
            put("recentSettingsJson", recentSettingsJson)
            put("lastPrinterId", lastPrinterId)
            put("lastProtocol", lastProtocol)
            put("lastPaperSource", lastPaperSource)
            put("quickTextTemplate", quickTextTemplate)
            put("lastJobPrinterId", lastJobPrinterId)
            put("lastJobProtocol", lastJobProtocol)
            put("lastJobType", lastJobType)
            put("lastJobDocumentName", lastJobDocumentName)
            put("lastJobFilePath", lastJobFilePath)
        }
    }

    private fun JSONObject.toPrinter(): PrinterDevice {
        return PrinterDevice(
            id = optString("id").ifBlank { UUID.randomUUID().toString() },
            name = optString("name", "Network Printer"),
            ip = optString("ip", "0.0.0.0"),
            customName = optString("customName", ""),
            category = optString("category", "Ã˜Â¹Ã˜Â§Ã™â€¦"),
            tag = optString("tag", ""),
            connectionType = optString("connectionType", "Manual"),
            status = optString("status", "UNKNOWN"),
            deviceKind = optString("deviceKind", "Unknown device"),
            serviceSummary = optString("serviceSummary", ""),
            notes = optString("notes", ""),
            brandHint = optString("brandHint", ""),
            modelHint = optString("modelHint", ""),
            rawSupported = optBoolean("rawSupported", false),
            ippSupported = optBoolean("ippSupported", false),
            lpdSupported = optBoolean("lpdSupported", false),
            webSupported = optBoolean("webSupported", false),
            snmpSupported = optBoolean("snmpSupported", false),
            rawPort = optInt("rawPort", 9100),
            ippPort = optInt("ippPort", 631),
            lpdPort = optInt("lpdPort", 515),
            webPort = optInt("webPort", 80),
            webUrl = optString("webUrl", ""),
            ippUrl = optString("ippUrl", ""),
            endpointHost = optString("endpointHost", ""),
            endpointPort = optInt("endpointPort", 0),
            endpointPath = optString("endpointPath", ""),
            endpointServiceType = optString("endpointServiceType", ""),
            endpointProtocolGuess = optString("endpointProtocolGuess", ""),
            endpointReachability = optString("endpointReachability", "Unknown"),
            endpointClassification = optString("endpointClassification", "Unknown"),
            endpointReason = optString("endpointReason", ""),
            endpointTxtRecords = optString("endpointTxtRecords", ""),
            reachabilityTruth = optString("reachabilityTruth", "UNKNOWN"),
            onlineTruth = optString("onlineTruth", "UNKNOWN"),
            consumablesTruth = optString("consumablesTruth", "NOT_REPORTED"),
            trayTruth = optString("trayTruth", "NOT_REPORTED"),
            paperTruth = optString("paperTruth", "NOT_REPORTED"),
            errorTruth = optString("errorTruth", "NOT_REPORTED"),
            capabilityTruth = optString("capabilityTruth", "UNKNOWN"),
            diagnosticsJson = optString("diagnosticsJson", "{}"),
            jobTrackingJson = optString("jobTrackingJson", "{}"),
            mdnsName = optString("mdnsName", ""),
            hostName = optString("hostName", ""),
            locationHint = optString("locationHint", ""),
            serialHint = optString("serialHint", ""),
            macHint = optString("macHint", ""),
            webTitle = optString("webTitle", ""),
            webServer = optString("webServer", ""),
            presetName = optString("presetName", "Custom"),
            capabilitiesJson = optString("capabilitiesJson", ""),
            supportedPaperSources = optString("supportedPaperSources", ""),
            supportedPaperSizes = optString("supportedPaperSizes", ""),
            supportedQualities = optString("supportedQualities", ""),
            supportedColorModes = optString("supportedColorModes", ""),
            supportedDuplexModes = optString("supportedDuplexModes", ""),
            supportedResolutions = optString("supportedResolutions", ""),
            supportedMediaTypes = optString("supportedMediaTypes", ""),
            vendorProfile = optString("vendorProfile", "Generic"),
            modelProfileKey = optString("modelProfileKey", ""),
            deviceImageHint = optString("deviceImageHint", ""),
            discoveryChannels = optString("discoveryChannels", "LAN"),
            connectionAddress = optString("connectionAddress", ""),
            compatibilityNotes = optString("compatibilityNotes", ""),
            smartRecommendation = optString("smartRecommendation", ""),
            tonerStatus = optString("tonerStatus", "Unknown"),
            paperStatus = optString("paperStatus", "Unknown"),
            trayStatusJson = optString("trayStatusJson", "[]"),
            inkLevelsJson = optString("inkLevelsJson", "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}"),
            isFavorite = optBoolean("isFavorite", false),
            isDefault = optBoolean("isDefault", false),
            ignored = optBoolean("ignored", false),
            authRequired = optBoolean("authRequired", false),
            authUser = optString("authUser", ""),
            authPassword = optString("authPassword", ""),
            sensitiveLocked = optBoolean("sensitiveLocked", false),
            defaultProtocol = optString("defaultProtocol", PrinterProtocol.AUTO.name),
            defaultPaperSource = optString("defaultPaperSource", PaperSource.AUTO.name),
            defaultCopies = optInt("defaultCopies", 1),
            defaultOrientation = optString("defaultOrientation", PageOrientation.PORTRAIT.name),
            defaultPaperSize = optString("defaultPaperSize", PaperSize.A4.name),
            defaultQuality = optString("defaultQuality", PrintQuality.NORMAL.name),
            defaultColorMode = optString("defaultColorMode", ColorMode.AUTO.name),
            defaultDuplexMode = optString("defaultDuplexMode", DuplexMode.AUTO.name),
            defaultMargins = optString("defaultMargins", "Normal"),
            lastSeen = optLong("lastSeen", System.currentTimeMillis()),
            lastSuccessAt = optLong("lastSuccessAt", 0),
            lastCapabilitiesSync = optLong("lastCapabilitiesSync", 0),
            lastPingOk = optBoolean("lastPingOk", false),
            lastOpenPorts = optString("lastOpenPorts", ""),
            responseTimeMs = optLong("responseTimeMs", 0),
            healthSummary = optString("healthSummary", "Ã˜ÂºÃ™Å Ã˜Â± Ã™â€¦Ã˜Â¹Ã˜Â±Ã™Ë†Ã™Â"),
            lastStatusDetails = optString("lastStatusDetails", "")
        )
    }

    private fun JSONObject.toJob(): PrintJob {
        return PrintJob(
            id = optString("id").ifBlank { UUID.randomUUID().toString() },
            printerId = optString("printerId").ifBlank { null },
            printerName = optString("printerName", "Unknown Printer"),
            printerIp = optString("printerIp", "0.0.0.0"),
            documentName = optString("documentName", "Untitled"),
            protocolUsed = optString("protocolUsed", PrinterProtocol.AUTO.name),
            createdAt = optLong("createdAt", System.currentTimeMillis()),
            status = optString("status", JobStatus.PENDING.name),
            lifecycleState = optString("lifecycleState", optString("status", JobStatus.PENDING.name)),
            progressPercent = optInt("progressPercent", -1),
            truthfulEstimate = optBoolean("truthfulEstimate", false),
            submittedAt = optLong("submittedAt", 0),
            completedAt = optLong("completedAt", 0),
            statusSource = optString("statusSource", ""),
            traceId = optString("traceId", ""),
            message = optString("message", ""),
            fileType = optString("fileType", ""),
            copies = optInt("copies", 1),
            durationMs = optLong("durationMs", 0),
            fileSizeBytes = optLong("fileSizeBytes", 0),
            pageCount = optInt("pageCount", 0),
            presetName = optString("presetName", ""),
            retried = optBoolean("retried", false),
            diagnosticLog = optString("diagnosticLog", ""),
            pageRange = optString("pageRange", "All"),
            scalingMode = optString("scalingMode", "Fit to page"),
            targetGroup = optString("targetGroup", "Single")
        )
    }

    private fun JSONObject.toSettings(): AppSettings {
        return AppSettings(
            darkMode = optBoolean("darkMode", false),
            defaultSubnet = optString("defaultSubnet", "192.168.1"),
            scanStart = optInt("scanStart", 1),
            scanEnd = optInt("scanEnd", 254),
            timeoutMs = optInt("timeoutMs", 350),
            lanDiscoveryEnabled = optBoolean("lanDiscoveryEnabled", true),
            mdnsEnabled = optBoolean("mdnsEnabled", true),
            wifiDirectEnabled = optBoolean("wifiDirectEnabled", false),
            bluetoothDiscoveryEnabled = optBoolean("bluetoothDiscoveryEnabled", false),
            nfcDiscoveryEnabled = optBoolean("nfcDiscoveryEnabled", false),
            usbDiscoveryEnabled = optBoolean("usbDiscoveryEnabled", false),
            snmpEnabled = optBoolean("snmpEnabled", false),
            snmpCommunity = optString("snmpCommunity", "public"),
            vendorFallbackEnabled = optBoolean("vendorFallbackEnabled", true),
            advancedWebFingerprint = optBoolean("advancedWebFingerprint", true),
            askBeforePrinting = optBoolean("askBeforePrinting", false),
            useLastSettings = optBoolean("useLastSettings", true),
            saveRecentFiles = optBoolean("saveRecentFiles", true),
            preferredVendorFilter = optString("preferredVendorFilter", "All"),
            securityLockEnabled = optBoolean("securityLockEnabled", false),
            privacyLogEnabled = optBoolean("privacyLogEnabled", true),
            foregroundFriendlyTasks = optBoolean("foregroundFriendlyTasks", true),
            showDynamicCapabilities = optBoolean("showDynamicCapabilities", true),
            autoRotate = optBoolean("autoRotate", true),
            previewBeforePrint = optBoolean("previewBeforePrint", true),
            printFrameworkEnabled = optBoolean("printFrameworkEnabled", false),
            localWebServiceEnabled = optBoolean("localWebServiceEnabled", false),
            localWebServicePort = optInt("localWebServicePort", 18737),
            localWebServicePairingRequired = optBoolean("localWebServicePairingRequired", true),
            aiEnabled = optBoolean("aiEnabled", false),
            aiProviderId = optString("aiProviderId", "deepseek"),
            aiTimeoutMs = optInt("aiTimeoutMs", 7000),
            aiRetryCount = optInt("aiRetryCount", 1),
            aiAllowRawDocumentContent = optBoolean("aiAllowRawDocumentContent", false),
            pdfPresetName = optString("pdfPresetName", "Office Draft"),
            imagePresetName = optString("imagePresetName", "Photo"),
            textPresetName = optString("textPresetName", "Black & White"),
            recentFilesJson = optString("recentFilesJson", "[]"),
            recentSettingsJson = optString("recentSettingsJson", "[]"),
            lastPrinterId = optString("lastPrinterId").ifBlank { null },
            lastProtocol = optString("lastProtocol", PrinterProtocol.AUTO.name),
            lastPaperSource = optString("lastPaperSource", PaperSource.AUTO.name),
            quickTextTemplate = optString("quickTextTemplate", "Ã˜Â§Ã˜Â®Ã˜ÂªÃ˜Â¨Ã˜Â§Ã˜Â± Ã˜Â·Ã˜Â¨Ã˜Â§Ã˜Â¹Ã˜Â© Ã™â€¦Ã™â€  TolbaPrint"),
            lastJobPrinterId = optString("lastJobPrinterId").ifBlank { null },
            lastJobProtocol = optString("lastJobProtocol").ifBlank { null },
            lastJobType = optString("lastJobType").ifBlank { null },
            lastJobDocumentName = optString("lastJobDocumentName").ifBlank { null },
            lastJobFilePath = optString("lastJobFilePath").ifBlank { null }
        )
    }
}


