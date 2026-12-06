package com.mtolba.printerhubpro.network

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import androidx.core.content.ContextCompat
import com.mtolba.printerhubpro.core.DeviceBand
import com.mtolba.printerhubpro.core.DeviceListing
import com.mtolba.printerhubpro.core.DiscoveryFingerprint
import com.mtolba.printerhubpro.core.MacOuiTable
import com.mtolba.printerhubpro.core.PortAnswerBook
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.model.ColorMode
import com.mtolba.printerhubpro.model.DuplexMode
import com.mtolba.printerhubpro.model.PageOrientation
import com.mtolba.printerhubpro.model.PaperSize
import com.mtolba.printerhubpro.model.PaperSource
import com.mtolba.printerhubpro.model.PrintPayload
import com.mtolba.printerhubpro.model.PrintQuality
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterHealthResult
import com.mtolba.printerhubpro.nativecore.PrinterAdoption
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.UUID
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Document language of a framing transport payload (RAW 9100 / USB host / Bluetooth
 * SPP). Drives whether the PJL job prefix declares a page-description language —
 * see [PrinterNetworkTools.buildPjlPrefix].
 */
enum class DocumentLanguage {
    /** PDF stream: printers auto-detect it via the %PDF- header (ISO 32000-1). */
    PDF,

    /** Plain PCL text job: ENTER LANGUAGE=PCL + PCL tray-select prefix are correct. */
    PCL_TEXT,

    /** Unknown/octet-stream: no language declaration — interpreter auto-detection. */
    UNKNOWN
}

/**
 * Derives the [DocumentLanguage] from the raw payload bytes:
 * - "%PDF-" within the first 1024 bytes -> [DocumentLanguage.PDF] (ISO 32000-1
 *   locates the header inside that window, so a bounded sniff is spec-compliant);
 * - otherwise strictly-decodable UTF-8 containing only benign whitespace control
 *   characters -> [DocumentLanguage.PCL_TEXT] (the text send paths materialize
 *   UTF-8 text bytes);
 * - anything else (binary/octet-stream) -> [DocumentLanguage.UNKNOWN].
 */
internal fun detectDocumentLanguage(bytes: ByteArray): DocumentLanguage {
    val pdfHeader = byteArrayOf(
        '%'.code.toByte(),
        'P'.code.toByte(),
        'D'.code.toByte(),
        'F'.code.toByte(),
        '-'.code.toByte()
    )
    if (indexOfSubsequence(bytes, pdfHeader, windowEnd = minOf(bytes.size, 1024)) >= 0) {
        return DocumentLanguage.PDF
    }
    if (looksLikePlainText(bytes)) {
        return DocumentLanguage.PCL_TEXT
    }
    return DocumentLanguage.UNKNOWN
}

/**
 * Resolves a caller's explicit language request against the payload bytes:
 * [DocumentLanguage.UNKNOWN] means "derive from the bytes", so generic send paths
 * that do not know the document kind get correct framing by construction; explicit
 * PDF / PCL_TEXT values override the sniff for callers that already know the mime.
 */
internal fun resolveDocumentLanguage(language: DocumentLanguage, bytes: ByteArray): DocumentLanguage =
    if (language == DocumentLanguage.UNKNOWN) detectDocumentLanguage(bytes) else language

private fun indexOfSubsequence(data: ByteArray, needle: ByteArray, windowEnd: Int): Int {
    if (needle.isEmpty() || windowEnd < needle.size) return -1
    outer@ for (i in 0..windowEnd - needle.size) {
        for (j in needle.indices) {
            if (data[i + j] != needle[j]) continue@outer
        }
        return i
    }
    return -1
}

private const val TEXT_SNIFF_LIMIT_BYTES: Int = 64 * 1024

private fun looksLikePlainText(bytes: ByteArray): Boolean {
    if (bytes.isEmpty()) return false
    // Bounded strict decode: binary formats contain non-UTF-8 sequences or control
    // bytes well before 64 KiB, so a bounded sniff is enough and keeps framing O(1)-ish.
    val window = bytes.copyOfRange(0, minOf(bytes.size, TEXT_SNIFF_LIMIT_BYTES))
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    val text = runCatching { decoder.decode(ByteBuffer.wrap(window)).toString() }.getOrElse { return false }
    return text.none { it.isISOControl() && it !in "\t\n\u000C\r" }
}

/**
 * Spec 42.4/H9: what the LAN channel did, so the caller can tell "nothing is on this network"
 * apart from "the search stopped early" and "the search never ran".
 */
/**
 * What the sweep actually covered.
 *
 * A range derived from a network that is not a /24 is the /24 that contains the phone's address, so the
 * sweep is narrower than the network (a /16) or reaches past it (a /25). A partial scan must not read as
 * a full one, so the result carries the range and whether it was narrowed.
 */
data class SweepCoverage(
    val prefix: String,
    val startHost: Int,
    val endHost: Int,
    /** "override" | "stored" | "derived" — where the range came from. */
    val source: String,
    /** The interface the range was derived from; blank for an override or a stored range. */
    val interfaceName: String,
    val interfaceAddress: String,
    /** The interface's own prefix length (24 for a /24). 0 when the range was not derived. */
    val interfacePrefixLength: Int,
    /** The interface's network, address and mask together, e.g. "10.0.0.0/16". Blank for a user range. */
    val interfaceNetwork: String = "",
    /** True when the interface is not a /24: this sweep covers part of its network, or more than it. */
    val narrowed: Boolean
)

data class LanSweep(
    val devices: List<PrinterDevice>,
    /** The sweep did not run; nothing was scanned. */
    val refused: Boolean = false,
    /** Why it did not run: the engine's refusal code, or NO_USABLE_INTERFACE / ENGINE_UNAVAILABLE / SUBNET_CHOICE_FAILED. */
    val refusalCode: String = "",
    /** The sweep's deadline stopped it before every host in range was checked. */
    val truncated: Boolean = false,
    val hostsInRange: Int = 0,
    val hostsNotReached: Int = 0,
    /** The engine's own detail for a refusal (for NO_USABLE_INTERFACE: why there was no range). */
    val refusalDetail: String = "",
    /** What the sweep covered. Null only when no sweep ran. */
    val coverage: SweepCoverage? = null
)

/** The Compose screen's sentence for a sweep that did not run or did not cover the whole network (Arabic UI). */
fun sweepSentenceSuffix(report: LanSweep?): String {
    if (report == null) return ""
    if (report.refused) {
        val detail = report.refusalDetail.ifBlank { report.refusalCode.ifBlank { "NO_SESSION" } }
        return "\nلم يبدأ البحث ($detail)."
    }
    val parts = mutableListOf<String>()
    if (report.truncated) {
        parts += "توقف البحث قبل فحص ${report.hostsNotReached} من ${report.hostsInRange} عنوانًا؛ قد تكون بعض الطابعات غير ظاهرة."
    }
    val coverage = report.coverage
    if (coverage != null && coverage.narrowed) {
        // A /16 network is swept one /24 at a time: the sentence says which, whether or not anything
        // was found, so a partial scan never reads as "no printers on the network".
        parts += "فُحص ${coverage.prefix}.${coverage.startHost}-${coverage.endHost} فقط من شبكة /${coverage.interfacePrefixLength} على ${coverage.interfaceName}؛ قد تكون بعض الطابعات خارج هذا النطاق."
    }
    return if (parts.isEmpty()) "" else "\n" + parts.joinToString(" ")
}


object PrinterNetworkTools {
    private val bluetoothSppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val adaptivePrinterPorts: List<Int> = listOf(
        631, 9100, 9101, 9102, 9103, 515, 80, 443, 8631, 10631, 18631
    )
    /** How many hosts Kotlin probes at once. A bound on this file's own work, not a sweep rule. */
    private const val PROBE_CONCURRENCY = 8
    private val adaptiveIppPorts: Set<Int> = setOf(631, 8631, 10631, 18631)
    private val adaptiveRawPorts: Set<Int> = setOf(9100, 9101, 9102, 9103)

    internal fun candidatePrinterPorts(hintedPort: Int = 0): List<Int> =
        (adaptivePrinterPorts + listOfNotNull(hintedPort.takeIf { it > 0 })).distinct()

    private fun detectOpenPrinterPorts(host: String, timeoutMs: Int, hintedPort: Int = 0): PortScan {
        val safeTimeout = timeoutMs.coerceAtLeast(150)
        return PortScan.of(
            candidatePrinterPorts(hintedPort).map { port -> port to isPortOpenAnswer(host, port, safeTimeout) }
        )
    }

    /**
     * Spec 3.3: which protocol a set of listening ports *suggests*. This is a prior that
     * decides what the read-only probe asks first. It is never published as support for a
     * protocol: a port that accepts a connection has proved nothing about what it speaks.
     */
    internal fun portPriorProtocol(openPorts: List<Int>, hintedProtocol: String = "UNKNOWN"): String {
        if (hintedProtocol != "UNKNOWN") return hintedProtocol
        return when {
            openPorts.any { it in adaptiveIppPorts } -> "IPP"
            openPorts.any { it in adaptiveRawPorts } -> "RAW"
            openPorts.any { it == 515 } -> "LPD"
            else -> "UNKNOWN"
        }
    }

    /**
     * The answer to "is anything listening there?", in three states rather than two.
     *
     * [Open] and [Closed] are facts about the device. [EngineFailed] is a fact about us: the
     * engine is not loaded, or the call threw. Collapsing that third state into [Closed] is what
     * let a working printer disappear from a scan with nothing written anywhere, because "the
     * printer did not answer" and "the app could not ask" are different sentences and the app
     * was printing the first while meaning the second. Every reader that records evidence,
     * decides a retry, or reads a fingerprint uses this type; the boolean wrappers below are for
     * callers that only ask "did anything answer" and never record the answer as a fact.
     *
     * This is the pattern the rest of the app already uses for a failed call - health()'s
     * "Health check failed" branch, ArpTableReader's readable=false with a reason, SnmpV3Client's
     * reason field, scanPlan's named ENGINE_UNAVAILABLE / ENTRY_MISSING - and the two-state
     * booleans here were the exception.
     */
    sealed class PortAnswer {
        object Open : PortAnswer()
        object Closed : PortAnswer()
        data class EngineFailed(val reason: String) : PortAnswer()
    }

    /**
     * What one port sweep learned, and how much of it we were able to ask for. An empty [open]
     * with a non-empty [engineFailures] is not the same evidence as an empty [open] alone, which
     * is why this is a value and not a list.
     */
    internal data class PortScan(
        val open: List<Int>,
        val asked: Int,
        val engineFailures: List<String>
    ) {
        val engineFailed: Boolean get() = engineFailures.isNotEmpty()
        val firstFailure: String get() = engineFailures.firstOrNull().orEmpty()

        companion object {
            /** Folds per-port answers. Pure, so the third state can be tested without a socket. */
            fun of(answers: List<Pair<Int, PortAnswer>>): PortScan = PortScan(
                open = answers.filter { it.second is PortAnswer.Open }.map { it.first },
                asked = answers.size,
                engineFailures = answers.mapNotNull { (it.second as? PortAnswer.EngineFailed)?.reason }
            )
        }
    }

    /** The three-state form. [isPortOpen] is the lossy wrapper and is not evidence. */
    fun isPortOpenAnswer(host: String, port: Int, timeoutMs: Int = 350): PortAnswer {
        if (host.isBlank() || port !in 1..65535) return PortAnswer.Closed
        if (!RustNetBridge.isRuntimeLoaded()) return PortAnswer.EngineFailed("ENGINE_UNAVAILABLE")
        return runCatching {
            val probe = RustNetBridge.tcpProbe(
                host = host,
                port = port,
                timeoutMs = timeoutMs.coerceAtLeast(150)
            )
            if (probe.portOpen) PortAnswer.Open else PortAnswer.Closed
        }.getOrElse { error ->
            PortAnswer.EngineFailed(error.message.orEmpty().ifBlank { error.javaClass.simpleName })
        }
    }

    /** The three-state form. [ping] is the lossy wrapper and is not evidence. */
    fun pingAnswer(host: String, timeoutMs: Int = 700): PortAnswer {
        if (host.isBlank()) return PortAnswer.Closed
        if (!RustNetBridge.isRuntimeLoaded()) return PortAnswer.EngineFailed("ENGINE_UNAVAILABLE")
        val safeTimeout = timeoutMs.coerceAtLeast(200)
        var failure = ""
        for (port in candidatePrinterPorts()) {
            val answer = runCatching {
                RustNetBridge.tcpProbe(host = host, port = port, timeoutMs = safeTimeout).reachable
            }.fold(
                onSuccess = { reachable -> if (reachable) PortAnswer.Open else PortAnswer.Closed },
                onFailure = { error -> PortAnswer.EngineFailed(error.message.orEmpty().ifBlank { error.javaClass.simpleName }) }
            )
            when (answer) {
                PortAnswer.Open -> return PortAnswer.Open
                is PortAnswer.EngineFailed -> if (failure.isBlank()) failure = answer.reason
                PortAnswer.Closed -> Unit
            }
        }
        return if (failure.isBlank()) PortAnswer.Closed else PortAnswer.EngineFailed(failure)
    }

    fun ping(host: String, timeoutMs: Int = 700): Boolean = pingAnswer(host, timeoutMs) is PortAnswer.Open

    fun isPortOpen(host: String, port: Int, timeoutMs: Int = 350): Boolean =
        isPortOpenAnswer(host, port, timeoutMs) is PortAnswer.Open

    fun reverseDns(host: String): String {
        val target = host.trim()
        if (target.isBlank()) return ""
        return runCatching {
            InetAddress.getByName(target).canonicalHostName
                .takeUnless { it.equals(target, ignoreCase = true) }
                .orEmpty()
        }.getOrDefault("")
    }

    private fun resolveHostAddress(hostName: String): String? {
        val target = hostName.trim().trimEnd('.')
        if (target.isBlank()) return null
        return runCatching { InetAddress.getByName(target).hostAddress }.getOrNull()
    }

    /**
     * §51.4: the OUI table lives in core/MacOuiTable.kt so discovery, the fingerprint and
     * the UI all read one table. "Unknown vendor" keeps this function's original contract
     * (callers compare against it); MacOuiTable.vendorName returns empty for "unknown" and
     * never guesses.
     */
    fun macVendorLookup(mac: String): String = MacOuiTable.vendorName(mac).ifBlank { "Unknown vendor" }

    fun health(
        ip: String,
        timeoutMs: Int = 350,
        snmpEnabled: Boolean = false,
        snmpCommunity: String = "public",
        aggressiveWebFingerprint: Boolean = true,
        snmpV3: SnmpV3Credentials = SnmpV3Credentials()
    ): PrinterHealthResult {
        return runCatching {
            val started = System.currentTimeMillis()
            val pingAnswer = pingAnswer(ip, timeoutMs)
            val pingOk = pingAnswer is PortAnswer.Open
            val pingFailure = (pingAnswer as? PortAnswer.EngineFailed)?.reason.orEmpty()
            val portScan = detectOpenPrinterPorts(ip, timeoutMs)
            val openPorts = portScan.open
            val engineFailure = pingFailure.ifBlank {
                if (portScan.engineFailed) portScan.firstFailure else ""
            }
            val webUrl = when {
                443 in openPorts -> "https://$ip"
                80 in openPorts -> "http://$ip"
                else -> ""
            }
            val web = if (webUrl.isNotBlank()) runCatching { fetchWebIdentity(webUrl, aggressiveWebFingerprint) }.getOrDefault(WebIdentity()) else WebIdentity()
            val snmp = if (snmpEnabled) runCatching { querySnmpMetadata(ip, snmpCommunity, timeoutMs, snmpV3) }.getOrNull() else null
            val reverseHost = reverseDns(ip)
            // §51.4: SNMP is not always reachable, but the kernel's ARP table already
            // holds this host's MAC, so the OUI stays readable without SNMP.
            val healthMac = snmp?.mac.orEmpty().ifBlank { ArpTableReader.snapshot().macFor(ip) }
            val macVendor = macVendorLookup(healthMac)
            val combined = listOf(
                web.title,
                web.server,
                web.body,
                snmp?.sysDescr,
                snmp?.sysName,
                snmp?.printerName,
                snmp?.location,
                snmp?.model,
                reverseHost,
                macVendor
            ).joinToString(" ")
            val brand = detectBrand(listOf(snmp?.sysDescr, snmp?.sysName, snmp?.printerName, snmp?.model).joinToString(" "))
            val modelFromPage = detectModel(combined)
            val model = snmp?.model.orEmpty()
            val responseMs = System.currentTimeMillis() - started
            val summary = when {
                // The third state in its own words. "We could not ask" is not "the printer did
                // not answer", and this line is what the device card shows.
                engineFailure.isNotBlank() && openPorts.isEmpty() -> "تعذر السؤال عن الجهاز: $engineFailure"
                openPorts.isEmpty() && !pingOk -> "غير متصلة"
                openPorts.isEmpty() && pingOk -> "اختبار الوصول ناجح / لا توجد منافذ طباعة"
                snmp != null -> "متصلة • ${openPorts.joinToString()} • SNMP"
                else -> "متصلة: ${openPorts.joinToString()}"
            }
            val details = buildList {
                if (engineFailure.isNotBlank()) add("تعذر السؤال عن الجهاز: $engineFailure")
                add(
                    if (pingOk) "اختبار الوصول: ناجح"
                    else if (pingFailure.isNotBlank()) "اختبار الوصول: لم نستطع السؤال ($pingFailure)"
                    else "اختبار الوصول: فشل"
                )
                add("المنافذ: ${if (openPorts.isEmpty()) "لا يوجد" else openPorts.joinToString()}")
                if (brand.isNotBlank()) add("الشركة: $brand")
                if (model.isNotBlank()) add("الموديل: $model")
                if (snmp?.sysName?.isNotBlank() == true) add("Host: ${snmp.sysName}")
                if (reverseHost.isNotBlank()) add("Reverse DNS: $reverseHost")
                if (snmp?.location?.isNotBlank() == true) add("Location: ${snmp.location}")
                if (snmp?.serial?.isNotBlank() == true) add("Serial: ${snmp.serial}")
                if (healthMac.isNotBlank()) add("MAC: $healthMac")
                if (macVendor.isNotBlank() && macVendor != "Unknown vendor") add("MAC Vendor: $macVendor")
                if (web.title.isNotBlank()) add("Web: ${web.title}")
                if (web.server.isNotBlank()) add("Server: ${web.server}")
                add("Response: ${responseMs}ms")
            }
            PrinterHealthResult(
                pingOk = pingOk,
                openPorts = openPorts,
                webUrl = webUrl,
                summary = summary,
                responseMs = responseMs,
                brand = brand,
                model = snmp?.model.orEmpty(),
                modelInferred = modelFromPage,
                hostName = snmp?.sysName?.ifBlank { reverseHost } ?: reverseHost,
                mdnsName = "",
                location = snmp?.location.orEmpty(),
                serial = snmp?.serial.orEmpty(),
                mac = snmp?.mac.orEmpty(),
                webTitle = web.title,
                webServer = web.server,
                snmpOk = snmp != null,
                capabilities = snmp?.capabilities.orEmpty(),
                detailLines = details
            )
        }.getOrElse { error ->
            PrinterHealthResult(
                pingOk = false,
                openPorts = emptyList(),
                webUrl = "",
                summary = "Health check failed: ${error.message.orEmpty()}",
                responseMs = 0,
                detailLines = listOf(error.message.orEmpty())
            )
        }
    }

    /**
     * Spec 42.3 / 42.4: the LAN sweep belongs to the engine (`nativeStartDiscovery` -> `authorize_sweep` ->
     * `NetworkScanner`). Kotlin supplies only what Android knows and the engine cannot: the network kind, whether
     * the user confirmed that network, whether they were shown the scan notice, and the range the user configured.
     *
     * Rust decides whether the sweep may run, refuses a range it will not sweep (it does not clamp a bad request
     * into a different sweep), bounds and paces the connections, and returns the hosts that answered. Kotlin then
     * probes those hosts, which is the next thing to move. A refusal returns no devices and is logged with the
     * engine's own code, so "nothing found" and "not allowed to look" stay different states.
     *
     * The range itself is not Kotlin's: `RustNetBridge.chooseSubnet` answers it from the settings and the
     * interface list Android reports. No range means no sweep, with a code that says which.
     */
    suspend fun scanSubnet(
        context: Context,
        settings: AppSettings,
        networkKind: String,
        networkConfirmed: Boolean,
        noticeAcknowledged: Boolean
    ): LanSweep = coroutineScope {
        // 42.4: which range to sweep is the engine's decision (discovery::subnet_choice). Kotlin
        // enumerates the interfaces and passes them with the settings; it does no range arithmetic of
        // its own, because a second answer here is the defect this replaces.
        val interfacesJson = NetworkInterfaceFacts.toJson(NetworkInterfaceFacts.read(context))
        val choice = RustNetBridge.chooseSubnet(
            overridePrefix = "",
            storedPrefix = settings.defaultSubnet,
            startHost = settings.scanStart,
            endHost = settings.scanEnd,
            interfacesJson = interfacesJson
        )
        val range = choice.range
        if (range == null) {
            // "There is no network to scan" is an answer, and a refusal keeps it different from an
            // empty network on screen.
            val code = when {
                choice.engineUnavailable -> "ENGINE_UNAVAILABLE"
                choice.failure.isNotBlank() -> "SUBNET_CHOICE_FAILED"
                else -> "NO_USABLE_INTERFACE"
            }
            android.util.Log.w(
                "PrinterNetworkTools",
                "LAN sweep not started: $code ${choice.noRangeReason} ${choice.noRangeInterface}".trim()
            )
            return@coroutineScope LanSweep(
                devices = emptyList(),
                refused = true,
                refusalCode = code,
                refusalDetail = choice.noRangeReason
            )
        }
        android.util.Log.d(
            "PrinterNetworkTools",
            "Starting LAN sweep: ${range.prefix}.${range.startHost}-${range.endHost} source=${range.source}" +
                " interface=${range.interfaceName} notA24=${range.interfacePrefixIsNotA24}" +
                " kind=$networkKind confirmed=$networkConfirmed noticeAcknowledged=$noticeAcknowledged"
        )
        val coverage = SweepCoverage(
            prefix = range.prefix,
            startHost = range.startHost,
            endHost = range.endHost,
            source = range.source,
            interfaceName = range.interfaceName,
            interfaceAddress = range.interfaceAddress,
            interfacePrefixLength = range.interfacePrefixLength,
            interfaceNetwork = range.interfaceNetwork,
            narrowed = range.interfacePrefixIsNotA24
        )
        val sweep = RustNetBridge.startDiscovery(
            subnet = range.prefix,
            startHost = range.startHost,
            endHost = range.endHost,
            timeoutMs = settings.timeoutMs,
            profile = "balanced",
            networkKind = networkKind,
            networkConfirmed = networkConfirmed,
            noticeAcknowledged = noticeAcknowledged
        )

        if (!sweep.ok) {
            val code = sweep.refusalCode.ifBlank { "NO_SESSION" }
            android.util.Log.w("PrinterNetworkTools", "LAN sweep refused by the engine: $code")
            return@coroutineScope LanSweep(devices = emptyList(), refused = true, refusalCode = code)
        }
        if (sweep.truncated) {
            // Spec 42.4/H9: the sweep stopped at its deadline. The caller must be able to say so
            // instead of reporting an empty network.
            android.util.Log.w(
                "PrinterNetworkTools",
                "LAN sweep truncated: ${sweep.hostsNotReached} of ${sweep.hostsInRange} host(s) not reached"
            )
        }
        val reachable = sweep.hosts.filter { it.reachable }
        android.util.Log.d(
            "PrinterNetworkTools",
            "LAN sweep: ${reachable.size} reachable host(s) of ${sweep.hostsDiscovered} answered"
        )
        // Bounds Kotlin's own probing work; the sweep's pacing is the engine's (ScanLimits per profile).
        val probeGate = kotlinx.coroutines.sync.Semaphore(PROBE_CONCURRENCY)
        val probed = reachable.map { host ->
            async(Dispatchers.IO) {
                probeGate.acquire()
                try {
                    runCatching {
                        probe(
                            ip = host.ip,
                            timeoutMs = settings.timeoutMs,
                            snmpEnabled = settings.snmpEnabled,
                            snmpCommunity = settings.snmpCommunity,
                            aggressiveWebFingerprint = settings.advancedWebFingerprint,
                            snmpV3 = snmpV3From(settings)
                        )
                    }.onFailure { error ->
                        android.util.Log.w("PrinterNetworkTools", "Probe error at ${host.ip}: ${error.message}")
                    }.getOrNull()
                } finally {
                    probeGate.release()
                }
            }
        }.awaitAll().filterNotNull()
        android.util.Log.d("PrinterNetworkTools", "LAN scan found ${probed.size} candidates")

        val mdnsHints = if (settings.mdnsEnabled) {
            discoverMdns(settings.timeoutMs)
        } else {
            emptyList()
        }

        val byIp = linkedMapOf<String, PrinterDevice>()
        probed.forEach { byIp[it.ip] = it }

        mdnsHints.forEach { hint ->
            val ip = hint.ip.ifBlank { return@forEach }
            val current = byIp[ip]
            if (current == null) {
                val probedHint = probe(
                    ip = ip,
                    timeoutMs = settings.timeoutMs,
                    snmpEnabled = settings.snmpEnabled,
                    snmpCommunity = settings.snmpCommunity,
                    aggressiveWebFingerprint = settings.advancedWebFingerprint,
                    mdnsHint = hint,
                    snmpV3 = snmpV3From(settings)
                )
                if (probedHint != null) {
                    byIp[ip] = enrichWithMdns(probedHint, hint)
                } else if (hint.serviceType.contains("ipp", true) || hint.serviceType.contains("pdl-datastream", true)) {
                    // §51.29: an announced service is a sign of life, so this candidate is decided
                    // by the one listing rule inside createMdnsCandidate and is only dropped when
                    // that rule says nothing was observed to list.
                    createMdnsCandidate(ip, hint)?.let { byIp[ip] = it }
                }
            } else {
                byIp[ip] = enrichWithMdns(current, hint)
            }
        }

        LanSweep(
            devices = byIp.values
                .map { it.copy(deviceKind = classifyDeviceKind(it), serviceSummary = classifyServiceSummary(it)) }
                .sortedBy { it.ip },
            truncated = sweep.truncated,
            hostsInRange = sweep.hostsInRange,
            hostsNotReached = sweep.hostsNotReached,
            coverage = coverage
        )
    }

    private fun enrichWithMdns(printer: PrinterDevice, hint: MdnsServiceResult): PrinterDevice = runCatching {
        val inferredRaw = printer.rawSupported || hint.serviceType.contains("pdl-datastream", true)
        val inferredIpp = printer.ippSupported || hint.serviceType.contains("ipp", true)
        val inferredWeb = printer.webSupported || hint.txtRecords.any { it.contains("adminurl", true) }
        val name = listOf(printer.name, hint.instanceName, hint.hostName).firstOrNull { it.isNotBlank() && it != "Network Printer" } ?: printer.name

        val protocolGuess = parseMdnsProtocolGuess(hint.serviceType).takeUnless { it == "UNKNOWN" }
            ?: printer.endpointProtocolGuess.ifBlank {
                when {
                    inferredIpp -> "IPP"
                    inferredRaw -> "RAW"
                    else -> "UNKNOWN"
                }
            }
        val endpointHost = hint.hostName.trim().trimEnd('.')
            .ifBlank { printer.endpointHost.trim().trimEnd('.') }
            .ifBlank { printer.hostName.trim().trimEnd('.') }
            .ifBlank { printer.ip }
        val endpointPort = when {
            hint.port > 0 -> hint.port
            printer.endpointPort > 0 -> printer.endpointPort
            protocolGuess == "RAW" -> printer.rawPort
            protocolGuess == "LPD" -> printer.lpdPort
            inferredIpp -> printer.ippPort
            else -> 0
        }
        val endpointPath = extractMdnsPath(hint.txtRecords).ifBlank { printer.endpointPath }
        val customPortAnswer = if (hint.port > 0 && printer.ip != "0.0.0.0") {
            isPortOpenAnswer(printer.ip, hint.port, 300)
        } else {
            PortAnswer.Closed
        }
        val customPortOpen = customPortAnswer is PortAnswer.Open
        val customPortAskFailure = (customPortAnswer as? PortAnswer.EngineFailed)?.reason.orEmpty()
        val hasOpenPrintPorts = printer.lastOpenPorts
            .split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .any { it == 9100 || it == 631 || it == 515 }
        val endpointConfirmed = (endpointPort in setOf(9100, 631, 515) && hasOpenPrintPorts) || customPortOpen
        val (classification, reason) = classifyEndpoint(
            protocolGuess = protocolGuess,
            serviceType = hint.serviceType,
            endpointPort = endpointPort,
            endpointPath = endpointPath,
            pingOk = printer.lastPingOk,
            endpointConfirmed = endpointConfirmed,
            hasOpenPrintPort = hasOpenPrintPorts
        )
        val endpointReachability = when {
            endpointConfirmed || printer.lastPingOk -> "Reachable"
            hint.serviceType.isNotBlank() || hint.port > 0 -> "Unverified"
            else -> "Unknown"
        }
        val mergedServiceType = listOf(printer.endpointServiceType, hint.serviceType)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" | ")
        val endpointTxt = mergeTxtRecords(printer.endpointTxtRecords, hint.txtRecords)
        val endpointIppUrl = if (protocolGuess == "IPP" || protocolGuess == "IPPS" || inferredIpp) {
            buildIppEndpointUrl(
                host = endpointHost,
                port = endpointPort.takeIf { it > 0 } ?: printer.ippPort,
                path = endpointPath,
                protocolGuess = protocolGuess
            )
        } else {
            printer.ippUrl
        }
        val endpointDetails = buildString {
            append("Endpoint host=${endpointHost.ifBlank { "-" }}")
            append(" service=${mergedServiceType.ifBlank { "-" }}")
            append(" port=${if (endpointPort > 0) endpointPort else "-"}")
            append(" path=${endpointPath.ifBlank { "-" }}")
            append(" protocol=$protocolGuess")
            append(" reachability=$endpointReachability")
            append(" class=$classification")
            append(" reason=$reason")
        }
        printer.copy(
            name = name,
            mdnsName = hint.instanceName.ifBlank { printer.mdnsName },
            hostName = hint.hostName.ifBlank { printer.hostName },
            discoveryChannels = listOf(printer.discoveryChannels, "MDNS")
                .flatMap { it.split(',') }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(","),
            rawSupported = inferredRaw,
            ippSupported = inferredIpp,
            webSupported = inferredWeb,
            ippPort = if (inferredIpp) endpointPort.takeIf { it > 0 } ?: printer.ippPort else printer.ippPort,
            ippUrl = endpointIppUrl,
            webUrl = printer.webUrl.ifBlank {
                hint.txtRecords.firstOrNull { it.startsWith("adminurl=", true) }?.substringAfter('=') ?: printer.webUrl
            },
            endpointHost = endpointHost,
            endpointPort = endpointPort,
            endpointPath = endpointPath,
            endpointServiceType = mergedServiceType,
            endpointProtocolGuess = protocolGuess,
            endpointReachability = endpointReachability,
            endpointClassification = classification,
            endpointReason = reason,
            endpointTxtRecords = endpointTxt,
            connectionAddress = printer.connectionAddress.ifBlank {
                if (endpointPort > 0) "${endpointHost.ifBlank { printer.ip }}:$endpointPort${endpointPath.ifBlank { "" }}"
                else printer.connectionAddress
            },
            healthSummary = listOf(printer.healthSummary, "mDNS endpoint hint").filter { it.isNotBlank() }.distinct().joinToString(" | "),
            lastStatusDetails = listOf(
                printer.lastStatusDetails,
                "mDNS: ${hint.serviceType} ${hint.instanceName}",
                if (customPortAskFailure.isNotBlank()) "mDNS: could not ask about port ${hint.port} ($customPortAskFailure)" else "",
                endpointDetails
            )
                .filter { it.isNotBlank() }
                .joinToString("\n")
        )
    }.getOrDefault(printer)

    private fun createMdnsCandidate(ip: String, hint: MdnsServiceResult): PrinterDevice? = runCatching {
        val raw = hint.serviceType.contains("pdl-datastream", true)
        val ipp = hint.serviceType.contains("ipp", true)
        val pingAnswer = pingAnswer(ip, 400)
        val pingOk = pingAnswer is PortAnswer.Open
        val pingAskFailure = (pingAnswer as? PortAnswer.EngineFailed)?.reason.orEmpty()
        val protocolGuess = parseMdnsProtocolGuess(hint.serviceType).takeUnless { it == "UNKNOWN" }
            ?: when {
                ipp -> "IPP"
                raw -> "RAW"
                else -> "UNKNOWN"
            }
        val endpointHost = hint.hostName.trim().trimEnd('.').ifBlank { ip }
        val endpointPort = when {
            hint.port > 0 -> hint.port
            protocolGuess == "RAW" -> 9100
            protocolGuess == "LPD" -> 515
            ipp -> 631
            else -> 0
        }
        val endpointPath = extractMdnsPath(hint.txtRecords)
        val endpointAnswer = if (endpointPort > 0) isPortOpenAnswer(ip, endpointPort, 350) else PortAnswer.Closed
        val endpointConfirmed = endpointAnswer is PortAnswer.Open
        val askFailure = pingAskFailure.ifBlank { (endpointAnswer as? PortAnswer.EngineFailed)?.reason.orEmpty() }
        val (classification, reason) = classifyEndpoint(
            protocolGuess = protocolGuess,
            serviceType = hint.serviceType,
            endpointPort = endpointPort,
            endpointPath = endpointPath,
            pingOk = pingOk,
            endpointConfirmed = endpointConfirmed,
            hasOpenPrintPort = endpointConfirmed && endpointPort in setOf(9100, 631, 515)
        )
        val endpointReachability = when {
            endpointConfirmed || pingOk -> "Reachable"
            hint.serviceType.isNotBlank() || endpointPort > 0 -> "Unverified"
            else -> "Unknown"
        }
        val ippUrl = if (protocolGuess == "IPP" || protocolGuess == "IPPS" || ipp) {
            buildIppEndpointUrl(
                host = endpointHost,
                port = endpointPort.takeIf { it > 0 } ?: 631,
                path = endpointPath,
                protocolGuess = protocolGuess
            )
        } else {
            ""
        }
        // §51.29/§51.21: the candidate's own verdict, from what the announcement named and
        // what this scan observed at its address. Without it the row carried no band at all,
        // and the card read a missing band as a proven printing service.
        val verdict = DiscoveryFingerprint.evaluate(
            DiscoveryFingerprint.signalsFromAnnouncement(
                ip = ip,
                observedAtMs = System.currentTimeMillis(),
                serviceType = hint.serviceType,
                txtRecords = hint.txtRecords,
                advertisedPort = endpointPort,
                advertisedPortOpen = endpointConfirmed
            )
        )
        // §51.29: the listing rule is the only decision, here as in probe(). The announcement
        // is the sign of life, so what decides the state is the evidence it and this scan made.
        if (DiscoveryFingerprint.listingFor(verdict, hasSignOfLife = true) == DeviceListing.HIDDEN) {
            return@runCatching null
        }
        val detailText = buildString {
            appendLine("mDNS: ${hint.serviceType} ${hint.instanceName}")
            appendLine("Endpoint host: ${endpointHost.ifBlank { "-" }}")
            appendLine("Endpoint port: ${if (endpointPort > 0) endpointPort else "-"}")
            appendLine("Endpoint path: ${endpointPath.ifBlank { "-" }}")
            // Spec 3.3: the guess here comes from the service the device announced, not from
            // anything this scan proved about the protocol.
            appendLine("Protocol guess: $protocolGuess (from the mDNS announcement, unproven)")
            appendLine("Reachability: $endpointReachability")
            appendLine("Classification: $classification")
            appendLine("Reason: $reason")
            if (askFailure.isNotBlank()) appendLine("Engine: could not ask ($askFailure)")
        }.trim()
        PrinterDevice(
            id = UUID.randomUUID().toString(),
            name = hint.instanceName.ifBlank { "mDNS Printer" },
            ip = ip,
            category = "Discovered",
            connectionType = "Discovered",
            discoveryChannels = "MDNS",
            deviceKind = "Printer candidate",
            serviceSummary = if (raw && ipp) "RAW + IPP (mDNS)" else if (ipp) "IPP (mDNS)" else "RAW (mDNS)",
            mdnsName = hint.instanceName,
            hostName = hint.hostName,
            rawSupported = raw,
            ippSupported = ipp,
            ippPort = endpointPort.takeIf { it > 0 && ipp } ?: 631,
            ippUrl = ippUrl,
            webSupported = hint.txtRecords.any { it.contains("adminurl", true) },
            webUrl = hint.txtRecords.firstOrNull { it.startsWith("adminurl=", true) }?.substringAfter('=') ?: "",
            endpointHost = endpointHost,
            endpointPort = endpointPort,
            endpointPath = endpointPath,
            endpointServiceType = hint.serviceType,
            endpointProtocolGuess = protocolGuess,
            endpointReachability = endpointReachability,
            endpointClassification = classification,
            endpointReason = reason,
            endpointTxtRecords = hint.txtRecords.joinToString("\n"),
            connectionAddress = if (endpointPort > 0) "${endpointHost.ifBlank { ip }}:$endpointPort${endpointPath.ifBlank { "" }}" else "",
            healthSummary = when {
                pingOk -> "Reachable with mDNS endpoint hint"
                askFailure.isNotBlank() -> "تعذر السؤال عن الجهاز: $askFailure"
                else -> "mDNS endpoint discovered"
            },
            lastStatusDetails = detailText,
            lastSeen = System.currentTimeMillis(),
            diagnosticsJson = DiscoveryFingerprint.evidenceJson(verdict),
            lastPingOk = pingOk,
            lastOpenPorts = if (endpointConfirmed) endpointPort.toString() else "",
            responseTimeMs = 0
        )
    }.getOrElse { error ->
        // §51.29: an unparseable record is not a device that was observed, so nothing is
        // listed for it; the failure stays in the scan log instead of becoming a row.
        android.util.Log.w("PrinterNetworkTools", "mDNS candidate error at $ip: ${error.message}")
        null
    }

    private fun probe(
        ip: String,
        timeoutMs: Int,
        snmpEnabled: Boolean,
        snmpCommunity: String,
        aggressiveWebFingerprint: Boolean,
        mdnsHint: MdnsServiceResult? = null,
        snmpV3: SnmpV3Credentials = SnmpV3Credentials()
    ): PrinterDevice? = runCatching {
        val started = System.currentTimeMillis()
        // §51.18-51.20: every read-only check below goes through the guard and is recorded here.
        val probeRunner = ProbeRunner({ System.currentTimeMillis() })
        // §51.20: every attempt keeps its own outcome and duration, so a slow or failing
        // stage is visible instead of being averaged into one number.
        val pingStarted = System.currentTimeMillis()
        val pingAnswer = pingAnswer(ip, timeoutMs)
        val pingOk = pingAnswer is PortAnswer.Open
        val pingFailure = (pingAnswer as? PortAnswer.EngineFailed)?.reason.orEmpty()
        val pingMs = System.currentTimeMillis() - pingStarted
        val hintedServiceType = mdnsHint?.serviceType.orEmpty()
        val hintedProtocol = parseMdnsProtocolGuess(hintedServiceType)
        val hintedPort = mdnsHint?.port?.takeIf { it > 0 } ?: 0
        val hintedPath = extractMdnsPath(mdnsHint?.txtRecords.orEmpty())
        val portsStarted = System.currentTimeMillis()
        val portScan = detectOpenPrinterPorts(ip, timeoutMs, hintedPort)
        val discoveredPorts = portScan.open
        val portsMs = System.currentTimeMillis() - portsStarted
        val raw9100 = 9100 in discoveredPorts
        val ipp631 = 631 in discoveredPorts
        val lpd515 = 515 in discoveredPorts
        val web80 = 80 in discoveredPorts
        val web443 = 443 in discoveredPorts
        val web = web80 || web443
        val customPortOpen = hintedPort > 0 && hintedPort in discoveredPorts && hintedPort !in listOf(9100, 631, 515, 80, 443)
        val hasServiceHint = hintedServiceType.isNotBlank() || mdnsHint?.txtRecords?.isNotEmpty() == true
        val portPrior = portPriorProtocol(discoveredPorts, hintedProtocol)

        val raw = raw9100 || discoveredPorts.any { it in adaptiveRawPorts } || (customPortOpen && portPrior == "RAW")
        val ipp = ipp631 || discoveredPorts.any { it in adaptiveIppPorts } || portPrior == "IPP" || portPrior == "IPPS"
        val lpd = lpd515 || (customPortOpen && portPrior == "LPD")
        // The third state: a sweep that could not ask keeps the row and says so, instead of
        // dropping a printer that may be working. The row claims nothing it did not observe.
        val engineCouldNotAsk = pingFailure.isNotBlank() || portScan.engineFailed
        val engineFailureReason = pingFailure.ifBlank {
            if (portScan.engineFailed) portScan.firstFailure else ""
        }
        if (!pingOk && !raw && !ipp && !lpd && !web && !customPortOpen && !hasServiceHint && !engineCouldNotAsk) return null

        val webUrl = when {
            web443 -> "https://$ip"
            web80 -> "http://$ip"
            else -> ""
        }

        val webStarted = System.currentTimeMillis()
        val page = if (web) {
            val webOutcome = probeRunner.run(ip, ProbeRequest(ProbeKind.HTTP_READ, method = "GET"), timeoutMs) { _ ->
                val identity = runCatching { fetchWebIdentity(webUrl, aggressiveWebFingerprint) }.getOrDefault(WebIdentity())
                if (identity.title.isNotBlank() || identity.server.isNotBlank() || identity.body.isNotBlank()) ProbeOutcome.Ok(identity)
                else ProbeOutcome.Failed("NO_ANSWER", retryable = false)
            }
            (webOutcome as? ProbeOutcome.Ok)?.value ?: WebIdentity()
        } else WebIdentity()
        val webMs = System.currentTimeMillis() - webStarted
        val webAnswered = page.title.isNotBlank() || page.server.isNotBlank() || page.body.isNotBlank()
        val snmpStarted = System.currentTimeMillis()
        val snmp = if (snmpEnabled) runCatching { querySnmpMetadata(ip, snmpCommunity, timeoutMs, snmpV3) }.getOrNull() else null
        val snmpMs = System.currentTimeMillis() - snmpStarted

        val reverseHost = runCatching { reverseDns(ip) }.getOrDefault("")
        // §51.4: ARP gives the MAC of a host that answers nothing, which is exactly the
        // case §51.1 is about. One cached read per scan, not one per host.
        val arpMac = ArpTableReader.snapshot().macFor(ip)
        // §51.11: SSDP is asked once per scan with the standard search - a read-only
        // discovery request, never a print command. Only this host's answer is used, and
        // its description is read only when this host answered at all.
        val ssdp = SsdpReader.discover(timeoutMs.coerceIn(400, 1200))
            .firstOrNull { device -> device.host == ip }
        val ssdpDescription = ssdp?.location?.takeIf { location -> location.isNotBlank() }
            ?.let { location -> runCatching { fetchWebIdentity(location, aggressive = false).body }.getOrDefault("") }
            .orEmpty()
        val (ssdpManufacturer, ssdpModelName) = SsdpReader.identityFromDescription(ssdpDescription)
        val macAddress = snmp?.mac.orEmpty().ifBlank { arpMac }
        val macVendor = macVendorLookup(macAddress)
        val combinedIdentity = listOf(
            page.title,
            page.server,
            page.body,
            snmp?.sysDescr,
            snmp?.sysName,
            snmp?.printerName,
            snmp?.location,
            snmp?.model,
            reverseHost,
            macVendor,
            ssdpManufacturer,
            ssdpModelName,
            ssdp?.deviceType.orEmpty()
        ).joinToString(" ")
        val brand = detectBrand(combinedIdentity)
        val brandObserved = detectBrand(listOf(snmp?.sysDescr, snmp?.sysName, snmp?.printerName, ssdpManufacturer, ssdp?.deviceType.orEmpty()).joinToString(" "))
        val model = snmp?.model.orEmpty()
        val modelInferred = detectModel(combinedIdentity)
        val openPorts = buildList {
            addAll(discoveredPorts)
            if (snmp != null && 161 !in this) add(161)
        }.distinct().sorted()
        // §51.1/§51.5: protocol evidence comes from the read-only adaptive probe, so an
        // open port is never mistaken for a working protocol. No document bytes, and this probe
        // sends no PJL. The one PJL read in the scan is INFO ID (51.6), a read-only probe allowed in
        // the normal scan; it changes no device state (51.19).
        val protocolStarted = System.currentTimeMillis()
        // §51.5/§51.12: the whole probe result, not just the strongest report - the host-level
        // SLP answer on UDP 427 belongs to no single TCP port, and an eSCL answer is a
        // capability of the port that gave it.
        val protocolProbe = probeProtocolReports(ip, openPorts, timeoutMs, hintedPort)
        val protocolReports = protocolProbe.reports
        // Doc 08 / doc 12 step 4: the report the fingerprint is built from is the one whose
        // answer identified the device, through the one shared selector. Its confidence still
        // travels as a signal weight (`protocolConfidence`) and decides nothing.
        val protocolEvidence = PrinterAdoption.adopted(protocolReports)
        val protocolMs = System.currentTimeMillis() - protocolStarted
        // 51.6: read-only PJL identity on the raw channel - one query, no document data, and
        // only when 9100 actually answered, which is what 51.19 permits.
        val pjlInfoIdModel = if (raw9100) PjlIdentityReader.readInfoIdRecorded(probeRunner, ip, 9100, timeoutMs) else ""
        // 51.8: the certificate a device presents names the vendor and model in CN/O. Only on
        // the TLS port, only the handshake, nothing sent afterwards (51.18/51.19).
        val tlsIdentity = if (web443) TlsIdentityReader.readRecorded(probeRunner, ip, 443, timeoutMs) else TlsIdentityReader.TlsIdentity()
        val verdict = DiscoveryFingerprint.evaluate(
            DiscoveryFingerprint.signalsFromProbe(
                ip = ip,
                observedAtMs = System.currentTimeMillis(),
                openPorts = openPorts,
                httpAnswered = page.title.isNotBlank() || page.server.isNotBlank() || page.body.isNotBlank(),
                web80 = web80,
                web443 = web443,
                snmpAnswered = snmp != null,
                protocol = protocolEvidence?.protocol.orEmpty(),
                protocolConfidence = protocolEvidence?.confidence ?: 0,
                protocolBanner = protocolEvidence?.serviceBanner.orEmpty(),
                httpTitle = page.title,
                httpServer = page.server,
                httpBody = page.body,
                snmpSysDescr = snmp?.sysDescr.orEmpty(),
                snmpModel = snmp?.model.orEmpty(),
                snmpPrinterName = snmp?.printerName.orEmpty(),
                snmpHrDeviceDescr = snmp?.hrDeviceDescr.orEmpty(),
                tlsCommonName = tlsIdentity.commonName,
                tlsOrganization = tlsIdentity.organization,
                macAddress = macAddress,
                macVendor = MacOuiTable.vendorName(macAddress),
                mdnsServiceType = hintedServiceType,
                mdnsTxtRecords = mdnsHint?.txtRecords.orEmpty(),
                reverseDnsName = reverseHost,
                pjlInfoIdModel = pjlInfoIdModel,
                ssdpManufacturer = ssdpManufacturer,
                ssdpModelName = ssdpModelName,
                ssdpDeviceType = ssdp?.deviceType.orEmpty(),
                faviconHash = faviconFor(ip, web80, web443)?.digest.orEmpty(),
                faviconVendor = faviconFor(ip, web80, web443)?.vendor.orEmpty(),
                manualModel = runCatching { manualModelLookup(ip) }.getOrDefault("")
            )
        )
        // §51.16/§51.29: a host that answered at all is a device on the network and is
        // listed with its real confidence; only a host with no sign of life is dropped.
        // 51.29: the listing rule, named instead of inline - a host that showed no sign of
        // life at all is not listed; anything that answered is, in the state its evidence
        // supports, and an unknown device is listed as unknown rather than hidden.
        val listing = DiscoveryFingerprint.listingFor(
            verdict,
            // A sweep that could not ask is not a host with no sign of life: it is listed as an
            // unknown device rather than hidden, because nothing here proved it absent.
            hasSignOfLife = pingOk || openPorts.isNotEmpty() || hasServiceHint || engineCouldNotAsk
        )
        if (listing == DeviceListing.HIDDEN) return null
        val name = when {
            snmp?.printerName?.isNotBlank() == true -> snmp.printerName
            model.isNotBlank() -> model
            brand.isNotBlank() -> "$brand Printer"
            raw || ipp || lpd -> "Network Printer"
            hasServiceHint -> mdnsHint?.instanceName?.ifBlank { null } ?: "mDNS Printer Candidate"
            else -> reverseHost.ifBlank { "Printer Candidate" }
        }
        val responseMs = System.currentTimeMillis() - started
        // Spec 3.3: what the read-only probe actually proved. Anything else is a port prior.
        val provenProtocols = buildSet {
            val evidence = protocolEvidence ?: return@buildSet
            val name = evidence.protocol.uppercase(Locale.US)
            if (evidence.supportsIpp || name.contains("IPP")) add("IPP")
            if (evidence.supportsRaw || name.contains("RAW")) add("RAW")
            if (evidence.supportsLpd || name.contains("LPD")) add("LPD")
        }
        val capabilities = buildCapabilities(raw, ipp, lpd, web, snmp, provenProtocols)
        val protocolGuess = portPrior.takeUnless { it == "UNKNOWN" } ?: when {
            ipp -> "IPP"
            raw -> "RAW"
            lpd -> "LPD"
            else -> "UNKNOWN"
        }
        val endpointHost = mdnsHint?.hostName?.trim()?.trimEnd('.')
            .orEmpty()
            .ifBlank { snmp?.sysName.orEmpty().trim().trimEnd('.') }
            .ifBlank { reverseHost.trim().trimEnd('.') }
            .ifBlank { ip }
        val endpointPort = when {
            hintedPort > 0 -> hintedPort
            protocolGuess == "RAW" -> 9100
            protocolGuess == "LPD" -> 515
            protocolGuess == "IPP" || protocolGuess == "IPPS" -> 631
            else -> 0
        }
        val hasOpenPrintPort = openPorts.any { it == 9100 || it == 631 || it == 515 }
        // §51.5: an open port is not protocol proof. Confirmation requires the adaptive
        // probe to have identified a printing protocol on this endpoint.
        val endpointConfirmed = protocolEvidence != null &&
            (protocolEvidence.port == endpointPort || protocolEvidence.supportsIpp ||
                protocolEvidence.supportsRaw || protocolEvidence.supportsLpd)
        val (endpointClassification, endpointReason) = classifyEndpoint(
            protocolGuess = protocolGuess,
            serviceType = hintedServiceType,
            endpointPort = endpointPort,
            endpointPath = hintedPath,
            pingOk = pingOk,
            endpointConfirmed = endpointConfirmed,
            hasOpenPrintPort = hasOpenPrintPort
        )
        val endpointReachability = when {
            endpointConfirmed || hasOpenPrintPort || pingOk -> "Reachable"
            hasServiceHint -> "Unverified"
            else -> "Unknown"
        }
        val endpointIppUrl = if (protocolGuess == "IPP" || protocolGuess == "IPPS" || ipp) {
            buildIppEndpointUrl(
                host = endpointHost,
                port = endpointPort.takeIf { it > 0 } ?: 631,
                path = hintedPath,
                protocolGuess = protocolGuess
            )
        } else {
            ""
        }
        // §51.5: what each open port actually did - accepted a connection, or answered with
        // data. The book is built only from answers this scan already holds, so it sends no
        // extra request to find out, and it cannot turn an open port into a protocol.
        val portAnswers = buildMap {
            if (page.title.isNotBlank() || page.server.isNotBlank() || page.body.isNotBlank()) {
                listOf(80, 443).filter { port -> port in openPorts }.forEach { port ->
                    put(port, "HTTP ${page.title.ifBlank { page.server }}")
                }
            }
            protocolEvidence?.let { evidence ->
                if (evidence.serviceBanner.isNotBlank()) put(evidence.port, "banner ${evidence.protocol}")
                // §51.12: an eSCL document is the device saying it can scan. The answer kept
                // here is the path that actually answered, so the record shows what it was.
                evidence.esclPath?.takeIf { it.isNotBlank() }?.let { path ->
                    put(evidence.port, "eSCL $path")
                }
            }
            // §51.5: 427 answers over UDP, so the TCP scan never lists it. The SLP reply is
            // the answer, and it is recorded only when one actually came back.
            if (protocolReports.any { it.slpAnswered }) put(427, "SLPv2 UDP service reply")
            if (snmp != null) put(161, "SNMP ${snmp.sysDescr.ifBlank { snmp.model }}")
            if (pjlInfoIdModel.isNotBlank()) put(9100, "PJL $pjlInfoIdModel")
        }
        val portBook = PortAnswerBook.book(openPorts, portAnswers)
        val statusDetails = buildString {
            appendLine("Ping: ${if (pingOk) "OK" else if (pingFailure.isNotBlank()) "Could not ask ($pingFailure)" else "Failed"}")
            if (engineFailureReason.isNotBlank()) appendLine("Engine: could not ask ($engineFailureReason)")
            appendLine("Ports: ${if (openPorts.isEmpty()) "none" else openPorts.joinToString()}")
            if (portBook.isNotEmpty()) appendLine("Port answers: ${PortAnswerBook.summary(portBook)}")
            appendLine("Confidence: ${verdict.confidence}% — ${DiscoveryFingerprint.bandLabel(verdict)}")
            appendLine("Signals: ${verdict.evidence.size} across ${verdict.evidence.map { it.layer.specRow }.distinct().joinToString(",")}")
            verdict.contradictions.forEach { appendLine("Contradiction: $it") }
            verdict.evidence.take(6).forEach { item ->
                appendLine("Evidence [${item.layer.specRow}] ${item.source}: ${item.claim}")
            }
            if (brandObserved.isNotBlank()) appendLine("Brand: $brandObserved")
            if (model.isNotBlank()) appendLine("Model: $model")
            if (snmp?.sysName?.isNotBlank() == true) appendLine("Host: ${snmp.sysName}")
            if (reverseHost.isNotBlank()) appendLine("Reverse DNS: $reverseHost")
            if (snmp?.location?.isNotBlank() == true) appendLine("Location: ${snmp.location}")
            if (snmp?.serial?.isNotBlank() == true) appendLine("Serial: ${snmp.serial}")
            if (snmp?.mac?.isNotBlank() == true) appendLine("MAC: ${snmp.mac}")
            if (page.title.isNotBlank()) appendLine("Web: ${page.title}")
            appendLine("Endpoint host: ${endpointHost.ifBlank { "-" }}")
            appendLine("Endpoint service: ${hintedServiceType.ifBlank { "-" }}")
            appendLine("Endpoint port: ${if (endpointPort > 0) endpointPort else "-"}")
            appendLine("Endpoint path: ${hintedPath.ifBlank { "-" }}")
            appendLine(
                "Protocol guess: $protocolGuess" +
                    if (protocolEvidence == null) " (port prior, unproven)" else " (probe answered)"
            )
            appendLine("Reachability: $endpointReachability")
            appendLine("Endpoint class: $endpointClassification")
            appendLine("Endpoint reason: $endpointReason")
            appendLine("Response: ${responseMs}ms")
            // §51.20: one line per attempt - the stage, how long it took and what it returned.
            appendLine("Attempt ping: ${pingMs}ms -> ${if (pingOk) "ok" else if (pingFailure.isNotBlank()) "could not ask: $pingFailure" else "no answer"}")
            appendLine(
                "Attempt ports: ${portsMs}ms -> " + when {
                    openPorts.isNotEmpty() -> openPorts.joinToString()
                    portScan.engineFailed -> "could not ask: ${portScan.firstFailure}"
                    else -> "none open"
                }
            )
            appendLine("Attempt web: ${webMs}ms -> ${if (webAnswered) "ok" else "no answer"}")
            appendLine("Attempt snmp: ${snmpMs}ms -> ${if (snmp != null) "ok" else "no answer"}")
            appendLine(
                "Attempt protocol: ${protocolMs}ms -> " + when {
                    protocolProbe.engineFailed -> "could not ask: ${protocolProbe.engineFailure}"
                    protocolEvidence != null -> protocolEvidence.protocol.ifBlank { "none" }
                    else -> "no answer"
                }
            )
            probeRunner.records.forEach { appendLine("Probe ${it.kind} #${it.attempt}: ${it.durationMs}ms -> ${it.result}") }
        }.trim()

        val candidate = PrinterDevice(
            id = UUID.randomUUID().toString(),
            name = name,
            ip = ip,
            brandHint = brandObserved,
            modelHint = model,
            modelHintInferred = modelInferred,
            rawSupported = raw,
            ippSupported = ipp,
            lpdSupported = lpd,
            webSupported = web,
            snmpSupported = snmp != null,
            rawPort = if (hintedProtocol == "RAW" && endpointPort > 0) endpointPort else 9100,
            ippPort = if ((hintedProtocol == "IPP" || hintedProtocol == "IPPS") && endpointPort > 0) endpointPort else 631,
            lpdPort = if (hintedProtocol == "LPD" && endpointPort > 0) endpointPort else 515,
            webPort = if (web443) 443 else 80,
            webUrl = webUrl,
            ippUrl = endpointIppUrl.ifBlank { if (ipp631) "http://$ip:631/" else "" },
            endpointHost = endpointHost,
            endpointPort = endpointPort,
            endpointPath = hintedPath,
            endpointServiceType = hintedServiceType,
            endpointProtocolGuess = protocolGuess,
            endpointReachability = endpointReachability,
            endpointClassification = endpointClassification,
            endpointReason = endpointReason,
            endpointTxtRecords = mdnsHint?.txtRecords?.joinToString("\n").orEmpty(),
            hostName = snmp?.sysName?.ifBlank { reverseHost } ?: reverseHost,
            locationHint = snmp?.location.orEmpty(),
            serialHint = snmp?.serial.orEmpty(),
            macHint = macAddress,
            webTitle = page.title,
            webServer = page.server,
            presetName = recommendPreset(brand, capabilities),
            capabilitiesJson = capabilities,
            connectionAddress = if (endpointPort > 0) "${endpointHost.ifBlank { ip }}:$endpointPort${hintedPath.ifBlank { "" }}" else "",
            lastSeen = System.currentTimeMillis(),
            lastPingOk = pingOk,
            lastOpenPorts = openPorts.joinToString(","),
            responseTimeMs = responseMs,
            healthSummary = DiscoveryFingerprint.summaryLine(verdict),
            diagnosticsJson = DiscoveryFingerprint.withProbeRecords(DiscoveryFingerprint.evidenceJson(verdict), probeRunner.records),
            lastStatusDetails = statusDetails,
            connectionType = if (reverseHost.contains("wifi", true)) "Wi-Fi" else "Ethernet"
        )
        candidate.copy(deviceKind = classifyDeviceKind(candidate), serviceSummary = classifyServiceSummary(candidate))
    }.getOrNull()

    internal fun parseMdnsProtocolGuess(serviceType: String): String {
        val token = serviceType.lowercase(Locale.US)
        return when {
            token.contains("_ipps") -> "IPPS"
            token.contains("ipp") -> "IPP"
            token.contains("pdl-datastream") -> "RAW"
            token.contains("_printer") -> "LEGACY"
            else -> "UNKNOWN"
        }
    }

    private fun extractMdnsPath(txtRecords: List<String>): String {
        if (txtRecords.isEmpty()) return ""
        val byKey = linkedMapOf<String, String>()
        txtRecords.forEach { entry ->
            val key = entry.substringBefore('=', "").trim().lowercase(Locale.US)
            val value = entry.substringAfter('=', "").trim()
            if (key.isNotBlank() && value.isNotBlank()) {
                byKey[key] = value
            }
        }
        val pathCandidate = listOf(
            byKey["rp"],
            byKey["path"],
            byKey["printer-path"],
            byKey["queue"],
            byKey["resource"],
            byKey["uri"],
            byKey["url"]
        ).firstOrNull { !it.isNullOrBlank() }.orEmpty()
        if (pathCandidate.isBlank()) return ""
        val clean = runCatching { Uri.parse(pathCandidate).path ?: pathCandidate }.getOrDefault(pathCandidate)
            .substringBefore('?')
            .substringBefore('#')
            .trim()
        if (clean.isBlank()) return ""
        return if (clean.startsWith("/")) clean else "/$clean"
    }

    private fun buildIppEndpointUrl(host: String, port: Int, path: String, protocolGuess: String): String {
        if (host.isBlank() || port <= 0) return ""
        val secure = protocolGuess.equals("IPPS", true)
        val scheme = if (secure) "https" else "http"
        val normalizedPath = path.trim().ifBlank { "/" }.let { if (it.startsWith("/")) it else "/$it" }
        return if ((scheme == "http" && port == 80) || (scheme == "https" && port == 443)) {
            "$scheme://$host$normalizedPath"
        } else {
            "$scheme://$host:$port$normalizedPath"
        }
    }

    private fun classifyEndpoint(
        protocolGuess: String,
        serviceType: String,
        endpointPort: Int,
        endpointPath: String,
        pingOk: Boolean,
        endpointConfirmed: Boolean,
        hasOpenPrintPort: Boolean
    ): Pair<String, String> {
        val serviceToken = serviceType.lowercase(Locale.US)
        val isIpp = protocolGuess == "IPP" || protocolGuess == "IPPS" || serviceToken.contains("ipp")
        val normalizedPath = endpointPath.trim().ifBlank { "/" }
        val standardIppPath = normalizedPath.equals("/", true) ||
            normalizedPath.equals("/ipp/print", true) ||
            normalizedPath.equals("/ipp/printer", true) ||
            normalizedPath.equals("/printers", true)
        if (isIpp && endpointConfirmed) {
            return if (endpointPort == 631 && standardIppPath) {
                "StandardIPP" to "IPP endpoint confirmed on standard 631 path."
            } else {
                "CustomIPP" to "IPP endpoint confirmed using custom port/path ($endpointPort$normalizedPath)."
            }
        }
        if (isIpp && endpointPort > 0 && (endpointPort != 631 || !standardIppPath)) {
            return "CustomIPP" to "IPP endpoint advertised on custom port/path ($endpointPort$normalizedPath)."
        }
        if (endpointConfirmed || hasOpenPrintPort) {
            return "ReachableButUnconfirmed" to "Endpoint is network-reachable but protocol confirmation is incomplete."
        }
        if (pingOk && (serviceType.isNotBlank() || endpointPort > 0 || protocolGuess != "UNKNOWN")) {
            return "ReachableButUnconfirmed" to "Device is reachable, but endpoint is advertisement-only and not protocol-confirmed."
        }
        if (serviceType.isNotBlank() || endpointPort > 0 || protocolGuess != "UNKNOWN") {
            return "Limited" to "Endpoint hint exists but reachability could not be confirmed."
        }
        return "Unsupported" to "No print endpoint hints were discovered."
    }

    private fun mergeTxtRecords(existing: String, incoming: List<String>): String {
        val merged = buildList {
            addAll(existing.split('\n').map { it.trim() }.filter { it.isNotBlank() })
            addAll(incoming.map { it.trim() }.filter { it.isNotBlank() })
        }.distinct()
        return merged.joinToString("\n")
    }
    /**
     * §51.5/§51.18: read-only protocol evidence for the print-range ports. The adaptive
     * probe sends no document bytes and no PJL. Returns every report the probe produced, so the
     * caller can also read the host-level answers - the SLP reply on UDP 427, the eSCL answer on
     * an HTTP port - that belong to no single strongest classification.
     *
     * [ProtocolProbe.engineFailure] is non-blank when there are no reports because we could not
     * ask, not because the device answered nothing: the engine was absent or the call threw. An
     * empty report list used to mean all three at once, which is how a probe that never ran read
     * as a device with no protocol.
     */
    internal data class ProtocolProbe(
        val reports: List<RustNetBridge.AdaptiveProbeResult>,
        val engineFailure: String = ""
    ) {
        val engineFailed: Boolean get() = engineFailure.isNotBlank()
    }

    private fun probeProtocolReports(
        ip: String,
        openPorts: List<Int>,
        timeoutMs: Int,
        hintedPort: Int = 0
    ): ProtocolProbe {
        if (!RustNetBridge.isRuntimeLoaded()) return ProtocolProbe(emptyList(), "ENGINE_UNAVAILABLE")
        val candidates = protocolProbeCandidates(openPorts, hintedPort)
        if (candidates.isEmpty()) return ProtocolProbe(emptyList())
        return runCatching {
            ProtocolProbe(RustNetBridge.adaptiveProbeMany(ip, candidates, ProbeBudget.clampTimeout(timeoutMs)))
        }.getOrElse { error ->
            ProtocolProbe(emptyList(), error.message.orEmpty().ifBlank { error.javaClass.simpleName })
        }
    }

    private val PROTOCOL_PROBE_PORTS = DiscoveryFingerprint.PROTOCOL_PROBE_PORTS

    /** At most this many ports per host get the read-only protocol probe. */
    internal const val MAX_PROTOCOL_PROBE_PORTS = 4

    /**
     * Spec 3.3: which open ports are worth the read-only protocol probe. The port a service
     * announced or the user configured (2525, 1234, anything) comes first, then the standard
     * print ports, then the additional IPP ports (8631, 10631, 18631). Before this, a listener on
     * 8631 or on a configured port was found but never probed, so it could never be anything
     * more than "port only". 80 and 443 are web ports: they are read by the web stage, not
     * guessed as a print protocol here. The probe itself stays read-only and withholds IPP
     * until HTTP is proven, so adding a port here never sends IPP to a RAW or LPD listener.
     */
    internal fun protocolProbeCandidates(openPorts: List<Int>, hintedPort: Int = 0): List<Int> {
        val webPorts = setOf(80, 443)
        val configured = openPorts.filter { it == hintedPort && hintedPort > 0 && it !in webPorts }
        val standard = openPorts.filter { it in PROTOCOL_PROBE_PORTS && it !in configured }
        val additionalIpp = openPorts.filter { it in adaptiveIppPorts && it !in configured && it !in standard }
        return (configured + standard + additionalIpp).distinct().take(MAX_PROTOCOL_PROBE_PORTS)
    }

    private fun looksLikeManagedPrinter(printer: PrinterDevice): Boolean {
        val text = listOf(printer.brandHint, printer.modelHint, printer.webTitle, printer.webServer, printer.capabilitiesJson, printer.lastStatusDetails).joinToString(" ").lowercase(Locale.US)
        val keywords = listOf("printer", "laserjet", "officejet", "deskjet", "brother", "canon", "xerox", "ricoh", "epson", "mfc-", "hl-", "imagerunner", "imageclass", "bizhub", "kyocera", "lexmark", "syncthru")
        return printer.snmpSupported && keywords.any { it in text }
    }

    private fun classifyServiceSummary(printer: PrinterDevice): String {
        // §51.16/§51.21: an unknown device never shows a printing service it has not proven.
        if (DiscoveryFingerprint.bandOf(printer.diagnosticsJson) == DeviceBand.UNKNOWN_DEVICE) {
            return "لا بروتوكول طباعة مؤكد"
        }
        return when {
        printer.rawSupported || printer.ippSupported || printer.lpdSupported -> listOfNotNull(
            if (printer.rawSupported) "RAW" else null,
            if (printer.ippSupported) "IPP" else null,
            if (printer.lpdSupported) "LPD" else null,
            if (printer.webSupported) "WEB" else null,
            if (printer.snmpSupported) "SNMP" else null,
        ).joinToString(" + ")
        looksLikeManagedPrinter(printer) -> "Managed printer"
        else -> "Unknown device"
        }
    }

    /**
     * 51.24: the model the user typed for the device at this IP, or "". Set by the repository, which owns the
     * store; empty until then, so a probe never invents one.
     */
    @Volatile
    var manualModelLookup: (String) -> String = { "" }

    internal fun classifyDeviceKind(printer: PrinterDevice): String =
        // 51.24: a device the user said is not a printer is shown as exactly that.
        if (com.mtolba.printerhubpro.core.DeviceOverrides.isNotAPrinter(printer)) com.mtolba.printerhubpro.core.DeviceOverrides.NOT_A_PRINTER_LABEL else
        // 51.24: a correction the user made by hand outranks the machine verdict, so the
        // next probe cannot silently undo it. The correction is only ever read from this
        // one saved printer (51.26), never from a shared store.
        DiscoveryFingerprint.correctionBand(printer.kindOverride)?.arabicLabel
            ?: when (DiscoveryFingerprint.bandOf(printer.diagnosticsJson)) {
                // §51.21: the card states the classification in the spec's own words.
                DeviceBand.CONFIRMED_PRINTER -> "طابعة مؤكدة"
                DeviceBand.PRINTER_CANDIDATE -> "جهاز محتمل"
                DeviceBand.UNKNOWN_DEVICE -> "جهاز غير معروف"
                null -> legacyDeviceKind(printer)
            }

    private fun legacyDeviceKind(printer: PrinterDevice): String = when {
        printer.rawSupported || printer.ippSupported || printer.lpdSupported -> {
            if (printer.webSupported && (printer.lastStatusDetails.contains("scan", true) || printer.webTitle.contains("scan", true))) "Multi-function printer" else "Network printer"
        }
        looksLikeManagedPrinter(printer) -> "Managed printer"
        else -> "Unknown device"
    }

    fun sendRawText(ip: String, port: Int, text: String, payload: PrintPayload, onProgress: ((Long, Long) -> Unit)? = null) {
        if (!RustNetBridge.isRuntimeLoaded()) error("Rust runtime is required for RAW transport.")
        val bytes = (text + "\n\u000c").toByteArray(Charsets.UTF_8)
        // This path is plain text by contract: keep the PCL framing.
        val framed = frameRawJobPayload(bytes, payload, DocumentLanguage.PCL_TEXT)
        onProgress?.invoke(0L, framed.size.toLong())
        val result = RustNetBridge.tcpSend(
            host = ip,
            port = port,
            timeoutMs = 7000,
            payload = framed
        )
        onProgress?.invoke(framed.size.toLong(), framed.size.toLong())
        if (!result.ok) {
            error("Rust RAW send failed: ${result.reason.ifBlank { result.error }}")
        }
    }

    fun sendRawBytes(
        ip: String,
        port: Int,
        bytes: ByteArray,
        payload: PrintPayload,
        language: DocumentLanguage = DocumentLanguage.UNKNOWN,
        onProgress: ((Long, Long) -> Unit)? = null
    ) {
        if (!RustNetBridge.isRuntimeLoaded()) error("Rust runtime is required for RAW transport.")
        val framed = frameRawJobPayload(bytes, payload, language)
        onProgress?.invoke(0L, framed.size.toLong())
        val result = RustNetBridge.tcpSend(
            host = ip,
            port = port,
            timeoutMs = 8000,
            payload = framed
        )
        onProgress?.invoke(framed.size.toLong(), framed.size.toLong())
        if (!result.ok) {
            error("Rust RAW send failed: ${result.reason.ifBlank { result.error }}")
        }
    }

    /** Spec 44.2: thermal printers get the bytes exactly as built. No PJL or PCL framing, which would corrupt ZPL/EPL/ESC-POS. */
    fun sendThermalLan(ip: String, port: Int, bytes: ByteArray, onProgress: ((Long, Long) -> Unit)? = null) {
        if (!RustNetBridge.isRuntimeLoaded()) error("Rust runtime is required for RAW transport.")
        onProgress?.invoke(0L, bytes.size.toLong())
        val result = RustNetBridge.tcpSend(host = ip, port = port, timeoutMs = 8000, payload = bytes)
        onProgress?.invoke(bytes.size.toLong(), bytes.size.toLong())
        if (!result.ok) error("Thermal LAN send failed: ${result.reason.ifBlank { result.error }}")
    }

    fun sendThermalBluetooth(address: String, bytes: ByteArray, onProgress: ((Long, Long) -> Unit)? = null) {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: error("Bluetooth not supported")
        val device = adapter.getRemoteDevice(address)
        if (adapter.isDiscovering) adapter.cancelDiscovery()
        val socket = runCatching { device.createRfcommSocketToServiceRecord(bluetoothSppUuid) }
            .recoverCatching {
                val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                method.invoke(device, 1) as android.bluetooth.BluetoothSocket
            }
            .getOrElse { throw IllegalStateException("Unable to create Bluetooth socket: ${it.message}", it) }
        socket.use { bt ->
            bt.connect()
            bt.outputStream.use { os ->
                writeChunked(os, bytes, onProgress)
                os.flush()
            }
        }
    }

    fun sendThermalUsb(context: Context, vendorId: Int, productId: Int, deviceId: Int?, bytes: ByteArray, onProgress: ((Long, Long) -> Unit)? = null) {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: error("USB host not available")
        val device = resolveUsbDevice(manager, vendorId, productId, deviceId) ?: error("USB printer is not connected")
        if (!manager.hasPermission(device)) error("USB permission not granted for ${device.deviceName}")
        val usbInterface = selectUsbInterface(device) ?: error("No USB print interface was found")
        val endpoint = findUsbOutEndpoint(usbInterface) ?: error("No USB OUT endpoint is available")
        val connection = manager.openDevice(device) ?: error("Unable to open USB printer connection")
        try {
            if (!connection.claimInterface(usbInterface, true)) error("Unable to claim USB printer interface")
            writeUsbBuffer(connection, endpoint, bytes, onProgress)
        } finally {
            runCatching { connection.releaseInterface(usbInterface) }
            connection.close()
        }
    }

    fun sendBluetoothText(address: String, text: String, payload: PrintPayload, onProgress: ((Long, Long) -> Unit)? = null) {
        // Plain text by contract: keep the PCL framing.
        sendBluetoothBytes(address, text.toByteArray(Charsets.UTF_8), payload, DocumentLanguage.PCL_TEXT, onProgress)
    }

    fun sendBluetoothBytes(
        address: String,
        bytes: ByteArray,
        payload: PrintPayload,
        language: DocumentLanguage = DocumentLanguage.UNKNOWN,
        onProgress: ((Long, Long) -> Unit)? = null
    ) {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: error("Bluetooth not supported")
        val device = adapter.getRemoteDevice(address)
        if (adapter.isDiscovering) adapter.cancelDiscovery()
        val socket = runCatching { device.createRfcommSocketToServiceRecord(bluetoothSppUuid) }
            .recoverCatching {
                val method = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                method.invoke(device, 1) as android.bluetooth.BluetoothSocket
            }
            .getOrElse { throw IllegalStateException("Unable to create Bluetooth socket: ${it.message}", it) }
        socket.use { bt ->
            bt.connect()
            bt.outputStream.use { os ->
                val totalCopies = payload.copies.coerceAtLeast(1)
                // Same framing builder as the RAW path: UNKNOWN derives the document
                // language from the payload bytes (PDF payloads are never framed as PCL).
                val resolvedLanguage = resolveDocumentLanguage(language, bytes)
                repeat(totalCopies) {
                    os.write(buildPjlPrefix(payload.copy(copies = 1), resolvedLanguage))
                    writeChunked(os, bytes, onProgress)
                    os.write(buildPjlSuffix())
                }
                os.flush()
            }
        }
    }

    fun sendUsbText(context: Context, vendorId: Int, productId: Int, deviceId: Int?, text: String, payload: PrintPayload, onProgress: ((Long, Long) -> Unit)? = null) {
        // Plain text by contract: keep the PCL framing.
        sendUsbBytes(context, vendorId, productId, deviceId, text.toByteArray(Charsets.UTF_8), payload, DocumentLanguage.PCL_TEXT, onProgress)
    }

    fun sendUsbBytes(
        context: Context,
        vendorId: Int,
        productId: Int,
        deviceId: Int?,
        bytes: ByteArray,
        payload: PrintPayload,
        language: DocumentLanguage = DocumentLanguage.UNKNOWN,
        onProgress: ((Long, Long) -> Unit)? = null
    ) {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: error("USB host not available")
        val device = resolveUsbDevice(manager, vendorId, productId, deviceId) ?: error("USB printer is not connected")
        if (!manager.hasPermission(device)) error("USB permission not granted for ${device.deviceName}")
        val usbInterface = selectUsbInterface(device) ?: error("No USB print interface was found")
        val endpoint = findUsbOutEndpoint(usbInterface) ?: error("No USB OUT endpoint is available")
        val connection = manager.openDevice(device) ?: error("Unable to open USB printer connection")
        try {
            if (!connection.claimInterface(usbInterface, true)) {
                error("Unable to claim USB printer interface")
            }
            val totalCopies = payload.copies.coerceAtLeast(1)
            // Same framing builder as the RAW path: UNKNOWN derives the document
            // language from the payload bytes (PDF payloads are never framed as PCL).
            val resolvedLanguage = resolveDocumentLanguage(language, bytes)
            repeat(totalCopies) {
                writeUsbBuffer(connection, endpoint, buildPjlPrefix(payload.copy(copies = 1), resolvedLanguage))
                writeUsbBuffer(connection, endpoint, bytes, onProgress)
                writeUsbBuffer(connection, endpoint, buildPjlSuffix())
            }
        } finally {
            runCatching { connection.releaseInterface(usbInterface) }
            connection.close()
        }
    }

    fun sendLpdBytes(ip: String, bytes: ByteArray, jobName: String, onProgress: ((Long, Long) -> Unit)? = null) {
        if (!RustNetBridge.isRuntimeLoaded()) error("Rust runtime is required for LPD transport.")
        onProgress?.invoke(0L, bytes.size.toLong())
        val result = RustNetBridge.lpdSend(
            host = ip,
            queue = "lp",
            jobName = jobName,
            timeoutMs = 7000,
            payload = bytes
        )
        onProgress?.invoke(bytes.size.toLong(), bytes.size.toLong())
        if (!result.ok) {
            if (result.outcome == "uncertain") {
                // Data body reached the printer but the final LPD ack was lost — the job
                // may print. Never retry automatically; surface the honest state.
                throw IllegalStateException(
                    "نتيجة إرسال LPD غير مؤكدة — وصلت البيانات للطابعة وانقطع الإقرار النهائي؛ تحقق من الطابعة قبل إعادة المحاولة."
                )
            }
            error("Rust LPD send failed: ${result.reason.ifBlank { result.error }}")
        }
    }

    fun sendIppPdf(ippUrl: String, pdfBytes: ByteArray, onProgress: ((Long, Long) -> Unit)? = null) {
        val uri = runCatching { Uri.parse(ippUrl) }.getOrElse { error ->
            throw IllegalStateException("Invalid IPP URL: $ippUrl (${error.message})")
        }
        val host = uri.host?.trim()?.trimEnd('.')
            ?: throw IllegalStateException("IPP URL is missing host: $ippUrl")
        val port = when {
            uri.port > 0 -> uri.port
            uri.scheme.equals("https", true) -> 443
            else -> 631
        }
        val path = uri.path.orEmpty().ifBlank { "/" }
        val protocolHint = if (uri.scheme.equals("https", true)) "IPPS" else "IPP"
        onProgress?.invoke(0L, pdfBytes.size.toLong())
        val result = RustNetBridge.ippPrintJob(
            endpoint = RustNetBridge.IppEndpoint(
                host = host,
                port = port,
                path = path,
                serviceType = "_ipp._tcp.local",
                protocolHint = protocolHint
            ),
            documentName = "TolbaPrint-Job",
            mimeType = "application/pdf",
            copies = 1,
            payload = pdfBytes,
            timeoutMs = 7000
        )
        onProgress?.invoke(pdfBytes.size.toLong(), pdfBytes.size.toLong())
        if (!result.ok) {
            error("IPP Print-Job failed: ${result.reason} [class=${result.classification}, http=${result.httpStatus}, ipp=${result.ippStatusCode}:${result.ippStatusText}]")
        }
    }

    fun openPortsSummary(ip: String, timeoutMs: Int = 350): String {
        val scan = PortScan.of(
            listOf(9100, 631, 515, 80, 443).map { port -> port to isPortOpenAnswer(ip, port, timeoutMs) }
        )
        return when {
            scan.open.isNotEmpty() -> scan.open.joinToString(", ")
            scan.engineFailed -> "تعذر السؤال عن المنافذ: ${scan.firstFailure}"
            else -> "No known ports"
        }
    }

    fun writeBytesToFile(file: File, bytes: ByteArray) {
        file.outputStream().use { it.write(bytes) }
    }

    private fun requireAck(input: InputStream) {
        val ack = input.read()
        if (ack != 0) error("LPD rejected job")
    }

    private fun resolveUsbDevice(manager: UsbManager, vendorId: Int, productId: Int, deviceId: Int?): UsbDevice? {
        return manager.deviceList.values.firstOrNull { device ->
            (deviceId != null && device.deviceId == deviceId) ||
                (device.vendorId == vendorId && device.productId == productId)
        }
    }

    private fun selectUsbInterface(device: UsbDevice): UsbInterface? {
        return (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .firstOrNull { usb ->
                usb.interfaceClass == UsbConstants.USB_CLASS_PRINTER || findUsbOutEndpoint(usb) != null
            }
    }

    private fun findUsbOutEndpoint(usbInterface: UsbInterface): UsbEndpoint? {
        return (0 until usbInterface.endpointCount)
            .map { usbInterface.getEndpoint(it) }
            .firstOrNull { endpoint ->
                endpoint.direction == UsbConstants.USB_DIR_OUT &&
                    (endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK || endpoint.type == UsbConstants.USB_ENDPOINT_XFER_INT)
            }
    }

    private fun writeUsbBuffer(connection: UsbDeviceConnection, endpoint: UsbEndpoint, bytes: ByteArray, onProgress: ((Long, Long) -> Unit)? = null) {
        var offset = 0
        while (offset < bytes.size) {
            val chunkSize = min(4096, bytes.size - offset)
            val sent = connection.bulkTransfer(endpoint, bytes, offset, chunkSize, 7000)
            if (sent <= 0) error("USB bulk transfer failed")
            offset += sent
            onProgress?.invoke(offset.toLong(), bytes.size.toLong())
        }
    }

    private fun writeChunked(os: java.io.OutputStream, bytes: ByteArray, onProgress: ((Long, Long) -> Unit)? = null) {
        val chunkSize = 8192
        var sent = 0
        while (sent < bytes.size) {
            val toWrite = min(chunkSize, bytes.size - sent)
            os.write(bytes, sent, toWrite)
            sent += toWrite
            onProgress?.invoke(sent.toLong(), bytes.size.toLong())
        }
    }

    /** Spec 51.7: the favicon catalog. Empty until the catalog asset carries real digests; an empty catalog fetches nothing. */
    @Volatile var faviconCatalog: com.mtolba.printerhubpro.core.FaviconCatalog = com.mtolba.printerhubpro.core.FaviconCatalog.EMPTY

    /** The device's own icon bytes (at most 32 KB), or null. One GET, no redirects, private LAN or https only. */
    internal fun fetchFaviconBytes(ip: String, web80: Boolean, web443: Boolean): ByteArray? {
        if (faviconCatalog.isEmpty) return null
        val url = when {
            web80 -> "http://$ip/favicon.ico"
            web443 -> "https://$ip/favicon.ico"
            else -> return null
        }
        if (!CleartextPolicy.allows(url)) return null
        return runCatching {
            val c = (URL(url).openConnection() as? HttpURLConnection) ?: return@runCatching null
            c.instanceFollowRedirects = false
            c.connectTimeout = 1_500
            c.readTimeout = 1_500
            c.requestMethod = "GET"
            try {
                if (c.responseCode !in 200..299) return@runCatching null
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                c.inputStream.use { input ->
                    while (out.size() < 32 * 1024) {
                        val n = input.read(buf, 0, min(buf.size, 32 * 1024 - out.size()))
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
                out.toByteArray().takeIf { it.isNotEmpty() }
            } finally {
                c.disconnect()
            }
        }.getOrNull()
    }

    private var lastFavicon: Pair<String, com.mtolba.printerhubpro.core.FaviconMatch?>? = null

    /** The catalog match for this host's icon, fetched once per host and scan call. Null when nothing matches. */
    private fun faviconFor(ip: String, web80: Boolean, web443: Boolean): com.mtolba.printerhubpro.core.FaviconMatch? {
        lastFavicon?.takeIf { it.first == ip }?.let { return it.second }
        val match = fetchFaviconBytes(ip, web80, web443)?.let { faviconCatalog.lookupBytes(it) }
        lastFavicon = ip to match
        return match
    }

    private fun fetchWebIdentity(url: String, aggressive: Boolean): WebIdentity {
        val target = url.trim()
        if (target.isBlank()) return WebIdentity()
        // Spec 22.1: plain http:// only to a private LAN host.
        if (!CleartextPolicy.allows(target)) return WebIdentity()
        return runCatching {
            val connection = (URL(target).openConnection() as? HttpURLConnection)
                ?: return@runCatching WebIdentity()
            connection.apply {
                instanceFollowRedirects = false
                connectTimeout = 1_500
                readTimeout = 1_500
                requestMethod = "GET"
                setRequestProperty("User-Agent", "TolbaPrint/1.0 printer-identity-probe")
                setRequestProperty("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.1")
            }
            try {
                val responseCode = connection.responseCode
                if (responseCode !in 200..299) return@runCatching WebIdentity(server = connection.getHeaderField("Server").orEmpty())
                val maxBytes = if (aggressive) 128 * 1024 else 24 * 1024
                val bytes = connection.inputStream.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (output.size() < maxBytes) {
                        val read = input.read(buffer, 0, min(buffer.size, maxBytes - output.size()))
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                    }
                    output.toByteArray()
                }
                val body = bytes.toString(Charsets.UTF_8)
                val title = Regex("<title[^>]*>\\s*(.*?)\\s*</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(body)?.groupValues?.getOrNull(1)
                    ?.replace(Regex("\\s+"), " ")
                    ?.trim()
                    .orEmpty()
                WebIdentity(
                    title = title.take(180),
                    server = connection.getHeaderField("Server").orEmpty().take(180),
                    body = body.take(maxBytes)
                )
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(WebIdentity())
    }

    private fun buildCapabilities(
        raw: Boolean,
        ipp: Boolean,
        lpd: Boolean,
        web: Boolean,
        snmp: SnmpMetadata?,
        proven: Set<String> = emptySet()
    ): String {
        val items = buildList {
            // Spec 3.3: "IPP (port only)" is not the same claim as "IPP".
            if (raw) add(ProbeBudget.capabilityLabel("RAW", "RAW" in proven))
            if (ipp) add(ProbeBudget.capabilityLabel("IPP", "IPP" in proven))
            if (lpd) add(ProbeBudget.capabilityLabel("LPD", "LPD" in proven))
            if (web) add("WEB")
            if (snmp != null) add("SNMP")
            snmp?.capabilities?.takeIf { it.isNotBlank() }?.let { add(it) }
        }
        return items.joinToString(" | ")
    }

    private fun recommendPreset(brand: String, capabilities: String): String {
        return when {
            capabilities.contains("COLOR", true) -> "Color Photo"
            brand.equals("Brother", true) || brand.equals("HP", true) -> "Office Mono"
            else -> "Quick Draft"
        }
    }

    private fun detectBrand(text: String): String {
        val t = text.lowercase(Locale.US)
        return when {
            "samsung" in t || "syncthru" in t -> "Samsung"
            "hewlett-packard" in t || " hp " in " $t " || "laserjet" in t || "officejet" in t || "hp ews" in t -> "HP"
            "brother" in t || "bradmin" in t -> "Brother"
            "canon" in t || "ir-adv" in t || "imageclass" in t -> "Canon"
            "epson" in t || "esc/pr" in t -> "Epson"
            "xerox" in t || "centreware" in t -> "Xerox"
            "ricoh" in t || "lanier" in t -> "Ricoh"
            "kyocera" in t || "utax" in t -> "Kyocera"
            "lexmark" in t -> "Lexmark"
            "konica" in t || "bizhub" in t -> "Konica Minolta"
            else -> ""
        }
    }

    private fun detectModel(text: String): String {
        val regexes = listOf(
            Regex("(Samsung\\s+[A-Za-z0-9\\-_/]+)", RegexOption.IGNORE_CASE),
            Regex("(HP\\s+[A-Za-z0-9\\-_/ ]{2,40})", RegexOption.IGNORE_CASE),
            Regex("(Brother\\s+[A-Za-z0-9\\-_/]+)", RegexOption.IGNORE_CASE),
            Regex("(Canon\\s+[A-Za-z0-9\\-_/ ]{2,40})", RegexOption.IGNORE_CASE),
            Regex("(Xerox\\s+[A-Za-z0-9\\-_/ ]{2,40})", RegexOption.IGNORE_CASE),
            Regex("(Ricoh\\s+[A-Za-z0-9\\-_/ ]{2,40})", RegexOption.IGNORE_CASE),
            Regex("(Kyocera\\s+[A-Za-z0-9\\-_/ ]{2,40})", RegexOption.IGNORE_CASE),
            Regex("(MFC-[A-Za-z0-9\\-]+)", RegexOption.IGNORE_CASE),
            Regex("(HL-[A-Za-z0-9\\-]+)", RegexOption.IGNORE_CASE),
            Regex("(imageRUNNER\\s+[A-Za-z0-9\\-_/ ]{2,40})", RegexOption.IGNORE_CASE)
        )
        return regexes.firstNotNullOfOrNull { it.find(text)?.groupValues?.getOrNull(1)?.trim() }.orEmpty()
    }

    /**
     * Builds the PJL session prefix for a framing transport (RAW 9100 / USB / BT).
     * The PJL SET lines are emitted for every [DocumentLanguage] (PJL stays the
     * active session language and applies the job settings). What differs is the
     * language hand-off:
     *
     * - [DocumentLanguage.PCL_TEXT]: "ENTER LANGUAGE=PCL" + the PCL tray-select
     *   escape — correct for plain PCL text jobs.
     * - [DocumentLanguage.PDF] / [DocumentLanguage.UNKNOWN]: NO ENTER line at all.
     *   PDF streams are auto-detected by the printer's interpreter via the %PDF-
     *   header; declaring "ENTER LANGUAGE=PCL" corrupts the job on PCL-honoring
     *   printers (the PCL interpreter would consume the PDF bytes as garbage).
     *   We deliberately do NOT declare "ENTER LANGUAGE=PDF" either — explicit PDF
     *   entry support is printer-specific, so interpreter auto-detection (no ENTER
     *   at all) is the safe default for PDF and unknown/octet-stream payloads.
     */
    internal fun buildPjlPrefix(payload: PrintPayload, language: DocumentLanguage): ByteArray {
        // 6.13-6.18: PJL's own tokens, from the keyword the user chose. The enum fallback keeps a
        // preset or an older record sending exactly what it sent before.
        val tray = when (
            payload.paperSourceWire.trim().ifEmpty {
                com.mtolba.printerhubpro.printing.PaperSourceCatalog.wire(payload.paperSource)
            }
        ) {
            "tray-1" -> "TRAY1"
            "tray-2" -> "TRAY2"
            "multipurpose" -> "MPTRAY"
            "manual" -> "MANUAL"
            "tray-3" -> "TRAY3"
            "roll" -> "ROLL"
            else -> "AUTO"
        }
        val orientation = when (payload.orientation) {
            PageOrientation.PORTRAIT -> "PORTRAIT"
            PageOrientation.LANDSCAPE -> "LANDSCAPE"
        }
        val paper = when (payload.paperSize) {
            PaperSize.A4 -> "A4"
            PaperSize.LETTER -> "LETTER"
            PaperSize.LEGAL -> "LEGAL"
            PaperSize.A5 -> "A5"
            PaperSize.UNKNOWN -> ""
        }
        val quality = when (payload.quality) {
            PrintQuality.DRAFT -> "FASTRES1200"
            PrintQuality.NORMAL -> "600"
            PrintQuality.HIGH -> "1200"
            PrintQuality.UNKNOWN -> ""
        }
        val duplex = when (payload.duplexMode) {
            DuplexMode.AUTO -> ""
            DuplexMode.SIMPLEX -> "@PJL SET DUPLEX=OFF\r\n"
            DuplexMode.DUPLEX_LONG -> "@PJL SET DUPLEX=ON\r\n@PJL SET BINDING=LONGEDGE\r\n"
            DuplexMode.DUPLEX_SHORT -> "@PJL SET DUPLEX=ON\r\n@PJL SET BINDING=SHORTEDGE\r\n"
        }
        val color = when (payload.colorMode) {
            ColorMode.AUTO -> ""
            ColorMode.MONO -> "@PJL SET RENDERMODE=GRAYSCALE\r\n"
            ColorMode.COLOR -> "@PJL SET RENDERMODE=COLOR\r\n"
        }
        val builder = StringBuilder()
        builder.append("\u001B%-12345X@PJL JOB NAME=\"TolbaPrint\"\r\n")
        builder.append("@PJL SET COPIES=${payload.copies.coerceAtLeast(1)}\r\n")
        builder.append("@PJL SET ORIENTATION=$orientation\r\n")
        // UNKNOWN: the whole line is left out, never sent with an empty value.
        if (paper.isNotEmpty()) builder.append("@PJL SET PAPER=$paper\r\n")
        if (quality.isNotEmpty()) builder.append("@PJL SET RESOLUTION=$quality\r\n")
        builder.append("@PJL SET MEDIASOURCE=$tray\r\n")
        builder.append(duplex)
        builder.append(color)
        when (language) {
            DocumentLanguage.PCL_TEXT -> {
                builder.append("@PJL ENTER LANGUAGE=PCL\r\n")
                builder.append(pclTrayPrefix(payload))
            }
            // PDF and unknown/octet-stream: interpreter auto-detection. See KDoc.
            DocumentLanguage.PDF, DocumentLanguage.UNKNOWN -> Unit
        }
        return builder.toString().toByteArray(Charsets.US_ASCII)
    }

    /** UEL end-of-job marker shared by every framed segment (RAW/USB/BT). */
    internal fun buildPjlSuffix(): ByteArray = "\r\n\u001B%-12345X".toByteArray(Charsets.US_ASCII)

    /**
     * Assembles the wire frame for a framing transport: [buildPjlPrefix] + the
     * payload bytes (binary integrity preserved — never re-encoded) + [buildPjlSuffix],
     * repeated once per copy. Collation is achieved BY CONSTRUCTION: each copy is a
     * separate self-contained framed segment, so the printer emits copy 1 completely
     * before copy 2 regardless of printer-side collate support.
     *
     * [language] resolves via [resolveDocumentLanguage]: [DocumentLanguage.UNKNOWN]
     * derives the language from the payload bytes, so generic byte senders (which do
     * not know the document kind) get correct framing automatically.
     */
    internal fun frameRawJobPayload(
        bytes: ByteArray,
        payload: PrintPayload,
        language: DocumentLanguage = DocumentLanguage.UNKNOWN
    ): ByteArray {
        val resolvedLanguage = resolveDocumentLanguage(language, bytes)
        val totalCopies = payload.copies.coerceAtLeast(1)
        val out = ByteArrayOutputStream()
        repeat(totalCopies) {
            out.write(buildPjlPrefix(payload.copy(copies = 1), resolvedLanguage))
            out.write(bytes)
            out.write(buildPjlSuffix())
        }
        return out.toByteArray()
    }

    /**
     * 6.13-6.18: the PCL5 paper-source escape, from the keyword the user chose.
     *
     * The codes are the PCL5 `ESC&l#H` table as this app has always used it: 1 upper tray, 2 manual
     * feed, 4 lower tray, 5 multipurpose tray. A source that table has no code for - a third tray,
     * roll feed, an envelope feeder - sends no escape at all rather than the wrong tray, because the
     * one thing worse than a tray the user did not pick is a tray they did not pick while the app
     * says they did.
     */
    private fun pclTrayPrefix(payload: PrintPayload): String {
        val wire = payload.paperSourceWire.trim().ifEmpty {
            com.mtolba.printerhubpro.printing.PaperSourceCatalog.wire(payload.paperSource)
        }
        return when (wire) {
            "tray-1" -> "\u001B&l1H"
            "tray-2" -> "\u001B&l4H"
            "multipurpose" -> "\u001B&l5H"
            "manual" -> "\u001B&l2H"
            else -> ""
        }
    }

    private fun extractTitle(html: String): String {
        val regex = Regex("<title>(.*?)</title>", RegexOption.IGNORE_CASE)
        return regex.find(html)?.groupValues?.getOrNull(1)?.replace("\\s+".toRegex(), " ")?.trim().orEmpty()
    }

    private fun querySnmpMetadata(
        host: String,
        community: String,
        timeoutMs: Int,
        v3: SnmpV3Credentials = SnmpV3Credentials()
    ): SnmpMetadata? {
        // 51.9: a printer with SNMP v3 enabled ignores community requests, so v3 goes first
        // when the user configured it. v1/v2c stays the path for everything else.
        if (v3.isUsable) {
            val v3Result = SnmpV3Client.probe(host, v3, timeoutMs)
            if (v3Result.ok) {
                val sysDescr = v3Result.values["sysDescr"].orEmpty()
                val deviceDescr = v3Result.values["hrDeviceDescr"].orEmpty()
                val printerName = v3Result.values["prtGeneralPrinterName"].orEmpty()
                val combined = listOf(sysDescr, deviceDescr, printerName).joinToString(" ")
                return SnmpMetadata(
                    sysDescr = sysDescr,
                    hrDeviceDescr = deviceDescr,
                    sysName = "",
                    location = "",
                    printerName = printerName,
                    serial = "",
                    model = deviceDescr.ifBlank { sysDescr },
                    mac = "",
                    capabilities = snmpCapabilities(combined)
                )
            }
        }
        return runCatching {
            if (!RustNetBridge.isRuntimeLoaded()) {
                return@runCatching null
            }
            val traceId = "SNMP_${System.currentTimeMillis()}"
            val rustResult = RustNetBridge.snmpProbe(
                host = host,
                community = community.ifBlank { "public" },
                timeoutMs = timeoutMs.coerceAtLeast(1200),
                requestTraceId = traceId
            )
            val combined = listOf(
                rustResult.sysDescr,
                rustResult.sysName,
                rustResult.printerName,
                rustResult.model,
                rustResult.hrDeviceDescr
            ).joinToString(" ")
            val caps = listOf(
                snmpCapabilities(combined),
                if (rustResult.trayCount > 0) "TrayTelemetry" else ""
            ).filter { it.isNotBlank() }.joinToString(" ")
            if (!rustResult.ok && combined.isBlank()) {
                return@runCatching null
            }
            SnmpMetadata(
                sysDescr = rustResult.sysDescr,
                hrDeviceDescr = rustResult.hrDeviceDescr,
                sysName = rustResult.sysName,
                location = rustResult.sysLocation,
                printerName = rustResult.printerName,
                serial = rustResult.serial,
                model = rustResult.model.ifBlank { rustResult.hrDeviceDescr },
                mac = "",
                capabilities = caps
            )
        }.getOrNull()
    }

    /** 51.9: the capability words the identity text itself supports, nothing inferred. */
    private fun snmpCapabilities(combined: String): String = buildString {
        if (combined.contains("duplex", true)) append("Duplex ")
        if (combined.contains("color", true)) append("Color ")
        if (combined.contains("pcl", true)) append("PCL ")
        if (combined.contains("postscript", true)) append("PS ")
    }.trim()

    /** 51.9: the v3 credentials from settings, or an unusable placeholder when not set. */
    internal fun snmpV3From(settings: AppSettings): SnmpV3Credentials = SnmpV3Credentials(
        user = settings.snmpV3User,
        authProtocol = when (settings.snmpV3Auth.trim().uppercase(Locale.US)) {
            "MD5" -> SnmpV3Auth.MD5
            "SHA", "SHA1" -> SnmpV3Auth.SHA1
            else -> SnmpV3Auth.NONE
        },
        authPassphrase = settings.snmpV3AuthPass
    )

    private fun normalizeMac(value: String): String {
        val clean = value.filter { it.isLetterOrDigit() }
        if (clean.length != 12) return value.trim()
        return clean.chunked(2).joinToString(":") { it.uppercase(Locale.US) }
    }

    // Documented stub retained for the LAN channel's hint-enrichment path: real NsdManager
    // based mDNS discovery lives in core/MdnsDiscovery.kt and runs as its own "MDNS"
    // channel in AndroidDiscoveryTools.discoverAll (gated by settings.mdnsEnabled).
    private fun discoverMdns(timeoutMs: Int): List<MdnsServiceResult> {
        return emptyList()
    }

    private fun mergeMdns(existing: MdnsServiceResult?, incoming: MdnsServiceResult): MdnsServiceResult {
        if (existing == null) return incoming
        return MdnsServiceResult(
            instanceName = incoming.instanceName.ifBlank { existing.instanceName },
            hostName = incoming.hostName.ifBlank { existing.hostName },
            ip = incoming.ip.ifBlank { existing.ip },
            serviceType = listOf(existing.serviceType, incoming.serviceType).filter { it.isNotBlank() }.distinct().joinToString(" | "),
            port = if (incoming.port != 0) incoming.port else existing.port,
            txtRecords = (existing.txtRecords + incoming.txtRecords).distinct()
        )
    }

    private fun buildMdnsQuery(service: String, id: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x00, id.toByte(), 0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00))
        encodeDnsName(service).forEach { out.write(it.toInt()) }
        out.write(byteArrayOf(0x00, 0x0C, 0x00, 0x01))
        return out.toByteArray()
    }

    private fun parseMdns(data: ByteArray): List<MdnsServiceResult> {
        val reader = DnsReader(data)
        if (data.size < 12) return emptyList()
        reader.skip(4)
        val qd = reader.readU16()
        val an = reader.readU16()
        val ns = reader.readU16()
        val ar = reader.readU16()
        repeat(qd) {
            runCatching { reader.readName() }.getOrElse { return@repeat }
            runCatching { reader.skip(4) }.getOrElse { return@repeat }
        }
        val nameToIp = mutableMapOf<String, String>()
        val services = mutableMapOf<String, MutableMdns>()
        val total = an + ns + ar
        repeat(total) {
            runCatching {
                val name = reader.readName()
                val type = reader.readU16()
                reader.skip(2) // class
                reader.skip(4) // ttl
                val rdLength = reader.readU16()
                when (type) {
                    1 -> {
                        if (rdLength >= 4) {
                            val ip = listOf(reader.readU8(), reader.readU8(), reader.readU8(), reader.readU8()).joinToString(".")
                            nameToIp[name.trimEnd('.')] = ip
                        } else {
                            reader.skip(rdLength)
                        }
                    }
                    12 -> {
                        runCatching { reader.readName() }.getOrNull()?.let { target ->
                            val entry = services.getOrPut(target.trimEnd('.')) { MutableMdns(instanceName = target.trimEnd('.')) }
                            entry.serviceType = name.trimEnd('.')
                        } ?: reader.skip(rdLength)
                    }
                    33 -> {
                        if (rdLength >= 6) {
                            reader.skip(4)
                            val port = reader.readU16()
                            val target = reader.readName().trimEnd('.')
                            val entry = services.getOrPut(name.trimEnd('.')) { MutableMdns(instanceName = name.trimEnd('.')) }
                            entry.hostName = target
                            entry.port = port
                        } else {
                            reader.skip(rdLength)
                        }
                    }
                    16 -> {
                        val end = reader.position + rdLength
                        val txt = mutableListOf<String>()
                        while (reader.position < end && reader.position + 1 <= data.size) {
                            val len = reader.readU8()
                            if (len <= 0) break
                            if (reader.position + len <= data.size) {
                                txt += String(reader.readBytes(len), Charsets.UTF_8)
                            } else {
                                break
                            }
                        }
                        val entry = services.getOrPut(name.trimEnd('.')) { MutableMdns(instanceName = name.trimEnd('.')) }
                        entry.txtRecords.addAll(txt)
                        reader.position = end // Ensure we skip to end even if parsing failed
                    }
                    else -> reader.skip(rdLength)
                }
            }.getOrElse {
                // Skip malformed records
                runCatching { reader.skip(reader.readU16()) }
            }
        }
        return services.values.map { item ->
            val host = item.hostName.trimEnd('.')
            MdnsServiceResult(
                instanceName = item.instanceName,
                hostName = item.hostName,
                ip = nameToIp[host].orEmpty().ifBlank { resolveHostAddress(host).orEmpty() },
                serviceType = item.serviceType,
                port = item.port,
                txtRecords = item.txtRecords.toList()
            )
        }
    }

    private fun encodeDnsName(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        name.trim('.').split('.').forEach { label ->
            out.write(label.length)
            out.write(label.toByteArray(Charsets.UTF_8))
        }
        out.write(0)
        return out.toByteArray()
    }
}

data class WebIdentity(
    val title: String = "",
    val server: String = "",
    val body: String = ""
)

data class SnmpMetadata(
    val sysDescr: String = "",
    /** 51.9: hrDeviceDescr, kept apart from the model so the fingerprint can weigh it. */
    val hrDeviceDescr: String = "",
    val sysName: String = "",
    val location: String = "",
    val printerName: String = "",
    val serial: String = "",
    val model: String = "",
    val mac: String = "",
    val capabilities: String = ""
)

data class MdnsServiceResult(
    val instanceName: String = "",
    val hostName: String = "",
    val ip: String = "",
    val serviceType: String = "",
    val port: Int = 0,
    val txtRecords: List<String> = emptyList()
)

private data class MutableMdns(
    val instanceName: String,
    var hostName: String = "",
    var serviceType: String = "",
    var port: Int = 0,
    val txtRecords: MutableList<String> = mutableListOf()
)

private class BerReader(private val data: ByteArray) {
    var position: Int = 0

    private fun hasMore(count: Int = 1): Boolean = position + count <= data.size

    fun readTag(expected: Int) {
        val tag = readAnyTag()
        if (tag != expected) throw IllegalStateException("Unexpected BER tag: $tag (expected $expected)")
    }

    fun readAnyTag(): Int = if (hasMore()) readU8() else -1

    fun readLength(): Int {
        if (!hasMore()) return 0
        val first = readU8()
        if (first and 0x80 == 0) return first
        val count = first and 0x7F
        if (count > 4 || !hasMore(count)) return 0
        var value = 0
        repeat(count) { value = (value shl 8) or readU8() }
        return value
    }

    fun skipCurrentValue() {
        val len = readLength()
        if (hasMore(len)) {
            position += len
        } else {
            position = data.size
        }
    }

    fun readBytes(length: Int): ByteArray {
        val actualLen = length.coerceAtMost(data.size - position).coerceAtLeast(0)
        val result = data.copyOfRange(position, position + actualLen)
        position += actualLen
        return result
    }

    private fun readU8(): Int = if (hasMore()) data[position++].toInt() and 0xFF else 0
}

private class DnsReader(private val data: ByteArray) {
    var position: Int = 0

    private fun hasMore(count: Int = 1): Boolean = position + count <= data.size

    fun skip(count: Int) {
        position = (position + count).coerceAtMost(data.size)
    }

    fun readU8(): Int = if (hasMore()) data[position++].toInt() and 0xFF else 0

    fun readU16(): Int = (readU8() shl 8) or readU8()

    fun readBytes(length: Int): ByteArray {
        val actualLen = length.coerceAtMost(data.size - position).coerceAtLeast(0)
        val out = data.copyOfRange(position, position + actualLen)
        position += actualLen
        return out
    }

    fun readName(offset: Int = position): String {
        var cursor = offset
        var jumped = false
        val labels = mutableListOf<String>()
        var visited = 0 // Prevent infinite loops on malformed pointers
        val maxVisited = 128

        while (cursor < data.size && visited < maxVisited) {
            visited++
            val len = data[cursor].toInt() and 0xFF
            if (len == 0) {
                cursor++
                if (!jumped) position = cursor
                break
            }
            if ((len and 0xC0) == 0xC0) {
                if (cursor + 1 >= data.size) break
                val pointer = ((len and 0x3F) shl 8) or (data[cursor + 1].toInt() and 0xFF)
                if (!jumped) position = cursor + 2
                cursor = pointer
                jumped = true
                continue
            }
            cursor++
            if (cursor + len > data.size) break
            val label = String(data.copyOfRange(cursor, cursor + len), Charsets.UTF_8)
            labels += label
            cursor += len
            if (!jumped) position = cursor
        }
        return labels.joinToString(".")
    }
}

fun InputStream.readFully(): ByteArray {
    val buffer = ByteArrayOutputStream()
    val data = ByteArray(8192)
    while (true) {
        val n = read(data)
        if (n == -1) break
        buffer.write(data, 0, n)
    }
    return buffer.toByteArray()
}


