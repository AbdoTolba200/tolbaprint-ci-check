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
import com.mtolba.printerhubpro.core.DeviceOffer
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
import com.mtolba.printerhubpro.nativecore.DiscoveryChannelUnavailable
import com.mtolba.printerhubpro.nativecore.RustNetBridge
import com.mtolba.printerhubpro.printing.PrintOutcomeUncertainException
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
import org.json.JSONObject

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
    val narrowed: Boolean,
    /**
     * "wifi", "ethernet", "cellular", "vpn", "tethered" or "unknown": what kind of network this
     * range came from, as the engine labelled it. Blank for a range the user typed.
     */
    val transport: String = ""
)

data class LanSweep(
    val devices: List<PrinterDevice>,
    /** The sweep did not run; nothing was scanned. */
    val refused: Boolean = false,
    /** Why it did not run: the engine's refusal code, or NO_USABLE_INTERFACE / ENGINE_UNAVAILABLE / SUBNET_CHOICE_FAILED. */
    val refusalCode: String = "",
    /** The sweep's deadline stopped it before every host in range was checked. */
    val truncated: Boolean = false,
    /**
     * Situation 21: why the result is not the whole answer - the deadline, or a network that moved
     * under the sweep. "" when nothing cut it short. A screen that says the search stopped early
     * without saying why leaves the person to guess.
     */
    val truncationReason: String = "",
    val hostsInRange: Int = 0,
    val hostsNotReached: Int = 0,
    /** The engine's own detail for a refusal (for NO_USABLE_INTERFACE: why there was no range). */
    val refusalDetail: String = "",
    /** What the sweep covered. Null only when no sweep ran. */
    val coverage: SweepCoverage? = null,
    /**
     * Every range this sweep covered, one per network the phone is on plus a range the user saved.
     * [coverage] is the first of these, kept so a reader that shows one range keeps working. A screen
     * that says what was searched must read this list: two networks searched and one named is a lie
     * about where the app looked.
     */
    val coverages: List<SweepCoverage> = emptyList()
)

/**
 * A notice row is the app explaining a channel it could not run - a permission it did not have, a
 * search that failed. It is not a device, and it is not something the network answered.
 */
fun isNoticeRow(device: PrinterDevice): Boolean = device.category.trim() == "Notice"

/**
 * Situation 11: what the sweep does with two answers from one address.
 *
 * The fold here used to be `byIp[it.ip] = it`, which kept whichever answer finished last: one
 * device silently replaced the other and the screen showed a printer that is a coin toss between
 * two. Keeping the more printer-like of the two would be the same guess with a nicer face, so a
 * collided address contributes no device row at all - and the sweep says what it saw instead of
 * dropping it.
 *
 * The sentence is the weaker one on purpose. Two answers are two devices only if something in them
 * distinguishes the devices, and nothing does: a probe result carries no stable identity of its own,
 * so the same device answering twice reads exactly like two devices. That is not hypothetical - two
 * ranges that both contain one address (the phone on two networks, or a saved range overlapping the
 * derived one) are probed twice, and when those ranges disagree on an interface neither probe is
 * bound, so both answers can come from the same machine. The row therefore says the address answered
 * inconsistently and names the case it cannot rule out.
 *
 * A blank address never collides: two answers with no address are two answers, not one address.
 */
internal data class SweepAnswers(
    /** One row per address that answered exactly once, in the order the answers arrived. */
    val devices: List<PrinterDevice>,
    /** One notice row per address that answered more than once. Never a device row. */
    val collisions: List<PrinterDevice>
)

/**
 * Situation 11: the sweep's own sentence for a host that announced two printers.
 *
 * The SSDP channel's sentence (SsdpDiscovery.twoPrintersNotice) says neither announcement is listed,
 * because there the channel's row is withdrawn. Here the device row comes from the probe and stays -
 * withdrawing a printer that answered the sweep would be the worse failure - so what is withdrawn is
 * only the announcements' identity for that address, and the row says exactly that.
 */
/**
 * Situation 4: did this web answer send the app somewhere other than the address it asked?
 *
 * Only the Location header decides, because it is the one thing the response actually said. A
 * relative Location ("/login") and a Location on the same host (an http-to-https redirect) are the
 * device answering about itself, so neither is a portal. Anything unparseable is not a claim either:
 * a redirect the app cannot read is not evidence that something intercepted it.
 */
/** One interface address a sweep was built for: the interface's name and the address it left by. */
internal data class SweepInterfaceUse(val name: String, val address: String)

/**
 * Situation 21: did the network move while the sweep ran?
 *
 * The sweep's ranges were built from the interfaces read before it started, and each range's probes
 * leave by the address it was built for. If that interface is gone, down, or carries a different
 * address now, the sweep covered a network the phone is no longer on - and its answer, however
 * complete, is about that network and not this one.
 *
 * Returns "" when nothing moved, and also when the sweep used no named interface: a sweep that left by
 * an unnamed interface has no fact to compare, and "I could not tell" is not "it changed".
 */
internal fun sweepInterfaceChange(used: List<SweepInterfaceUse>, now: List<InterfaceFact>): String {
    if (used.isEmpty()) return ""
    val moved = used.filter { use ->
        val still = now.firstOrNull { it.name == use.name }
        still == null || !still.isUp || still.addresses.none { it.address == use.address }
    }
    if (moved.isEmpty()) return ""
    val first = moved.first()
    val nowText = now.firstOrNull { it.name == first.name }
        ?.let { fact -> fact.addresses.joinToString(", ") { it.address }.ifBlank { "no address" } }
        ?: "the interface is gone"
    val names = moved.map { it.name }.distinct().joinToString(", ")
    return "The network changed while the search was running: $names was ${first.address} and is now " +
        "$nowText, so this search covered a network the phone is no longer on. Run it again."
}

internal fun redirectedSomewhereElse(askedAddress: String, location: String): Boolean {
    val target = location.trim()
    if (target.isEmpty()) return false
    val host = runCatching { java.net.URI(target).host.orEmpty() }.getOrDefault("").trim()
    if (host.isEmpty()) return false
    return !host.equals(askedAddress.trim(), ignoreCase = true)
}

/**
 * Situation 4, the withdrawn case: nothing answered at this address except a redirect somewhere else.
 * The row becomes this notice instead of a printer, and the notice says what it saw. The 200-with-a-
 * login-page portal leaves no such signal and is a known gap, not a covered case: it looks exactly
 * like a printer's own sign-in page.
 */
internal fun interceptedWebNotice(address: String, location: String): PrinterDevice =
    AndroidDiscoveryTools.discoveryNotice(
        channel = "WEB",
        title = "$address sent the app somewhere else",
        details = "$address answered the app's web request by sending it to $location, which is not " +
            "this address, and nothing else answered there. This looks like a network that wants a " +
            "sign-in before anything gets through, so it is not listed as a printer. A network page " +
            "that asks for a sign-in without redirecting looks the same to the app as a printer's own " +
            "page, so that case is not covered."
    )

/**
 * Situation 4, the kept case: the printer answered on a print port, and its web page was sent
 * somewhere else. The row stays - withdrawing a printer the person can print to would be worse than
 * the defect - and the notice says what the redirect showed.
 */
internal fun webPageWentElsewhereNotice(address: String, location: String): PrinterDevice =
    AndroidDiscoveryTools.discoveryNotice(
        channel = "WEB",
        title = "$address sent its web page somewhere else",
        details = "$address answered on a print port, so it is listed as a printer - but its web page " +
            "went to $location, which is not this address. This network may want a sign-in before the " +
            "web side works; printing itself may still work."
    )

internal fun twoPrintersAtOneAddressNotice(host: String): PrinterDevice =
    AndroidDiscoveryTools.discoveryNotice(
        channel = "SSDP",
        // The host is in the title because the notice row's pseudo address is seeded from channel and
        // title: two such hosts must not share one row.
        title = "$host announced two printers",
        details = "$host announced two printers in one search, so the app did not use either " +
            "announcement's identity for that address. A multifunction printer advertises its " +
            "embedded scanner under its own UUID, so the app prefers an announcement that describes a " +
            "printer - but when two of them describe printers there is nothing left to prefer, and it " +
            "cannot tell a second printer from a scanner. The row for this address comes from the " +
            "probe, not from these announcements."
    )

internal fun answersByAddress(probed: List<PrinterDevice>): SweepAnswers {
    val byAddress = linkedMapOf<String, MutableList<PrinterDevice>>()
    probed.forEachIndexed { index, answer ->
        val address = answer.ip.trim()
        // A blank address is not an address two answers can share, so each keeps its own key.
        val key = address.ifBlank { "blank-$index" }
        byAddress.getOrPut(key) { mutableListOf() }.add(answer)
    }
    val devices = byAddress.values.filter { it.size == 1 }.map { it.single() }
    val collisions = byAddress.filterValues { it.size > 1 }.keys.map { address ->
        AndroidDiscoveryTools.discoveryNotice(
            channel = "SWEEP",
            // The address is in the title, not only in the detail: the notice row's pseudo address is
            // seeded from channel and title, so two collided addresses in one sweep would otherwise
            // share one row and mergeByIdentity - which keys on the address - would collapse them and
            // drop the second. One address, one row.
            title = "$address answered inconsistently",
            details = "$address answered more than once in this search, so it is not listed as a " +
                "printer. The app cannot tell whether one device answered twice or two devices " +
                "share that address."
        )
    }
    return SweepAnswers(devices = devices, collisions = collisions)
}

/**
 * The sentence the scan toast carries.
 *
 * Notices are not counted as devices: "discovered 2 devices" when both rows are permission notices is a
 * statement about our own permissions dressed as a finding about the network. A sweep that stopped at
 * its deadline must not read as a finished answer either, so the empty case says which addresses were
 * checked rather than claiming the network is empty, and the truncation sentence follows it.
 */
fun scanResultSentence(devices: List<PrinterDevice>, report: LanSweep?): String {
    val realDevices = devices.count { !isNoticeRow(it) }
    val notices = devices.size - realDevices
    val truncated = report?.truncated == true
    val base = when {
        realDevices > 0 -> "تم اكتشاف $realDevices جهاز/طابعة."
        truncated -> "لم يُعثر على أجهزة في العناوين التي فُحصت."
        else -> "لم يُعثر على أجهزة."
    }
    val noticeLine = if (notices > 0) {
        " توجد $notices ملاحظة تشرح ما لم يستطع الاكتشاف تشغيله."
    } else {
        ""
    }
    return base + noticeLine + sweepSentenceSuffix(report)
}

/**
 * Situation 2: a refusal is not an empty network.
 *
 * The screen used to print the refusal code itself inside the Arabic sentence, so "the phone is not on
 * a local network" arrived as a machine word in brackets, the same shape of answer the person gets when
 * the network really is empty. Someone who cannot tell "you are not on Wi-Fi" from "there are no
 * printers here" concludes their printer is broken rather than their network.
 *
 * Each refusal the sweep can produce gets its own sentence, saying what happened and what to do. A code
 * this build does not know keeps the code and the detail, because an unknown refusal that reads as a
 * known one is worse than a machine word.
 */
internal fun refusalSentence(code: String, detail: String): String {
    val refusal = code.trim().ifBlank { "NO_SESSION" }
    return when (refusal) {
        // Row 51.89: "no usable interface" is four different situations, and only one of them is "the
        // phone is not on a local network". The engine's reason travels as the refusal detail, so the
        // sentence can say which one it is instead of sending the person to fix a network that works.
        "NO_USABLE_INTERFACE" -> when (detail.trim()) {
            "activeInterfaceHasPublicAddress" ->
                "شبكة الهاتف تعطي عناوين عامة (public)، وهذا التطبيق يفحص الشبكات الخاصة فقط، فلا يوجد ما يُفحص. جرّب شبكة منزلية أو مكتبية."
            "activeInterfaceIsIpv6Only" ->
                "شبكة الهاتف تعطي عناوين IPv6 فقط، والفحص يعمل على IPv4، فلا يوجد ما يُفحص."
            "activeInterfaceHasNoSweepableAddress" ->
                "واجهة الشبكة النشطة ليس عليها عنوان IPv4 يمكن فحصه الآن، فلا يوجد ما يُفحص."
            else ->
                "الهاتف ليس على شبكة محلية الآن (لا Wi-Fi ولا إيثرنت)، فلا يوجد ما يُفحص. اتصل بشبكة ثم أعد البحث."
        }
        "ENGINE_UNAVAILABLE" ->
            "محرك البحث غير محمّل في هذا الإصدار، فلم يبدأ أي فحص. هذه مشكلة في التطبيق لا في شبكتك."
        "SUBNET_CHOICE_FAILED" ->
            "تعذّر على محرك البحث تحديد نطاق الشبكة، فلم يبدأ الفحص. أعد البحث، وإن تكرر فأبلغ عن المشكلة."
        "NETWORK_NEEDS_CONFIRMATION" ->
            "هذه الشبكة لم تُؤكَّد بعد، فلم يبدأ الفحص. أكّد الشبكة ثم أعد البحث."
        "NO_SESSION" ->
            "لم يبدأ الفحص: لم يفتح محرك البحث جلسة."
        else ->
            if (detail.isBlank()) "لم يبدأ البحث ($refusal)." else "لم يبدأ البحث ($refusal: $detail)."
    }
}

/** The Compose screen's sentence for a sweep that did not run or did not cover the whole network (Arabic UI). */
fun sweepSentenceSuffix(report: LanSweep?): String {
    if (report == null) return ""
    if (report.refused) {
        return "\n" + refusalSentence(report.refusalCode, report.refusalDetail)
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


/**
 * 3.2: the engine calls one LAN sweep makes, behind one seam.
 *
 * `scanSubnet` called `RustNetBridge.chooseSubnet` and `RustNetBridge.startDiscovery` as static calls,
 * so nothing in a JVM test could stand in for the engine and no test could say what the sweep asks for
 * or what it does with the answer. The row closes with a test that the scan's range is the engine's
 * answer and that each refusal keeps its own code; that test needs this seam, and this seam is the whole
 * of the production change.
 *
 * The default is the real bridge, so the shipped path is unchanged: nothing else in the app sets this,
 * and a test that forgets to restore it fails loudly rather than silently sweeping a fake range.
 */
interface SweepEngine {
    fun chooseSubnet(
        overridePrefix: String,
        storedPrefix: String,
        startHost: Int,
        endHost: Int,
        interfacesJson: String
    ): RustNetBridge.SubnetChoice

    fun startDiscovery(
        subnet: String,
        startHost: Int,
        endHost: Int,
        timeoutMs: Int,
        profile: String,
        networkKind: String,
        networkConfirmed: Boolean,
        noticeAcknowledged: Boolean,
        localAddress: String
    ): RustNetBridge.DiscoverySessionStart
}

/** The engine as shipped: the JNI bridge, unchanged. */
private object RustSweepEngine : SweepEngine {
    override fun chooseSubnet(
        overridePrefix: String,
        storedPrefix: String,
        startHost: Int,
        endHost: Int,
        interfacesJson: String
    ): RustNetBridge.SubnetChoice =
        RustNetBridge.chooseSubnet(overridePrefix, storedPrefix, startHost, endHost, interfacesJson)

    override fun startDiscovery(
        subnet: String,
        startHost: Int,
        endHost: Int,
        timeoutMs: Int,
        profile: String,
        networkKind: String,
        networkConfirmed: Boolean,
        noticeAcknowledged: Boolean,
        localAddress: String
    ): RustNetBridge.DiscoverySessionStart =
        RustNetBridge.startDiscovery(
            subnet = subnet,
            startHost = startHost,
            endHost = endHost,
            timeoutMs = timeoutMs,
            profile = profile,
            networkKind = networkKind,
            networkConfirmed = networkConfirmed,
            noticeAcknowledged = noticeAcknowledged,
            localAddress = localAddress
        )
}

object PrinterNetworkTools {

    /** 3.2: the engine this sweep asks. The real bridge unless a test installs another. */
    @Volatile
    var sweepEngine: SweepEngine = RustSweepEngine

    /**
     * 51.2b: the one-port probe the scan asks, in the same shape as [sweepEngine] so a JVM test can
     * drive the scan without a socket. The real bridge unless a test installs another.
     */
    @Volatile
    internal var portStateProbe: (String, Int, Int, String?) -> Pair<PortAnswer, String?> =
        { host, port, timeoutMs, localAddress -> portStateAnswer(host, port, timeoutMs, localAddress) }

    /**
     * 51.21/6.20: the one sentence for the state "nothing about this device was confirmed".
     *
     * It was three strings before: this sentence in classifyServiceSummary, and "Unknown device" as the
     * final else of both classifyServiceSummary and legacyDeviceKind. Two of those said "unknown device",
     * which reads as a finding about the device when the truth is that nothing was observed. The state is
     * one state, so it gets one sentence, and the sentence is the one the app already used for it.
     * Deliberately not a fourth DeviceBand: not knowing is not a kind of device.
     */
    internal const val NO_CONFIRMED_PROTOCOL_LABEL = "لا بروتوكول طباعة مؤكد"
    private val bluetoothSppUuid: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private val adaptivePrinterPorts: List<Int> = listOf(
        631, 9100, 9101, 9102, 9103, 515, 80, 443, 8631, 10631, 18631
    )
    /** How many hosts Kotlin probes at once. A bound on this file's own work, not a sweep rule. */
    private const val PROBE_CONCURRENCY = 8

    // The engine's kind keys for the three kinds that are not a band. They are spelled here because
    // the card's words for them are here; discovery::device_kind answers the keys.
    private const val LEGACY_MULTIFUNCTION = "MULTIFUNCTION_PRINTER"
    private const val LEGACY_NETWORK = "NETWORK_PRINTER"
    private const val LEGACY_MANAGED = "MANAGED_PRINTER"
    internal const val NOTHING_CONFIRMED_KEY = "NOTHING_CONFIRMED"
    /** The engine's prefix for a service line: the tokens that answered, joined with '+'. */
    private const val SERVICES_PREFIX = "SERVICES:"
    private val adaptiveIppPorts: Set<Int> = setOf(631, 8631, 10631, 18631)
    private val adaptiveRawPorts: Set<Int> = setOf(9100, 9101, 9102, 9103)

    internal fun candidatePrinterPorts(hintedPort: Int = 0): List<Int> =
        (adaptivePrinterPorts + listOfNotNull(hintedPort.takeIf { it > 0 })).distinct()

    /** 51.2b: the scan, reachable from a JVM test through [portStateProbe]. */
    internal fun detectOpenPrinterPortsForTest(host: String, timeoutMs: Int): PortScan =
        detectOpenPrinterPorts(host, timeoutMs)

    private fun detectOpenPrinterPorts(
        host: String,
        timeoutMs: Int,
        hintedPort: Int = 0,
        localAddress: String? = null
    ): PortScan {
        val safeTimeout = timeoutMs.coerceAtLeast(150)
        // 51.2b: the same answers as before, and the connect state each one came with. No extra
        // connection is made for this.
        val answers = candidatePrinterPorts(hintedPort).map { port ->
            port to portStateProbe(host, port, safeTimeout, localAddress)
        }
        return PortScan.of(answers.map { (port, answer) -> port to answer.first })
            .copy(
                states = answers.mapNotNull { (port, answer) ->
                    answer.second?.let { state -> port to state }
                }.toMap()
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
        val engineFailures: List<String>,
        /**
         * 51.2b: the engine's connect state per port asked, in its five names. A port with no entry
         * was not asked, or was asked and the answer could not be read; both are silence, never a
         * refusal. Empty means this scan recorded nothing.
         */
        val states: Map<Int, String> = emptyMap()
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
    fun isPortOpenAnswer(
        host: String,
        port: Int,
        timeoutMs: Int = 350,
        localAddress: String? = null
    ): PortAnswer = portStateAnswer(host, port, timeoutMs, localAddress).first

    /**
     * 51.2b: the same answer, and the engine's connect state it came with. The state is null when
     * the engine did not answer one, which is unknown and never a refusal. This is the one place
     * 51.2a's field is read.
     */
    private fun portStateAnswer(
        host: String,
        port: Int,
        timeoutMs: Int,
        localAddress: String?
    ): Pair<PortAnswer, String?> {
        if (host.isBlank() || port !in 1..65535) return PortAnswer.Closed to null
        if (!RustNetBridge.isRuntimeLoaded()) return PortAnswer.EngineFailed("ENGINE_UNAVAILABLE") to null
        return runCatching {
            val probe = RustNetBridge.tcpProbe(
                host = host,
                port = port,
                timeoutMs = timeoutMs.coerceAtLeast(150),
                localAddress = localAddress
            )
            (if (probe.portOpen) PortAnswer.Open else PortAnswer.Closed) to probe.state.ifBlank { null }
        }.getOrElse { error ->
            PortAnswer.EngineFailed(error.message.orEmpty().ifBlank { error.javaClass.simpleName }) to null
        }
    }

    /** The three-state form. [ping] is the lossy wrapper and is not evidence. */
    fun pingAnswer(host: String, timeoutMs: Int = 700): PortAnswer {
        if (host.isBlank()) return PortAnswer.Closed
        if (!RustNetBridge.isRuntimeLoaded()) return PortAnswer.EngineFailed("ENGINE_UNAVAILABLE")
        return pingAnswerWith(host, timeoutMs) { probeHost, probePort, probeTimeout ->
            RustNetBridge.tcpProbe(host = probeHost, port = probePort, timeoutMs = probeTimeout)
        }
    }

    /**
     * 51.49: the loop with the probe injected, so a JVM test can drive a real engine reply through
     * the same branches the app takes. The runtime check stays in [pingAnswer], because a test has
     * no runtime and the injected probe is what replaces it.
     */
    internal fun pingAnswerWith(
        host: String,
        timeoutMs: Int,
        probe: (String, Int, Int) -> RustNetBridge.TcpProbeResult
    ): PortAnswer {
        val safeTimeout = timeoutMs.coerceAtLeast(200)
        var failure = ""
        for (port in candidatePrinterPorts()) {
            val answer = runCatching {
                probe(host, port, safeTimeout).reachable
            }.fold(
                onSuccess = { reachable ->
                    when (reachable) {
                        true -> PortAnswer.Open
                        false -> PortAnswer.Closed
                        // The engine could not ask: a local address that is not an IP address, or
                        // a reply it could not read. That is the engine failing, never a closed
                        // port, and PortAnswer.EngineFailed is the state that says so.
                        null -> PortAnswer.EngineFailed("PROBE_NOT_SENT")
                    }
                },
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
            val snmp = if (snmpEnabled) runCatching { querySnmpMetadata(ip, snmpCommunity, timeoutMs) }.getOrNull() else null
            // §51.9: a health read never sends a v3 credential - it has no band to earn one with.
            // The engine refuses and names the condition, and that reason is what the card shows
            // instead of a silence that reads as "this printer has no identity".
            val v3Refusal = if (snmpEnabled && snmpV3.isUsable) {
                runCatching { RustNetBridge.snmpV3Probe(ip, snmpV3, band = "") }.getOrNull()?.reason.orEmpty()
            } else ""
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
                // §51.9: the v3 read was refused, and this is why. A card that says nothing about
                // identity and a card that says identity needs a discovery probe are different
                // things to a person, and only one of them is true.
                if (v3Refusal.isNotBlank()) add(v3Refusal)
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
        val interfacesAtStart = NetworkInterfaceFacts.read(context)
        val interfacesJson = NetworkInterfaceFacts.toJson(interfacesAtStart)
        val choice = sweepEngine.chooseSubnet(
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
        // Every range the engine listed is one network the phone is on, and they are swept together:
        // a phone with a VPN up is on two networks and a printer may be on either. They are independent
        // engine calls, so they run side by side rather than one after another - N ranges cost the
        // slowest range, not the sum of them, and the engine's own per-profile pacing is unchanged.
        val ranges = choice.ranges.ifEmpty { listOfNotNull(range) }
        val coverages = ranges.map { r ->
            SweepCoverage(
                prefix = r.prefix,
                startHost = r.startHost,
                endHost = r.endHost,
                source = r.source,
                interfaceName = r.interfaceName,
                interfaceAddress = r.interfaceAddress,
                interfacePrefixLength = r.interfacePrefixLength,
                interfaceNetwork = r.interfaceNetwork,
                narrowed = r.sweepLeavesPartOfTheNetworkUnswept,
                transport = r.transport
            )
        }
        android.util.Log.d(
            "PrinterNetworkTools",
            "Starting LAN sweep over ${ranges.size} range(s): " +
                ranges.joinToString(" ") { "${it.prefix}.${it.startHost}-${it.endHost}/${it.source}" } +
                " kind=$networkKind confirmed=$networkConfirmed noticeAcknowledged=$noticeAcknowledged"
        )
        val sweeps = ranges.map { r ->
            async(Dispatchers.IO) {
                sweepEngine.startDiscovery(
                    subnet = r.prefix,
                    startHost = r.startHost,
                    endHost = r.endHost,
                    timeoutMs = settings.timeoutMs,
                    profile = "balanced",
                    networkKind = networkKind,
                    networkConfirmed = networkConfirmed,
                    noticeAcknowledged = noticeAcknowledged,
                    // The range was built for this interface; every probe leaves by it.
                    localAddress = r.interfaceAddress
                )
            }
        }.awaitAll()

        val ran = sweeps.filter { it.ok }
        if (ran.isEmpty()) {
            // Nothing ran: one refusal for the whole sweep, with the first code the engine gave.
            val code = sweeps.firstOrNull()?.refusalCode?.ifBlank { "NO_SESSION" } ?: "NO_SESSION"
            android.util.Log.w("PrinterNetworkTools", "LAN sweep refused by the engine: $code")
            return@coroutineScope LanSweep(
                devices = emptyList(),
                refused = true,
                refusalCode = code,
                coverages = coverages
            )
        }
        val hosts = ran.flatMap { it.hosts }
        val truncated = ran.any { it.truncated }
        val hostsInRange = ran.sumOf { it.hostsInRange }
        val hostsNotReached = ran.sumOf { it.hostsNotReached }
        val hostsDiscovered = ran.sumOf { it.hostsDiscovered }
        if (truncated) {
            // Spec 42.4/H9: a sweep stopped at its deadline. The caller must be able to say so
            // instead of reporting an empty network. The counts are the whole sweep's, not one range's.
            android.util.Log.w(
                "PrinterNetworkTools",
                "LAN sweep truncated: $hostsNotReached of $hostsInRange host(s) not reached"
            )
        }
        // 51.78: only a host a port actually answered counts as reachable. A host whose state is
        // null was never asked or never answered, and it is not evidence of a quiet network.
        val reachable = hosts.filter { it.reachable == true }
        android.util.Log.d(
            "PrinterNetworkTools",
            "LAN sweep: ${reachable.size} reachable host(s) of $hostsDiscovered answered"
        )
        // Bounds Kotlin's own probing work; the sweep's pacing is the engine's (ScanLimits per profile).
        // Spec 42.4 / D6: ONE SSDP search for this scan, not one per host. The engine owns the
        // socket and the parse; its answers are fanned out here so each host reads only its own
        // answer. A host that did not answer is simply absent from the map and probes as before,
        // which is why this changes how many M-SEARCHes go out and nothing about the result.
        // A search that could not run must not read as "nobody answered": the sweep keeps its own
        // results and the list gets an SSDP notice row saying the search did not run.
        var ssdpNotice: PrinterDevice? = null
        // One SSDP search covers the whole scan, but a scan may cover more than one range. It can
        // name an interface only when every range agrees on one; "" then means "this search left by
        // an unnamed interface", which is the most this site can honestly say and is a different
        // fact from the ranges disagreeing. The engine's sweepNote carries whichever it was.
        val ssdpInterface = ranges.map { it.interfaceAddress }
            .filter { it.isNotBlank() }
            .distinct()
            .singleOrNull()
            .orEmpty()
        val ssdpAnswers = try {
            RustNetBridge.ssdpSearch(settings.timeoutMs.coerceIn(400, 1200), ssdpInterface)
        } catch (error: DiscoveryChannelUnavailable) {
            ssdpNotice = AndroidDiscoveryTools.discoveryNotice(
                channel = "SSDP",
                title = "SSDP discovery notice",
                details = error.message.orEmpty()
            )
            emptyList()
        }
        // Situation 11: one announcement per address, decided by the same rule the SSDP channel uses
        // (SsdpDiscovery.foldSsdpByHost) rather than by associateBy, which kept the last announcement
        // for a host and attributed that identity to the device. A host whose two announcements both
        // describe printers leaves nothing to prefer, so neither announcement's identity is used for
        // it and the host is reported; the row for that address still comes from the probe.
        val ssdpFold = SsdpDiscovery.foldSsdpByHost(
            ssdpAnswers,
            host = { it.host },
            deviceType = { it.deviceType },
            uniqueServiceName = { it.uniqueServiceName }
        )
        val ssdpByHost = ssdpFold.kept
        val ssdpCollisions = ssdpFold.collisions.map { host -> twoPrintersAtOneAddressNotice(host) }
        // Doc 12 step 3 / §51.5: the answers these probes decode are noted in Rust under an open
        // classification scan, and each host's §51 classification reads them back by host:port. The
        // scan is open here, around the probes and the classification they feed: with no scan open
        // the probe notes nothing, so a device that answered IPP printer attributes, an LPD queue
        // probe or a PJL greeting is classified on the port connection alone.
        // Situation 4: probes that must show a notice without withdrawing their row put it here.
        val webNotices = java.util.concurrent.ConcurrentLinkedQueue<PrinterDevice>()
        val probed = withinClassificationScan {
            val probeGate = kotlinx.coroutines.sync.Semaphore(PROBE_CONCURRENCY)
            // Each host's probe leaves by the interface its range was chosen for. When the ranges
            // name one interface between them, every host uses it. When they name different ones,
            // this scan cannot say which host belongs to which range without re-deriving the range
            // arithmetic here, and a probe bound to the wrong interface is a worse answer than an
            // unbound one: so it passes none, and the engine reports "unbound" rather than a guess.
            val sweepInterface = ranges.map { it.interfaceAddress }
                .filter { it.isNotBlank() }
                .distinct()
                .singleOrNull()
                .orEmpty()
            reachable.map { host ->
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
                                snmpV3 = snmpV3From(settings),
                                ssdpByHost = ssdpByHost,
                                localAddress = sweepInterface.takeIf { it.isNotBlank() },
                                webNotices = webNotices
                            )
                        }.onFailure { error ->
                            android.util.Log.w("PrinterNetworkTools", "Probe error at ${host.ip}: ${error.message}")
                        }.getOrNull()
                    } finally {
                        probeGate.release()
                    }
                }
            }.awaitAll().filterNotNull()
        }
        android.util.Log.d("PrinterNetworkTools", "LAN scan found ${probed.size} candidates")

        // Situation 11: two answers from one address are not two printers, and neither answer is a
        // printer this sweep can name. A collided address leaves no device row; it leaves one notice
        // row saying the address answered inconsistently, appended with the other notice rows so it
        // never takes a device's place in the list.
        // Situation 4: a probe can produce a notice instead of, or alongside, its row. Notices pass
        // through untouched - they are not device answers, they are never classified as devices, and
        // their pseudo address can never be reported as a collision with a device row at that
        // address. That is why a portal notice beside a printer row is not the situation-11 collision.
        val probeNotices = probed.filter { isNoticeRow(it) } + webNotices.toList()
        // Situation 21: the network can move under a sweep - Wi-Fi drops, the phone moves to
        // cellular, an interface's address changes. Nothing noticed, and the sweep went on probing a
        // range that no longer existed and reported the result as if it were the network. This does
        // not re-derive the range and carry on: it says the search covered a network the phone is no
        // longer on, and that the person should run it again.
        val interfaceChange = sweepInterfaceChange(
            used = ranges.map { SweepInterfaceUse(it.interfaceName, it.interfaceAddress) }
                .filter { it.address.isNotBlank() },
            now = NetworkInterfaceFacts.read(context)
        )
        val answers = answersByAddress(probed.filterNot { isNoticeRow(it) })

        LanSweep(
            devices = answers.devices
                .map { it.copy(deviceKind = classifyDeviceKind(it), serviceSummary = classifyServiceSummary(it)) }
                .sortedBy { it.ip } + answers.collisions + probeNotices + ssdpCollisions + listOfNotNull(ssdpNotice),
            truncated = truncated || interfaceChange.isNotBlank(),
            truncationReason = interfaceChange,
            hostsInRange = hostsInRange,
            hostsNotReached = hostsNotReached,
            coverage = coverages.firstOrNull(),
            coverages = coverages
        )
    }

    /**
     * Doc 12 step 3 / §51.5: everything the probe answers have to reach runs inside this block.
     *
     * The probe notes each port's decoded answer in Rust, keyed by host and port, and the §51
     * classification reads it back. The two only see each other while a classification scan is
     * open, so the scan is opened here, around the probes and the classification they feed. A scan
     * that cannot open - the engine refused it because one is already open, or it answered nothing -
     * throws: a sweep whose answers were dropped must not read as a device that answered nothing,
     * and the caller's safeDiscover turns this into a notice row instead of an empty list.
     */
    internal suspend fun <T> withinClassificationScan(
        open: () -> Long = { RustNetBridge.fingerprintAnswersBegin() },
        close: () -> Unit = { RustNetBridge.fingerprintAnswersEnd() },
        body: suspend () -> T
    ): T {
        val generation = open()
        if (generation <= 0L) {
            throw DiscoveryChannelUnavailable(
                "classification did not run: another classification scan is already open"
            )
        }
        return try {
            body()
        } finally {
            close()
        }
    }

    private fun probe(
        ip: String,
        timeoutMs: Int,
        snmpEnabled: Boolean,
        snmpCommunity: String,
        aggressiveWebFingerprint: Boolean,
        snmpV3: SnmpV3Credentials = SnmpV3Credentials(),
        /** This scan's SSDP answers, keyed by host. One search for the scan, made by scanSubnet. */
        ssdpByHost: Map<String, RustNetBridge.SsdpAnnouncement> = emptyMap(),
        /**
         * The address this host's connections should leave from, when the scan knows it. Null means
         * the scan has no interface fact for this host, and its probes are made exactly as they
         * were before interfaces were named. Never defaulted to "": an empty string would be a
         * value pretending to be a fact.
         */
        localAddress: String? = null,
        /**
         * Situation 4: where a probe puts a notice it must show without withdrawing its row - a
         * device that answered on a print port and also sent its web page somewhere else.
         *
         * The type is what this parameter actually is: the only thing probe() does with it is add. The
         * sweep passes a ConcurrentLinkedQueue because probes run side by side, and a MutableList here
         * forced the call site to either convert the queue - which would be a copy whose lifetime
         * nobody owns - or lie about what it holds. A collection you can add to is the contract.
         */
        webNotices: MutableCollection<PrinterDevice> = mutableListOf()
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
        val portsStarted = System.currentTimeMillis()
        val portScan = detectOpenPrinterPorts(ip, timeoutMs, localAddress = localAddress)
        val discoveredPorts = portScan.open
        val portsMs = System.currentTimeMillis() - portsStarted
        val raw9100 = 9100 in discoveredPorts
        val ipp631 = 631 in discoveredPorts
        val lpd515 = 515 in discoveredPorts
        val web80 = 80 in discoveredPorts
        val web443 = 443 in discoveredPorts
        val web = web80 || web443
        val portPrior = portPriorProtocol(discoveredPorts)

        val raw = raw9100 || discoveredPorts.any { it in adaptiveRawPorts }
        val ipp = ipp631 || discoveredPorts.any { it in adaptiveIppPorts } || portPrior == "IPP" || portPrior == "IPPS"
        val lpd = lpd515
        // The third state: a sweep that could not ask keeps the row and says so, instead of
        // dropping a printer that may be working. The row claims nothing it did not observe.
        val engineCouldNotAsk = pingFailure.isNotBlank() || portScan.engineFailed
        val engineFailureReason = pingFailure.ifBlank {
            if (portScan.engineFailed) portScan.firstFailure else ""
        }
        if (!pingOk && !raw && !ipp && !lpd && !web && !engineCouldNotAsk) return null

        val webUrl = when {
            web443 -> "https://$ip"
            web80 -> "http://$ip"
            else -> ""
        }

        val webStarted = System.currentTimeMillis()
        val page = if (web) {
            val webOutcome = probeRunner.run(ip, ProbeRequest(ProbeKind.HTTP_READ, method = "GET"), timeoutMs) { _ ->
                val identity = runCatching { fetchWebIdentity(webUrl, aggressiveWebFingerprint) }.getOrDefault(WebIdentity())
                // Situation 4: a redirect is an answer. It used to read as NO_ANSWER here and its
                // Location was lost before anything could decide on it.
                if (identity.title.isNotBlank() || identity.server.isNotBlank() || identity.body.isNotBlank() ||
                    identity.redirectTarget.isNotBlank()
                ) ProbeOutcome.Ok(identity)
                else ProbeOutcome.Failed("NO_ANSWER", retryable = false)
            }
            (webOutcome as? ProbeOutcome.Ok)?.value ?: WebIdentity()
        } else WebIdentity()
        val webMs = System.currentTimeMillis() - webStarted
        val webAnswered = page.title.isNotBlank() || page.server.isNotBlank() || page.body.isNotBlank()
        val snmpStarted = System.currentTimeMillis()
        val snmp = if (snmpEnabled) runCatching { querySnmpMetadata(ip, snmpCommunity, timeoutMs) }.getOrNull() else null
        val snmpMs = System.currentTimeMillis() - snmpStarted

        val reverseHost = runCatching { reverseDns(ip) }.getOrDefault("")
        // §51.4: ARP gives the MAC of a host that answers nothing, which is exactly the
        // case §51.1 is about. One cached read per scan, not one per host.
        val arpMac = ArpTableReader.snapshot().macFor(ip)
        // §51.11: SSDP was asked ONCE for this whole scan, in scanSubnet, with the standard
        // search - a read-only discovery request, never a print command. Only this host's
        // answer is used here, and its description is read only when this host answered at
        // all. Asking inside this function is what made a /24 sweep send one M-SEARCH per
        // host; the search and the description read are the engine's now.
        val ssdp = ssdpByHost[ip]
        val ssdpIdentity = ssdp?.location?.takeIf { location -> location.isNotBlank() }
            ?.let { location -> RustNetBridge.ssdpIdentity(location) }
            ?: RustNetBridge.SsdpIdentity()
        val ssdpManufacturer = ssdpIdentity.manufacturer
        val ssdpModelName = ssdpIdentity.modelName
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
        val protocolProbe = probeProtocolReports(ip, openPorts, timeoutMs)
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
                mdnsServiceType = "",
                mdnsTxtRecords = emptyList(),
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
        // §51.16: a port that answered is not a printer. The verdict decides whether this device may be
        // offered as one at all, and this is the only place the row's protocol flags are decided.
        val offer = DeviceOffer.protocolFlags(verdict, raw, ipp, lpd)
        val listing = DiscoveryFingerprint.listingFor(
            verdict,
            // A sweep that could not ask is not a host with no sign of life: it is listed as an
            // unknown device rather than hidden, because nothing here proved it absent.
            hasSignOfLife = pingOk || openPorts.isNotEmpty() || engineCouldNotAsk
        )
        if (listing == DeviceListing.HIDDEN) return null
        // §51.9: the credentialed read happens here, after the band, never before it. A device that
        // reached a printer band gets its v3 identity read; anything else is refused by the engine
        // before a datagram is sent.
        val v3Identity = if (snmpEnabled && snmpV3.isUsable) {
            querySnmpV3Identity(ip, snmpV3, timeoutMs, verdict.band)
        } else null
        val identityName = v3Identity?.printerName?.takeIf { it.isNotBlank() }
        val identityModel = v3Identity?.model?.takeIf { it.isNotBlank() } ?: model
        val name = when {
            identityName != null -> identityName
            snmp?.printerName?.isNotBlank() == true -> snmp.printerName
            model.isNotBlank() -> model
            brand.isNotBlank() -> "$brand Printer"
            raw || ipp || lpd -> "Network Printer"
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
        // The address this device answered on, then the reverse-DNS name when the address is empty.
        // This used to prefer the SNMP sysName, which is the model: a name stored in the field whose
        // whole job is to hold an address, and it reached the dial path through endpointHostResolved.
        // sysName still names the device, through `name` and hostName, where a name belongs.
        val endpointHost = ip.trim().ifBlank { reverseHost.trim().trimEnd('.') }
        val endpointPort = when {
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
            serviceType = "",
            endpointPort = endpointPort,
            endpointPath = "",
            pingOk = pingOk,
            endpointConfirmed = endpointConfirmed,
            hasOpenPrintPort = hasOpenPrintPort
        )
        val endpointReachability = when {
            endpointConfirmed || hasOpenPrintPort || pingOk -> "Reachable"
            else -> "Unknown"
        }
        val endpointIppUrl = if (protocolGuess == "IPP" || protocolGuess == "IPPS" || ipp) {
            buildIppEndpointUrl(
                host = endpointHost,
                port = endpointPort.takeIf { it > 0 } ?: 631,
                path = "",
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
            appendLine("Endpoint service: -")
            appendLine("Endpoint port: ${if (endpointPort > 0) endpointPort else "-"}")
            appendLine("Endpoint path: -")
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

        // Situation 4: a host that answered nothing but a redirect somewhere else is a captive
        // portal, not a printer. The branch is on what the answer said, never on what a login page
        // looks like: HP, Brother and Xerox admin pages are login pages with a sign-in title and a
        // form, so a title or form heuristic would withdraw real printers, and withdrawing a real
        // printer is worse than the defect being fixed. NOTHING_CONFIRMED stays the right
        // classification; what was wrong was promoting it to a device row.
        val webSentUsElsewhere = redirectedSomewhereElse(ip, page.redirectTarget)
        if (webSentUsElsewhere) {
            val printPortAnswered = discoveredPorts.any { it in PROTOCOL_PROBE_PORTS }
            if (verdict.band == DeviceBand.UNKNOWN_DEVICE && !printPortAnswered && snmp == null) {
                return@runCatching interceptedWebNotice(ip, page.redirectTarget)
            }
            if (printPortAnswered || snmp != null) {
                // The printer is real - something answered on a print port or on SNMP - and the
                // redirect says this network wants a sign-in before the web side works. The row
                // stays; the notice says what was seen, so the person is not left to find out when
                // a print fails for an unrelated reason.
                webNotices.add(webPageWentElsewhereNotice(ip, page.redirectTarget))
            }
        }
        val candidate = PrinterDevice(
            id = UUID.randomUUID().toString(),
            name = name,
            ip = ip,
            brandHint = brandObserved,
            modelHint = identityModel,
            modelHintInferred = modelInferred,
            rawSupported = offer.raw,
            ippSupported = offer.ipp,
            lpdSupported = offer.lpd,
            webSupported = web,
            snmpSupported = snmp != null,
            rawPort = 9100,
            ippPort = 631,
            lpdPort = 515,
            webPort = if (web443) 443 else 80,
            webUrl = webUrl,
            ippUrl = endpointIppUrl.ifBlank { if (ipp631) "http://$ip:631/" else "" },
            endpointHost = endpointHost,
            endpointPort = endpointPort,
            endpointPath = "",
            endpointServiceType = "",
            endpointProtocolGuess = protocolGuess,
            endpointReachability = endpointReachability,
            endpointClassification = endpointClassification,
            endpointReason = endpointReason,
            hostName = snmp?.sysName?.ifBlank { reverseHost } ?: reverseHost,
            locationHint = snmp?.location.orEmpty(),
            serialHint = snmp?.serial.orEmpty(),
            macHint = macAddress,
            webTitle = page.title,
            webServer = page.server,
            presetName = recommendPreset(brand, capabilities),
            capabilitiesJson = capabilities,
            connectionAddress = if (endpointPort > 0) "${endpointHost.ifBlank { ip }}:$endpointPort" else "",
            lastSeen = System.currentTimeMillis(),
            lastPingOk = pingOk,
            lastOpenPorts = openPorts.joinToString(","),
            responseTimeMs = responseMs,
            healthSummary = DiscoveryFingerprint.summaryLine(verdict),
            diagnosticsJson = DiscoveryFingerprint.withProbeRecords(DiscoveryFingerprint.evidenceJson(verdict), probeRunner.records),
            lastStatusDetails = statusDetails,
            connectionType = if (reverseHost.contains("wifi", true)) "Wi-Fi" else "Ethernet"
        )
        // 51.2b: classified here, where the port scan is in hand, so the kind can weigh what the
        // connects actually said. Any other classify call site has no scan and passes no states,
        // which reads as silence.
        candidate.copy(
            deviceKind = classifyDeviceKind(candidate, portScan.states),
            serviceSummary = classifyServiceSummary(candidate)
        )
    }.getOrNull()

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

    /**
     * 51.16/51.21/6.20: the service line, decided in the engine with the kind, from the same stored
     * row. The order is the Kotlin `when` it replaces: an unknown band first, so a device the engine
     * could not confirm never shows a service it has not proven; then the ports; then the identity
     * text; then the one sentence for "nothing confirmed".
     */
    private fun classifyServiceSummary(printer: PrinterDevice): String =
        serviceSummaryLabel(RustNetBridge.serviceSummaryKey(kindInputJson(printer)))

    /**
     * The card's words for an engine service key. `SERVICES:` carries the tokens that answered and
     * nothing else, so this joins them; the two named answers keep their one spelling each. An
     * unknown key throws, the same rule [kindLabel] follows.
     */
    internal fun serviceSummaryLabel(key: String): String = when {
        key == NOTHING_CONFIRMED_KEY -> NO_CONFIRMED_PROTOCOL_LABEL
        key == LEGACY_MANAGED -> "Managed printer"
        key.startsWith(SERVICES_PREFIX) ->
            key.removePrefix(SERVICES_PREFIX).split('+').joinToString(" + ")
        else -> error("the engine answered a service summary this build cannot spell: $key")
    }

    /**
     * 51.24: the model the user typed for the device at this IP, or "". Set by the repository, which owns the
     * store; empty until then, so a probe never invents one.
     */
    @Volatile
    var manualModelLookup: (String) -> String = { "" }

    /**
     * 51.21/51.24: which kind this device is, decided in the engine (the boundary ruling: a
     * discovery decision lives in Rust). The order is the behaviour and it moved with the chain: a
     * device the user said is not a printer is shown as exactly that, a correction the user made by
     * hand outranks the machine verdict, the machine verdict outranks the ports, and the ports
     * outrank the identity text. The correction is only ever read from this one saved printer
     * (51.26), never from a shared store.
     */
    internal fun classifyDeviceKind(
        printer: PrinterDevice,
        printPortStates: Map<Int, String> = emptyMap()
    ): String =
        kindLabel(RustNetBridge.deviceKindKey(kindInputJson(printer, printPortStates)))

    /**
     * The card's words for an engine key. The three bands keep reading DeviceBand, the one place
     * their labels are spelled; the three older kinds keep their literals here, and the fallback
     * keeps the 6.20 constant so that state has exactly one sentence. An unknown key throws: the
     * engine answers which kind, and a build that cannot spell it is a build error, not a card that
     * says "nothing confirmed" about a device that was identified.
     */
    internal fun kindLabel(key: String): String {
        DeviceBand.values().firstOrNull { it.name == key }?.let { return it.arabicLabel }
        return when (key) {
            com.mtolba.printerhubpro.core.DeviceOverrides.NOT_A_PRINTER_BAND ->
                com.mtolba.printerhubpro.core.DeviceOverrides.NOT_A_PRINTER_LABEL
            LEGACY_MULTIFUNCTION -> "Multi-function printer"
            LEGACY_NETWORK -> "Network printer"
            LEGACY_MANAGED -> "Managed printer"
            NOTHING_CONFIRMED_KEY -> NO_CONFIRMED_PROTOCOL_LABEL
            else -> error("the engine answered a device kind this build cannot spell: $key")
        }
    }

    /** Everything the kind and managed questions read, in the shape the engine parses. */
    internal fun kindInputJson(
        printer: PrinterDevice,
        printPortStates: Map<Int, String> = emptyMap()
    ): String = JSONObject()
        .put("notAPrinter", com.mtolba.printerhubpro.core.DeviceOverrides.isNotAPrinter(printer))
        .put("kindOverride", printer.kindOverride)
        .put("diagnosticsJson", printer.diagnosticsJson)
        .put("raw", printer.rawSupported)
        .put("ipp", printer.ippSupported)
        .put("lpd", printer.lpdSupported)
        .put("web", printer.webSupported)
        .put("snmp", printer.snmpSupported)
        .put("statusDetails", printer.lastStatusDetails)
        .put("webTitle", printer.webTitle)
        .put("brandHint", printer.brandHint)
        .put("modelHint", printer.modelHint)
        .put("webServer", printer.webServer)
        .put("capabilitiesJson", printer.capabilitiesJson)
        // 51.2b: what the probe's connects said about the print ports, so the engine can tell a
        // refusal from a silence. Empty when this caller has no scan in hand, which the engine
        // reads as silence - a device classified from a stored row can never be hidden by a stale
        // verdict.
        .put("printPortStates", org.json.JSONArray().apply {
            printPortStates.toSortedMap().forEach { (port, state) ->
                put(JSONObject().put("port", port).put("state", state))
            }
        })
        // Patch 3's first job: the sweep does not collect per-host mDNS print services yet, so this
        // is unknown, and unknown never supports a not-a-printer verdict.
        .put("printServiceAnnounced", JSONObject.NULL)
        .toString()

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
            throw com.mtolba.printerhubpro.printing.RawSendFailure.of("Rust RAW send failed", result.outcome, result.reason.ifBlank { result.error })
        }
    }

    fun sendRawBytes(
        ip: String,
        port: Int,
        bytes: ByteArray,
        payload: PrintPayload,
        language: DocumentLanguage = DocumentLanguage.UNKNOWN,
        onProgress: ((Long, Long) -> Unit)? = null,
        // 50.13: the job's cancel flag, when the caller has one. The Rust write loop asks it between socket
        // writes, so a cancel accepted mid-payload stops the send at that boundary.
        cancel: com.mtolba.printerhubpro.printing.SendCancelFlag? = null
    ) {
        if (!RustNetBridge.isRuntimeLoaded()) error("Rust runtime is required for RAW transport.")
        val framed = frameRawJobPayload(bytes, payload, language)
        onProgress?.invoke(0L, framed.size.toLong())
        val result = RustNetBridge.tcpSend(
            host = ip,
            port = port,
            timeoutMs = 8000,
            payload = framed,
            cancel = cancel
        )
        onProgress?.invoke(framed.size.toLong(), framed.size.toLong())
        if (!result.ok) {
            throw com.mtolba.printerhubpro.printing.RawSendFailure.of("Rust RAW send failed", result.outcome, result.reason.ifBlank { result.error })
        }
    }

    /** Spec 44.2: thermal printers get the bytes exactly as built. No PJL or PCL framing, which would corrupt ZPL/EPL/ESC-POS. */
    fun sendThermalLan(ip: String, port: Int, bytes: ByteArray, onProgress: ((Long, Long) -> Unit)? = null) {
        if (!RustNetBridge.isRuntimeLoaded()) error("Rust runtime is required for RAW transport.")
        onProgress?.invoke(0L, bytes.size.toLong())
        val result = RustNetBridge.tcpSend(host = ip, port = port, timeoutMs = 8000, payload = bytes)
        onProgress?.invoke(bytes.size.toLong(), bytes.size.toLong())
        if (!result.ok) throw com.mtolba.printerhubpro.printing.RawSendFailure.of("Thermal LAN send failed", result.outcome, result.reason.ifBlank { result.error })
    }

    fun sendThermalBluetooth(
        address: String,
        bytes: ByteArray,
        onProgress: ((Long, Long) -> Unit)? = null,
        writeTracker: com.mtolba.printerhubpro.printing.SendWriteTracker? = null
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
            val tracker = writeTracker ?: com.mtolba.printerhubpro.printing.SendWriteTracker()
            try {
                bt.outputStream.use { os ->
                    writeChunked(os, bytes, onProgress, tracker)
                    os.flush()
                }
            } catch (e: Exception) {
                throw tracker.classify("Thermal Bluetooth send failed", e)
            }
        }
    }

    fun sendThermalUsb(
        context: Context,
        vendorId: Int,
        productId: Int,
        deviceId: Int?,
        bytes: ByteArray,
        onProgress: ((Long, Long) -> Unit)? = null,
        writeTracker: com.mtolba.printerhubpro.printing.SendWriteTracker? = null
    ) {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: error("USB host not available")
        val device = resolveUsbDevice(manager, vendorId, productId, deviceId) ?: error("USB printer is not connected")
        if (!manager.hasPermission(device)) error("USB permission not granted for ${device.deviceName}")
        val usbInterface = selectUsbInterface(device) ?: error("No USB print interface was found")
        val endpoint = findUsbOutEndpoint(usbInterface) ?: error("No USB OUT endpoint is available")
        val connection = manager.openDevice(device) ?: error("Unable to open USB printer connection")
        try {
            if (!connection.claimInterface(usbInterface, true)) error("Unable to claim USB printer interface")
            val tracker = writeTracker ?: com.mtolba.printerhubpro.printing.SendWriteTracker()
            try {
                writeUsbBuffer(connection, endpoint, bytes, onProgress, tracker)
            } catch (e: Exception) {
                throw tracker.classify("Thermal USB send failed", e)
            }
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
        onProgress: ((Long, Long) -> Unit)? = null,
        writeTracker: com.mtolba.printerhubpro.printing.SendWriteTracker? = null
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
            val tracker = writeTracker ?: com.mtolba.printerhubpro.printing.SendWriteTracker()
            try {
                bt.outputStream.use { os ->
                    val totalCopies = payload.copies.coerceAtLeast(1)
                    // Same framing builder as the RAW path: UNKNOWN derives the document
                    // language from the payload bytes (PDF payloads are never framed as PCL).
                    val resolvedLanguage = resolveDocumentLanguage(language, bytes)
                    repeat(totalCopies) {
                        os.write(buildPjlPrefix(payload.copy(copies = 1), resolvedLanguage))
                        tracker.wrote()
                        writeChunked(os, bytes, onProgress)
                        os.write(buildPjlSuffix())
                    }
                    os.flush()
                }
            } catch (e: Exception) {
                throw tracker.classify("Bluetooth send failed", e)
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
        onProgress: ((Long, Long) -> Unit)? = null,
        writeTracker: com.mtolba.printerhubpro.printing.SendWriteTracker? = null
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
            val tracker = writeTracker ?: com.mtolba.printerhubpro.printing.SendWriteTracker()
            try {
                repeat(totalCopies) {
                    writeUsbBuffer(connection, endpoint, buildPjlPrefix(payload.copy(copies = 1), resolvedLanguage), null, tracker)
                    writeUsbBuffer(connection, endpoint, bytes, onProgress, tracker)
                    writeUsbBuffer(connection, endpoint, buildPjlSuffix(), null, tracker)
                }
            } catch (e: Exception) {
                throw tracker.classify("USB send failed", e)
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
                throw PrintOutcomeUncertainException(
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
            error(com.mtolba.printerhubpro.printing.IppFailureText.printJobFailed(result, outcome = null, error = null))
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

    private fun writeUsbBuffer(
        connection: UsbDeviceConnection,
        endpoint: UsbEndpoint,
        bytes: ByteArray,
        onProgress: ((Long, Long) -> Unit)? = null,
        tracker: com.mtolba.printerhubpro.printing.SendWriteTracker? = null
    ) {
        var offset = 0
        while (offset < bytes.size) {
            // 50.13: a cancel accepted since the last chunk stops the payload here, at the boundary.
            tracker?.checkCancel()
            val chunkSize = min(4096, bytes.size - offset)
            val sent = connection.bulkTransfer(endpoint, bytes, offset, chunkSize, 7000)
            if (sent <= 0) error("USB bulk transfer failed")
            tracker?.wrote(sent)
            offset += sent
            onProgress?.invoke(offset.toLong(), bytes.size.toLong())
        }
    }

    internal fun writeChunked(
        os: java.io.OutputStream,
        bytes: ByteArray,
        onProgress: ((Long, Long) -> Unit)? = null,
        tracker: com.mtolba.printerhubpro.printing.SendWriteTracker? = null
    ) {
        val chunkSize = 8192
        var sent = 0
        while (sent < bytes.size) {
            // 50.13: a cancel accepted since the last chunk stops the payload here, at the boundary.
            tracker?.checkCancel()
            val toWrite = min(chunkSize, bytes.size - sent)
            os.write(bytes, sent, toWrite)
            tracker?.wrote(toWrite)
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
                if (responseCode !in 200..299) return@runCatching WebIdentity(
                    server = connection.getHeaderField("Server").orEmpty(),
                    status = responseCode,
                    redirectTarget = connection.getHeaderField("Location").orEmpty()
                )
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
                    body = body.take(maxBytes),
                    status = responseCode
                )
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(WebIdentity())
    }

    /**
     * The page probe's transport, on the guarded path.
     *
     * The probe asks a device that has not identified itself whether a printer is there, so its bytes are the
     * bytes row 51.18 is about. They go out as the same read-only page request the discovery scan already
     * sends - ProbeKind.HTTP_READ, method GET, no body - so: DiscoveryProbeGuard decides first (a GET with an empty body is a read; a
     * POST, or any body at all, is refused), the probe budget clamps the timeout, the attempt is recorded, and
     * [fetchWebIdentity] keeps CleartextPolicy's plain-http-only-to-a-LAN-host rule. This method opens no
     * socket of its own, so there is one place in the app where a page is fetched and one guard in front of it.
     */
    fun pageProbeTransport(): PageTransport = PageTransport { url, timeoutMs ->
        val runner = ProbeRunner({ System.currentTimeMillis() })
        val outcome = runner.run(url, ProbeRequest(ProbeKind.HTTP_READ, method = "GET"), timeoutMs) { _ ->
            val identity = fetchWebIdentity(url, aggressive = false)
            if (identity.status > 0) ProbeOutcome.Ok(identity) else ProbeOutcome.Failed("NO_ANSWER", retryable = false)
        }
        when (outcome) {
            is ProbeOutcome.Ok -> PageAnswer(outcome.value.status, outcome.value.body, null)
            is ProbeOutcome.Failed -> PageAnswer(null, null, outcome.code)
        }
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

    // 51.2 and the boundary ruling: which make this text names is a decision, so the table is in
    // the engine (discovery::display_brand). It is a verbatim move - same order, same tokens, same
    // match rule - so every card shows exactly what it showed before. The model is deliberately
    // still Kotlin (detectModel below): it returns a display phrase, not a family key, and moving
    // it would change every card's model string.
    private fun detectBrand(text: String): String = RustNetBridge.displayBrand(text)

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
        val trayKeyword = payload.paperSourceWire.trim().ifEmpty {
            com.mtolba.printerhubpro.printing.PaperSourceCatalog.pjlToken(payload.paperSource)
        }
        // 6.13-6.18: PJL's own names for the sources it has. Empty means NO MEDIASOURCE line at all:
        // "AUTO" is a decision to let the printer choose, and nobody made it - the same rule the IPP
        // path follows for a blank media-source. A source this table has no name for (a printer's
        // fourth tray, say) is left out rather than replaced by AUTO, which would silently send a
        // different tray from the one the user chose.
        val tray = when {
            trayKeyword == "tray-1" -> "TRAY1"
            trayKeyword == "tray-2" -> "TRAY2"
            // The stored token is "multipurpose"; the keyword a user's choice now carries is
            // "by-pass-tray". Both select the same PJL command.
            trayKeyword == "multipurpose" || trayKeyword == "by-pass-tray" -> "MPTRAY"
            trayKeyword == "manual" -> "MANUAL"
            trayKeyword == "tray-3" -> "TRAY3"
            // The picker's roll wire value is the registry's roll-1 (PWG 5101.1-2023 Table 10); PJL's
            // own name for the feed is ROLL. Any roll-N selects it.
            trayKeyword.startsWith("roll") -> "ROLL"
            else -> ""
        }
        // 6.20: the orientation the sheet asked for, or nothing. [PrintPayload.orientationWire] is blank
        // when nobody chose, and PORTRAIT is the setup default rather than a decision - the IPP path
        // already reads it that way (see that field's own doc). Forcing ORIENTATION=PORTRAIT here
        // overrode the printer's panel setting and turned landscape documents sideways on the one
        // transport that frames every job this app sends.
        val orientation = PageOrientation.values()
            .firstOrNull { it.name == payload.orientationWire.trim().uppercase() }
            ?.name
            .orEmpty()
        val paper = when (payload.paperSize) {
            PaperSize.A4 -> "A4"
            PaperSize.A3 -> "A3"
            PaperSize.A5 -> "A5"
            // PJL's PAPER values are an enumerated set and printers disagree about A6, JISB5 and the
            // ledger/tabloid names. The token is sent anyway: a device that does not know it falls
            // back to its own default, which is exactly what sending nothing would have done, so the
            // two failure modes are the same and one of them sometimes works. Do not remove it as a
            // guess.
            PaperSize.A6 -> "A6"
            PaperSize.B5 -> "B5"
            PaperSize.JIS_B5 -> "JISB5"
            PaperSize.LETTER -> "LETTER"
            PaperSize.LEGAL -> "LEGAL"
            PaperSize.LEDGER -> "LEDGER"
            PaperSize.TABLOID -> "TABLOID"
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
        // UNKNOWN and unchosen: the whole line is left out, never sent with an empty value and never
        // filled in with the setup default.
        if (orientation.isNotEmpty()) builder.append("@PJL SET ORIENTATION=$orientation\r\n")
        // UNKNOWN: the whole line is left out, never sent with an empty value.
        if (paper.isNotEmpty()) builder.append("@PJL SET PAPER=$paper\r\n")
        if (quality.isNotEmpty()) builder.append("@PJL SET RESOLUTION=$quality\r\n")
        if (tray.isNotEmpty()) builder.append("@PJL SET MEDIASOURCE=$tray\r\n")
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
            com.mtolba.printerhubpro.printing.PaperSourceCatalog.pjlToken(payload.paperSource)
        }
        return when (wire) {
            "tray-1" -> "\u001B&l1H"
            "tray-2" -> "\u001B&l4H"
            "multipurpose", "by-pass-tray" -> "\u001B&l5H"
            "manual" -> "\u001B&l2H"
            else -> ""
        }
    }

    private fun querySnmpMetadata(
        host: String,
        community: String,
        timeoutMs: Int
    ): SnmpMetadata? {
        // 51.9: v1/v2c only. The credentialed v3 read is querySnmpV3Identity, which runs after the
        // band has earned it; this read stays as broad as it was because it is identification.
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

    /**
     * §51.9: the credentialed v3 identity read, and only after the band has earned it.
     *
     * v3 goes last because authNoPriv is not encrypted: the user name travels in the clear and the
     * auth parameter is an HMAC keyed by the localized key. The engine refuses the read unless the
     * host is on the private LAN and has already shown it is a printer, and it says which condition
     * failed. Nothing is sent on a refusal.
     */
    private fun querySnmpV3Identity(
        host: String,
        credentials: SnmpV3Credentials,
        timeoutMs: Int,
        band: DeviceBand
    ): SnmpMetadata? {
        if (!credentials.isUsable || !RustNetBridge.isRuntimeLoaded()) return null
        val bandName = when (band) {
            DeviceBand.CONFIRMED_PRINTER -> "ConfirmedPrinter"
            DeviceBand.PRINTER_CANDIDATE -> "PrinterCandidate"
            DeviceBand.UNKNOWN_DEVICE -> ""
        }
        val result = runCatching {
            RustNetBridge.snmpV3Probe(
                host = host,
                credentials = credentials,
                band = bandName,
                timeoutMs = timeoutMs
            )
        }.getOrNull() ?: return null
        if (!result.ok) return null
        return snmpV3IdentityOf(result.values)
    }

    /**
     * 51.9: what a v3 answer says about the device, and only that - the mapping on its own, so it can be
     * read without a socket or the engine.
     *
     * Null when the answer carries none of the three identity values: a printer that answered nothing has
     * no identity, and an empty [SnmpMetadata] would read as one that answered with blanks. The v3 read
     * gets sysDescr, hrDeviceDescr and the printer name; it does not get a location, a serial or a sysName,
     * so those stay empty rather than being copied from another read.
     */
    internal fun snmpV3IdentityOf(values: Map<String, String>): SnmpMetadata? {
        val sysDescr = values["sysDescr"].orEmpty()
        val deviceDescr = values["hrDeviceDescr"].orEmpty()
        val printerName = values["prtGeneralPrinterName"].orEmpty()
        if (sysDescr.isBlank() && deviceDescr.isBlank() && printerName.isBlank()) return null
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
}

data class WebIdentity(
    val title: String = "",
    val server: String = "",
    val body: String = "",
    /** The HTTP status the page answered with, or 0 when nothing answered. Read by the page probe's judge. */
    val status: Int = 0,
    /**
     * Situation 4: the Location header a redirect answered with, or "". Recorded because it is what
     * the response said - a redirect to an address that is not the one we asked is the one strong
     * sign a captive portal leaves, and it used to be thrown away here.
     */
    val redirectTarget: String = ""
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


