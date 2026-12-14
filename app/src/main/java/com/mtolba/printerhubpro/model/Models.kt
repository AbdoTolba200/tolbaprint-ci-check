package com.mtolba.printerhubpro.model

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Ignore
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.Locale
import java.util.UUID

enum class PrinterProtocol(val label: String) {
    AUTO("تلقائي"), RAW("RAW 9100"), IPP("IPP 631"), LPD("LPD 515")
}

/**
 * 34.1: which channel actually carried a job's bytes.
 *
 * This is a separate fact from [PrinterProtocol] because USB and Bluetooth are not protocols: the send dispatch
 * picks them from the printer's connection before it ever looks at a protocol, so a job can be carried over a
 * cable while its protocol column says IPP. One fact, one field.
 */
enum class JobTransport {
    NETWORK, USB, BLUETOOTH;

    companion object {
        /**
         * Reads the stored value. null means not recorded: a row written before the column existed, or a path
         * that never classified the transport. A value this build cannot name also reads null, because an
         * unknown transport cannot be assumed to be the network.
         */
        fun storedOrNull(raw: String?): JobTransport? {
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return null
            return JobTransport.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
        }
    }
}

/**
 * 34.1: can anything report this job's own state after it left the app?
 *
 * Only an IPP job carried over the network can: Get-Job-Attributes answers with the job's state, which is what a
 * cancel or a completion claim has to rest on. RAW, LPD and AUTO have no status channel, and neither does USB or
 * Bluetooth - no transport but the network has one, whatever protocol column the row carries.
 *
 * Both `when`s are exhaustive expressions over their enums with no else branch, so adding a [PrinterProtocol] or
 * a [JobTransport] member later does not compile until someone decides which side it falls on. Neither can
 * inherit "true" by accident, and an unknown or blank stored value is false: a channel this build cannot name is
 * not a channel it can promise.
 */
fun protocolReportsJobState(protocolUsed: String?, transport: String?): Boolean {
    return when (JobTransport.storedOrNull(transport)) {
        JobTransport.USB, JobTransport.BLUETOOTH -> false
        JobTransport.NETWORK, null -> {
            val protocol = PrinterProtocol.entries.firstOrNull {
                it.name.equals(protocolUsed?.trim().orEmpty(), ignoreCase = true)
            }
            when (protocol) {
                PrinterProtocol.IPP -> true
                PrinterProtocol.RAW, PrinterProtocol.LPD, PrinterProtocol.AUTO -> false
                null -> false
            }
        }
    }
}

/**
 * 6.16: the manual feed is its own physical feed, never a multipurpose tray.
 *
 * Rust keeps it separate (ipp_extractor.rs:273-274, and its test at :1948 proves manual and the
 * bypass tray are two different kinds). An enum that cannot name it leaves the app with no honest
 * word for a printer that reported one, so the manual feed is shown as the multipurpose tray -
 * which is the defect the page records on this row. [MANUAL] is appended last so a stored ordinal
 * keeps its meaning.
 */
enum class PaperSource(val label: String) {
    AUTO("تلقائي"), TRAY1("الدرج 1"), TRAY2("الدرج 2"), MP("درج متعدد الأغراض"), MANUAL("تغذية يدوية")
}

enum class PageOrientation(val label: String) {
    PORTRAIT("طولي"), LANDSCAPE("عرضي")
}

/**
 * UNKNOWN means nobody chose a size and the printer reported none: the media attribute is OMITTED
 * from the job and the printer uses its own setting ("Printer default"). It is never a capability.
 * Rust already omits an empty media; this brings Kotlin up to the same rule.
 *
 * The named sizes are the ones the job can send by name. They exist because the system print dialog
 * offers what the printer reported, and an offered size this enum cannot name is an offered size the
 * job cannot carry back: the answer would come home as null, read as "the dialog did not specify",
 * and the job would print at the printer's default while the dialog showed something else. A size
 * with no name here still round-trips through [PrintPayload.paperSizeWire], which carries the
 * printer's own keyword.
 */
enum class PaperSize(val label: String) {
    A4("A4"), A3("A3"), A5("A5"), A6("A6"), B5("B5"), JIS_B5("JIS B5"),
    LETTER("ليتر"), LEGAL("ليجال"), LEDGER("ليجر"), TABLOID("تابلويد"),
    UNKNOWN("حسب الطابعة")
}

/** UNKNOWN: print-quality is omitted from the job (printer default). See [PaperSize]. */
enum class PrintQuality(val label: String) {
    DRAFT("مسودة"), NORMAL("عادي"), HIGH("عالية"), UNKNOWN("حسب الطابعة")
}

enum class ColorMode(val label: String) {
    AUTO("تلقائي"), MONO("أبيض وأسود"), COLOR("ألوان")
}

enum class DuplexMode(val label: String) {
    AUTO("تلقائي"), SIMPLEX("وجه واحد"), DUPLEX_LONG("وجهان - الحافة الطويلة"), DUPLEX_SHORT("وجهان - الحافة القصيرة")
}

enum class ScalingMode(val label: String) {
    FIT_TO_PAGE("ملاءمة للصفحة"), ACTUAL_SIZE("الحجم الفعلي"), FILL_PAGE("تعبئة الصفحة")
}

enum class JobStatus(val label: String) {
    QUEUED("في الانتظار"),
    SUBMITTED("تم الإرسال"),
    SPOOLING("جارٍ التجهيز"),
    PRINTING("جارٍ الطباعة"),
    COMPLETED("اكتملت"),
    SUCCESS("نجحت"),
    FAILED("فشلت"),
    CANCELED("ملغاة"),
    /** Bytes may have reached a printer, but no evidence proves physical output. */
    UNKNOWN("النتيجة غير مؤكدة"),
    PENDING("معلقة")
}

enum class ReachabilityTruth(val label: String) {
    REACHABLE("يمكن الوصول"),
    UNREACHABLE("غير قابل للوصول"),
    LIMITED("محدود"),
    UNKNOWN("غير معروف"),
    NOT_REPORTED("غير مُبلّغ"),
    UNSUPPORTED("غير مدعوم")
}

enum class CapabilityAvailability(val label: String) {
    AVAILABLE("متاح"),
    LIMITED("محدود"),
    UNKNOWN("غير معروف"),
    NOT_REPORTED("غير مُبلّغ"),
    UNSUPPORTED("غير مدعوم")
}

enum class AppScreen(val label: String) {
    SPLASH("شاشة البداية"),
    ONBOARDING("الترحيب"),
    WELCOME("التهيئة"),
    HOME("الرئيسية"),
    PRINTERS("الطابعات"),
    HEALTH("الحالة"),
    TEST("الاختبارات"),
    SCAN("الاكتشاف"),
    JOBS("المهام"),
    INTERACTIVE("التفاعلي"),
    SETTINGS("الإعدادات"),
    MORE("المزيد"),
    WEB_SERVICE("خدمة الويب"),
    HELP("المساعدة"),
    ABOUT("حول التطبيق"),
    ALERTS("التنبيهات"),
    DIAGNOSTICS("التشخيص"),
    PRINTER_DETAILS("تفاصيل الطابعة"),
    HISTORY("السجل"),
    SAVED_PRINTERS("الطابعات المحفوظة"),
    ADD_PRINTER("إضافة طابعة")
}

enum class DiscoveryChannel(val label: String) {
    LAN("الشبكة المحلية (LAN)"),
    MDNS("mDNS"),
    WIFI_DIRECT("واي فاي مباشر"),
    BLUETOOTH("بلوتوث"),
    NFC("NFC"),
    USB("USB")
}

enum class PrinterOnlineState(val label: String) {
    ONLINE("متصلة"),
    OFFLINE("غير متصلة"),
    BUSY("مشغولة"),
    DEGRADED("أداء منخفض"),
    UNKNOWN("غير معروف"),
    NOT_REPORTED("غير مُبلّغ"),
    UNSUPPORTED("غير مدعوم")
}

enum class ConsumableState(val label: String) {
    OK("جيد"),
    LOW("منخفض"),
    EMPTY("فارغ"),
    UNKNOWN("غير معروف"),
    NOT_REPORTED("غير مُبلّغ"),
    UNSUPPORTED("غير مدعوم")
}

enum class TrayTelemetryState(val label: String) {
    READY("جاهز"),
    LOW("منخفض"),
    EMPTY("فارغ"),
    JAMMED("منحشر"),
    OPEN("مفتوح"),
    UNKNOWN("غير معروف"),
    NOT_REPORTED("غير مُبلّغ"),
    UNSUPPORTED("غير مدعوم")
}

enum class PaperTelemetryState(val label: String) {
    READY("جاهز"),
    LOW("منخفض"),
    EMPTY("فارغ"),
    JAMMED("منحشر"),
    UNKNOWN("غير معروف"),
    NOT_REPORTED("غير مُبلّغ"),
    UNSUPPORTED("غير مدعوم")
}

enum class ErrorTelemetryState(val label: String) {
    NONE("لا يوجد"),
    WARNING("تحذير"),
    ERROR("خطأ"),
    UNKNOWN("غير معروف"),
    NOT_REPORTED("غير مُبلّغ"),
    UNSUPPORTED("غير مدعوم")
}

data class TrayStatus(
    val source: PaperSource,
    val state: String = "غير معروف",
    val levelPercent: Int = -1
)

data class InkLevels(
    val k: Int = -1,
    val c: Int = -1,
    val m: Int = -1,
    val y: Int = -1
)

data class AppSettings(
    /** The boolean mirror every reader uses: true only when [themeMode] is dark. */
    val darkMode: Boolean = false,
    /**
     * Row 50.79: the theme the user chose - [ThemeModeSetting.LIGHT], [ThemeModeSetting.DARK] or
     * [ThemeModeSetting.SYSTEM]. Blank means "stored before this existed": the choice is then read from
     * [darkMode], so a file or a backup written earlier keeps meaning what it meant.
     */
    val themeMode: String = "",
    /**
     * Blank means "derive it from the network the phone is on" (nativeChooseSubnet). It used to be
     * "192.168.1", which made every fresh install sweep a network it was not on.
     */
    val defaultSubnet: String = "",
    val scanStart: Int = 1,
    // .254 is the last usable host of a /24; .255 is broadcast and the engine refuses it.
    val scanEnd: Int = 254,
    val timeoutMs: Int = 350,
    val lanDiscoveryEnabled: Boolean = true,
    val mdnsEnabled: Boolean = true,
    // Discovery channels default ON (rescue fix): they were silently skipped
    // on fresh installs because every optional channel defaulted to false.
    val wifiDirectEnabled: Boolean = true,
    val bluetoothDiscoveryEnabled: Boolean = true,
    val nfcDiscoveryEnabled: Boolean = true,
    val usbDiscoveryEnabled: Boolean = true,
    val snmpEnabled: Boolean = true,
    val snmpCommunity: String = "public",
    // 51.9 SNMP v3 (USM). Empty user means v3 is not configured and v1/v2c is used.
    val snmpV3User: String = "",
    val snmpV3Auth: String = "NONE",
    val snmpV3AuthPass: String = "",
    val vendorFallbackEnabled: Boolean = true,
    val advancedWebFingerprint: Boolean = true,
    /** Row 42: the app's own suggestions. Off means nothing is suggested to the user. */
    val suggestionsEnabled: Boolean = true,
    val useLastSettings: Boolean = true,
    val saveRecentFiles: Boolean = true,
    val preferredVendorFilter: String = "الكل",
    val securityLockEnabled: Boolean = false,
    val privacyLogEnabled: Boolean = true,
    val foregroundFriendlyTasks: Boolean = true,
    val previewBeforePrint: Boolean = true,
    val hasSeenOnboarding: Boolean = false,
    val expertMode: Boolean = false,
    val localWebServiceEnabled: Boolean = false,
    val localWebServicePort: Int = 18737,
    val localWebServicePairingRequired: Boolean = true,
    val ippAllowSelfSignedTls: Boolean = false,
    val ippJobPollingEnabled: Boolean = true,
    val eventNotificationsEnabled: Boolean = true,
    val aiEnabled: Boolean = false,
    val aiProviderId: String = "",
    val aiTimeoutMs: Int = 7000,
    val aiRetryCount: Int = 1,
    val aiAllowRawDocumentContent: Boolean = false,
    val pdfPresetName: String = "مسودة مكتبية",
    val imagePresetName: String = "صورة",
    val textPresetName: String = "أبيض وأسود",
    val recentFilesJson: String = "[]",
    val recentSettingsJson: String = "[]",
    val lastPrinterId: String? = null,
    val lastProtocol: String = PrinterProtocol.AUTO.name,
    val lastPaperSource: String = PaperSource.AUTO.name,
    val quickTextTemplate: String = "اختبار طباعة TolbaPrint",
    // Optional user-supplied cost model; zero means not configured.
    val costCurrency: String = "",
    val paperCostPerSheet: Double = 0.0,
    val pageCost: Double = 0.0,
    val colorSurchargePerPage: Double = 0.0,
    val tonerCostPerPercent: Double = 0.0,
    /**
     * 18.1: the user's switch for the optional cost estimate. null means they have never chosen, which keeps
     * the rule the app had before the switch existed: an estimate only when they configured a price. false
     * turns it off even with prices configured, and true is their explicit yes. Nothing is switched on for
     * someone who never asked, and nothing is taken away from someone who already did.
     */
    val costEstimationEnabled: Boolean? = null,
    /**
     * 18.1: price per sheet by paper type, keyed by the type as the printer names it. Empty means the user
     * configured none, which falls back to [paperCostPerSheet].
     */
    val paperCostByType: Map<String, Double> = emptyMap(),
    // 20.2: finished jobs older than this many days are deleted. 0 keeps everything and is the default
    // on purpose: WAVE4_CONTRACT line 21 said 30, but that would delete a user's history on update
    // without their choosing it. Allowed values are in JobRetentionRules.
    val jobRetentionDays: Int = 0,
    val lastJobPrinterId: String? = null,
    val lastJobProtocol: String? = null,
    val lastJobType: String? = null,
    val lastJobDocumentName: String? = null,
    val lastJobFilePath: String? = null
)

@Entity(tableName = "printers")
data class PrinterDevice(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String,
    val ip: String,
    val customName: String = "",
    val category: String = "عام",
    val tag: String = "",
    val notes: String = "",
    val brandHint: String = "",
    // The model the device itself reported: an SNMP answer, its own UPnP description, the USB
    // descriptor, or the core's analysis of protocol answers. Never a value read off a web page
    // or a catalog - those go in modelHintInferred, and only this field is evidence.
    val modelHint: String = "",
    @ColumnInfo(defaultValue = "''") val modelHintInferred: String = "",
    val connectionType: String = "يدوي",
    val status: String = "UNKNOWN",
    val deviceKind: String = "جهاز غير معروف",
    val serviceSummary: String = "",
    val rawSupported: Boolean = false,
    val ippSupported: Boolean = false,
    val lpdSupported: Boolean = false,
    val webSupported: Boolean = false,
    val snmpSupported: Boolean = false,
    val rawPort: Int = 9100,
    val ippPort: Int = 631,
    val lpdPort: Int = 515,
    val webPort: Int = 80,
    val webUrl: String = "",
    val ippUrl: String = "",
    val endpointHost: String = "",
    val endpointPort: Int = 0,
    val endpointPath: String = "",
    val endpointServiceType: String = "",
    val endpointProtocolGuess: String = "",
    val endpointReachability: String = "غير معروف",
    val endpointClassification: String = "غير معروف",
    val endpointReason: String = "",
    val endpointTxtRecords: String = "",
    val reachabilityTruth: String = ReachabilityTruth.UNKNOWN.name,
    val onlineTruth: String = PrinterOnlineState.UNKNOWN.name,
    val consumablesTruth: String = ConsumableState.NOT_REPORTED.name,
    val trayTruth: String = TrayTelemetryState.NOT_REPORTED.name,
    val paperTruth: String = PaperTelemetryState.NOT_REPORTED.name,
    val errorTruth: String = ErrorTelemetryState.NOT_REPORTED.name,
    val capabilityTruth: String = CapabilityAvailability.UNKNOWN.name,
    val diagnosticsJson: String = "{}",
    val jobTrackingJson: String = "{}",
    val mdnsName: String = "",
    val hostName: String = "",
    val locationHint: String = "",
    val serialHint: String = "",
    val macHint: String = "",
    // 46.2: the IEEE 1284 device id exactly as the printer reported it (IPP printer-device-id, PJL INFO ID
    // or the discovery record), or "" when no source read one. Empty means "never reported", never a value.
    // It is the key the bundled catalog is matched on, and it is not one of the identity's thirteen fields.
    @ColumnInfo(defaultValue = "''") val reportedDeviceId: String = "",
    val webTitle: String = "",
    val webServer: String = "",
    val presetName: String = "مخصص",
    val capabilitiesJson: String = "",
    val supportedPaperSources: String = "",
    val supportedPaperSizes: String = "",
    val supportedQualities: String = "",
    val supportedColorModes: String = "",
    val supportedDuplexModes: String = "",
    val supportedResolutions: String = "",
    val supportedMediaTypes: String = "",
    val vendorProfile: String = "عام",
    val modelProfileKey: String = "",
    val catalogModelName: String = "",
    val catalogImageUrl: String = "",
    val catalogProductUrl: String = "",
    val catalogDriverUrl: String = "",
    val catalogSource: String = "UNRESOLVED",
    val catalogResolvedAt: Long = 0,
    val deviceImageHint: String = "",
    val discoveryChannels: String = "LAN",
    val connectionAddress: String = "",
    val compatibilityNotes: String = "",
    val smartRecommendation: String = "",
    val tonerStatus: String = "غير معروف",
    val paperStatus: String = "غير معروف",
    val trayStatusJson: String = "[]",
    val inkLevelsJson: String = "{\"K\":-1,\"C\":-1,\"M\":-1,\"Y\":-1}",
    val isFavorite: Boolean = false,
    val isDefault: Boolean = false,
    val ignored: Boolean = false,
    val authRequired: Boolean = false,
    val authUser: String = "",
    val authPassword: String = "",
    val sensitiveLocked: Boolean = false,
    val defaultProtocol: String = PrinterProtocol.AUTO.name,
    val defaultPaperSource: String = PaperSource.AUTO.name,
    val defaultCopies: Int = 1,
    val defaultOrientation: String = PageOrientation.PORTRAIT.name,
    val defaultPaperSize: String = PaperSize.UNKNOWN.name,
    val defaultQuality: String = PrintQuality.UNKNOWN.name,
    val defaultColorMode: String = ColorMode.AUTO.name,
    val defaultDuplexMode: String = DuplexMode.AUTO.name,
    val defaultMargins: String = "عادي",
    val lastSeen: Long = System.currentTimeMillis(),
    val lastSuccessAt: Long = 0,
    val lastCapabilitiesSync: Long = 0,
    val lastPingOk: Boolean = false,
    val lastOpenPorts: String = "",
    val responseTimeMs: Long = 0,
    val compatibilityScore: Int = 0,
    val healthSummary: String = "غير معروف",
    val lastStatusDetails: String = "",
    // 51.24: the classification the user corrected by hand, kept so the next probe cannot
    // throw it away. Empty/zero means no correction was ever made on this printer.
    @ColumnInfo(defaultValue = "''") val kindOverride: String = "",
    @ColumnInfo(defaultValue = "0") val kindOverrideAt: Long = 0,
    /**
     * 31.7: storage for the consumables the printer reported, as JSON, for the per-device supply
     * view.
     *
     * Nullable with no column default on purpose, and that difference is the column's whole value:
     * null means no consumables information was ever recorded for this printer. It is not the same
     * as "[]", which means the printer reported none - that takes a writer, and null does not. A
     * null must never be read as the printer having said it has no consumables.
     *
     * Nothing populates this column at this branch head, so null is what every row holds. Supply
     * state has homes that are populated: SupplySnapshotEntity rows written through
     * historyDao.insertSupplySnapshot, and on the printer itself inkLevelsJson, tonerStatus and
     * consumablesTruth. This column is unpopulated storage, not a report.
     */
    val consumablesJson: String? = null,
    /** 15.2: the user's printer groups this printer belongs to, as PrinterGroups.serializeStored writes them. '' = in none. */
    @ColumnInfo(defaultValue = "''") val groupKeys: String = "",
    /**
     * The firmware version the printer itself reported (read from its PJL FWVER/VERSION answer), or null when it never
     * reported one. Written only through FirmwareVersionRules.merge, so a later query that returns nothing never erases it.
     */
    val firmwareVersion: String? = null
) {
    /**
     * Not a column, never read from the database, and deliberately outside the primary constructor: Room rejects an
     * ignored property in it, because the constructor then has one parameter more than the entity has fields and kapt
     * fails the whole build (every "Cannot find setter for field" in that log follows from it).
     *
     * Set only on the in-memory row the identity resolver hands back after it has removed stale catalog claims
     * (StaleCatalogClaims.kt), so savePrinter can tell "the claim was withdrawn" from "the caller never knew" and
     * does not put the stored name, links and image hint back on the row it is replacing. Nothing persists it: a row
     * read from the database always starts false, which is right, because the question it answers is about the one
     * save that follows the one clear.
     *
     * A data class copy() does not carry it. Every copy between the clear and the save has to hand it on, which is why
     * savePrinter takes it as a parameter (defaulting to this property) and why the resolver re-applies it on the rows
     * it returns from its cache and online paths.
     */
    @Ignore
    var catalogClaimsCleared: Boolean = false
}

@Entity(
    tableName = "print_jobs",
    indices = [Index(value = ["printerId", "fileType", "completedAt"])]
)
data class PrintJob(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val printerId: String? = null,
    val printerName: String,
    val printerIp: String,
    val documentName: String,
    val protocolUsed: String,
    val createdAt: Long = System.currentTimeMillis(),
    val status: String = JobStatus.PENDING.name,
    val lifecycleState: String = JobStatus.PENDING.name,
    val progressPercent: Int = -1,
    val truthfulEstimate: Boolean = false,
    val submittedAt: Long = 0,
    val completedAt: Long = 0,
    val statusSource: String = "",
    val traceId: String = "",
    /**
     * 50.45: the submission key this job was journaled under - JobCheckpoint.idempotencyKey, the same value the
     * recovery journal is keyed by, so the failure block can open the recovery plan for THIS job instead of
     * matching a job to a checkpoint on printer and time, which is a guess.
     *
     * Empty means this row never recorded one: every row written before v23, and any row whose send path had no
     * key in hand. Empty is not a default and must not be read as "the journal has it under some other name" -
     * the recovery surface is simply not offered for such a row.
     */
    @ColumnInfo(defaultValue = "")
    val submissionKey: String = "",
    val message: String = "",
    val fileType: String = "",
    val copies: Int = 1,
    val durationMs: Long = 0,
    val fileSizeBytes: Long = 0,
    val pageCount: Int = 0,
    val presetName: String = "",
    val retried: Boolean = false,
    val diagnosticLog: String = "",
    val pageRange: String = "All",
    val scalingMode: String = "",
    val targetGroup: String = "فردي",
    /** 11.2: paper size the job asked for. null = not recorded (printer default), never an invented A4. */
    val paperSize: String? = null,
    /** 11.2: colour mode the job asked for ("COLOR"/"MONO"...). null = not recorded. */
    val colorMode: String? = null,
    /** 11.2: true/false only when the job set sides; null = not recorded. */
    val duplex: Boolean? = null,
    /** 11.2: the printer's own IPP job-id, when it returned one. null = none was returned or kept. */
    val ippJobId: Int? = null,
    /** 11.2: pages the printer confirmed. null = unconfirmed, which is not zero. */
    val confirmedPages: Int? = null,
    /**
     * 50.4: the four fields below are what was SUBMITTED for this job, after the app's own preset adjustment.
     * They are not read back from the printer, so they are "settings sent", never "what the printer used".
     * null = not recorded (the option was automatic or unset), which is not a default value.
     */
    val orientation: String? = null,
    val quality: String? = null,
    val margins: String? = null,
    val paperSource: String? = null,
    /** 50.4: the media type submitted ("Auto" is stored as null). Same rule as the four above: settings sent. */
    val mediaType: String? = null,
    /**
     * 7.3: what the app changed in the stored defaults before this job (a JSON array of adjustments, "[]" when it
     * changed nothing). null = not recorded (jobs from before v18). Read it with PresetAdjustmentsCodec.
     */
    val presetAdjustmentsJson: String? = null,
    /** 11.2: a structured error code for a failed job (e.g. an IPP status keyword). null = none was reported; the readable text stays in [message] and [diagnosticLog]. */
    val errorCode: String? = null,
    /**
     * 34.1: which channel carried this job, from [JobTransport], or null when it was not recorded.
     *
     * null is not a default and not "the network": it means this row never recorded a transport, which is true
     * of every row written before v22, and [protocolReportsJobState] falls back to the protocol for those rows
     * exactly as the app behaved before. One honest limit: a row registered for a failure that happened before
     * any bytes were sent carries the printer's connection, not a transport that carried a job.
     */
    val transport: String? = null,
    /**
     * Where this job came from: a [com.mtolba.printerhubpro.printing.JobOrigin] wire value, or "" when the row
     * recorded none.
     *
     * "" is not "came from this app". It is what every row written before v26 holds, and what the send paths
     * that do not go through the canonical submit record. The queue row draws its origin line only for a row
     * that recorded one, so a blank here claims nothing.
     */
    @ColumnInfo(defaultValue = "")
    val origin: String = "",
    /**
     * The document check this job's own file went through, as a code from
     * [com.mtolba.printerhubpro.printing.DocumentSendPolicy], or null when no check ran or it found nothing
     * to say.
     *
     * null is not "the document was confirmed". It is the absence of a statement, which is why the row draws
     * nothing for it. The codes that can appear here are the ones that print anyway - DOCUMENT_UNREADABLE
     * today - because the two that refuse never reach a row: they stop the send at the document adapter, and
     * the system print dialog shows the refusal instead. A row therefore cannot express "the page count was
     * checked and matched"; it can only express the two ways the check found something to warn about, and one
     * of those cannot be computed where the row is created (a change in the bytes between the spool and the
     * send is invisible from here - see the note on DOCUMENT_BYTES_CHANGED in DocumentSendPolicy).
     */
    val documentCheck: String? = null,
    /**
     * 50.13.a: the key of a line the screen words itself, beside [message] which stays the host's sentence.
     * Empty means the row carries no key and the card shows the host's sentence exactly as before.
     */
    val explanationKey: String = "",
    /** 50.13.a: the values that key's sentence speaks, as JSON. Empty when there is no key. */
    val explanationParams: String = "",
    /**
     * The key of a line the screen words itself for [message], the host-side job message declared above. Empty
     * means the row carries no key and nothing about it changes.
     *
     * This is the same shape as [explanationKey] in a second place, not a new idea: the host composes those
     * sentences in English, and a host-composed sentence cannot follow the app's language. The row keeps the
     * sentence it was written with and gains a key beside it, so the screen words the line in its own language
     * and the record still says what the host said.
     */
    val messageKey: String = "",
    /** The values [messageKey]'s sentence speaks, as JSON. Empty when there is no key. */
    val messageParams: String = ""
)

@Entity(
    tableName = "job_events",
    indices = [Index("jobId"), Index("traceId")]
)
data class JobEventEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val jobId: String,
    val traceId: String,
    val state: String,
    val statusSource: String,
    val truthfulEstimate: Boolean,
    val progressPercent: Int,
    val message: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "supplies_history",
    indices = [Index("printerId")]
)
data class SupplySnapshotEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val printerId: String,
    val recordedAt: Long = System.currentTimeMillis(),
    val inkLevelsJson: String,
    val consumablesTruth: String,
    val tonerStatus: String,
    val rawJson: String
)

@Entity(
    tableName = "diagnostics_history",
    indices = [Index("printerId")]
)
data class DiagnosticRunEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val printerId: String,
    val traceId: String,
    val ranAt: Long = System.currentTimeMillis(),
    val healthSummary: String,
    val onlineTruth: String,
    val reachabilityTruth: String,
    val resultJson: String,
    val classification: String
)

@Entity(
    tableName = "discovery_history",
    indices = [Index("printerId")]
)
data class DiscoveryRecordEntity(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val printerId: String?,
    val ip: String,
    val hostname: String,
    val discoveryChannels: String,
    val discoveredAt: Long = System.currentTimeMillis(),
    val method: String,
    val identityJson: String
)

data class PrinterHealthResult(
    val pingOk: Boolean,
    val openPorts: List<Int>,
    val webUrl: String,
    val summary: String,
    val responseMs: Long = 0,
    val brand: String = "",
    val model: String = "",
    /** A model read off a web page rather than answered by the device. Display only, never evidence. */
    val modelInferred: String = "",
    val hostName: String = "",
    val mdnsName: String = "",
    val location: String = "",
    val serial: String = "",
    val mac: String = "",
    val webTitle: String = "",
    val webServer: String = "",
    val snmpOk: Boolean = false,
    val capabilities: String = "",
    val detailLines: List<String> = emptyList()
)

data class PrintPayload(
    val protocol: PrinterProtocol,
    val paperSource: PaperSource,
    /**
     * Spec 6.13-6.18: the media-source keyword the user actually chose, exactly as it goes on the
     * wire ("tray-1", "tray-3", "manual", "multipurpose", "roll"), or blank for the automatic
     * choice, which sends no media-source attribute at all.
     *
     * This field is the truth and [paperSource] is its typed projection: the enum holds four values
     * and cannot say "manual", "tray-3" or "roll", so anything the enum cannot express projects to
     * AUTO there. Every path that sends a tray reads this field first and falls back to
     * PaperSourceCatalog.wire(paperSource) only when it is blank, which is what an older stored
     * payload or a preset looks like.
     */
    val paperSourceWire: String = "",
    val copies: Int,
    val orientation: PageOrientation,
    /**
     * The orientation the user actually chose, exactly as it goes on the wire ("PORTRAIT",
     * "LANDSCAPE"), or blank when they chose nothing at all.
     *
     * This follows [paperSourceWire] for the same reason that field exists: the enum cannot say
     * "nobody chose", and PORTRAIT is the setup default rather than a decision. A job that sends
     * portrait over a landscape document tells a compliant device to turn the page sideways, so
     * blank means send no orientation-requested attribute and let the page's own geometry decide.
     * Blank is NOT a fallback to the enum - unlike paperSourceWire, there is nothing to fall back
     * to that is not a decision nobody made.
     */
    val orientationWire: String = "",
    /**
     * 34.26.b: the output order this job asks for, as PWG 5100.1 `page-delivery` ("standard",
     * "reverse-order", "same-order-reverse"), or blank when nobody chose one.
     *
     * Blank is not "standard": it sends no page-delivery attribute at all, so the printer prints in the order the
     * file has - exactly what it did before this field existed. Only IPP carries this; RAW, LPD and PJL have no
     * page-order attribute, and the setup screen says so rather than offering a choice that does nothing.
     */
    val pageDeliveryWire: String = "",
    val paperSize: PaperSize,
    /**
     * The media size the printer itself reported, exactly as its keyword reads
     * ("iso_b5_176x250mm", "na_govt-letter_8x10in", "custom_100x150mm"), or blank when the job
     * has no such keyword and [paperSize] is the whole answer.
     *
     * This follows [paperSourceWire] for the same reason that field exists: the enum cannot say
     * every size a printer can report, and a size the enum cannot say used to be a size the dialog
     * could not offer. When this is non-empty it is the truth and [paperSize] is its typed
     * projection, which is UNKNOWN for a size the enum has no name for.
     *
     * The IPP path reads this field first and falls back to the enum only when it is blank, which is
     * what a preset or an older record looks like. The PJL path deliberately does not: PJL's PAPER
     * takes its own enumerated names and not IPP registry keywords, so a keyword there would be a
     * value the printer cannot read. That path drops the line instead, and says so to the user.
     */
    val paperSizeWire: String = "",
    val quality: PrintQuality,
    val colorMode: ColorMode,
    val duplexMode: DuplexMode,
    val margins: String,
    /**
     * Spec 34.26: the margin this job will actually carry, in whole millimetres, already clamped to
     * what the printer advertised by MarginPolicy. null means the user specified no margin; 0 is a
     * real request. Absent and zero are different facts here and this field keeps them apart, but the
     * paths below do not all keep them apart, and a caller needs to know which is which:
     *  - the Android framework path cannot express the difference. It sets a margin attribute either
     *    way, and null becomes PrintAttributes.Margins.NO_MARGINS - an explicit zero-margin attribute,
     *    not the absence of one - so absent and zero leave it identically.
     *  - the IPP path carries the number in the media-col collection (media-top/bottom/left/right-margin,
     *    hundredths of a millimetre), and sends nothing at all when it is absent, so there the difference
     *    is preserved end to end.
     *  - the byte-only path cannot carry a margin at all, so the payload keeps null and
     *    MarginPolicy reports PATH_CANNOT_CARRY instead of quietly sending zero.
     *
     * [margins] stays the preset name the app has always carried; this is the number behind it.
     */
    val marginHundredthsOfMm: Int? = null,
    /**
     * Spec 6.19: pages per side this job asks for, or null when the user asked for nothing. Null and 1
     * both send no `number-up` attribute, because one page per side is the printer's default; a job that
     * asked for nothing must not look like a job that asked for one-up.
     *
     * Set only to a value the printer advertised in number-up-supported. A printer that said nothing
     * about n-up gets no attribute rather than a guess, which is why the field is null on that path.
     */
    val pagesPerSheet: Int? = null,
    val pageRange: String = "All",
    val scalingMode: String = "",
    val mediaType: String = "Auto",
    val requestTraceId: String = "",
    /**
     * 8.11 / 8.20: page rotation the user asked for, clockwise, in degrees. 0 means none.
     *
     * The framework adapter rotates the rendered page. The direct path (IPP / RAW / LPD) ships the
     * user's own bytes, so there [com.mtolba.printerhubpro.printing.PdfPageRotator] rewrites the PDF's
     * own /Rotate instead of rasterising, which would throw away the text layer.
     */
    val rotationDegrees: Int = 0,
    /**
     * 7.3: what the payload build changed because the printer does not list the stored default. Travels with
     * the payload, so it ends up on the job record it belongs to. Empty = this layer changed nothing.
     */
    val presetAdjustments: List<com.mtolba.printerhubpro.printing.PresetAdjustment> = emptyList(),
    /**
     * 6.20: this job asks to print borderless. False is the default so every construction site that
     * never knew about borderless keeps compiling and keeps sending an ordinary job.
     *
     * It is a request, not a capability: whether the printer can honour it is a fact about the
     * printer, read from its stored margins, and JobSettingsValidator refuses the job when that
     * fact says no. Nothing here decides it.
     */
    val borderless: Boolean = false,
    /**
     * 6.27: whether the copies come out collated (1,2,3,1,2,3) or not (1,1,1,2,2,2).
     *
     * It is a real setting with a real default, not a constant: collated is what a person means by
     * "two copies", and it is what the framing transports already produce, because they emit each
     * copy as its own job. On IPP the value travels as multiple-document-handling, and only when the
     * printer reported that it can do it (see PrinterRepository.collateWordFor). A single copy has
     * nothing to collate and sends nothing either way.
     */
    val collate: Boolean = true,
    /**
     * 34.11 / 813: the finishing this job asks for, in the printer's own vocabulary ("staple",
     * "punch", "bind"), or null when the job asks for none.
     *
     * It is sent: the job's options carry it as the finishings list, the engine maps the name to its
     * RFC 8011 finishings enum and writes the attribute, and a name the engine cannot map is dropped
     * and reported in finishingsNote rather than substituted with something close. The checkpoint
     * written at submit records the same choice, and the selection check holds it against what the
     * printer reported.
     *
     * Null is "no finishing asked for", and every caller with nothing to send passes it, so a job that
     * never asked cannot be recorded as one that did.
     */
    val finishing: String? = null
)

data class PrinterPreset(
    val name: String,
    val protocol: PrinterProtocol,
    val paperSource: PaperSource,
    val copies: Int,
    val orientation: PageOrientation,
    val paperSize: PaperSize,
    val quality: PrintQuality,
    val colorMode: ColorMode,
    val duplexMode: DuplexMode,
    val margins: String
)

val defaultPresets = listOf(
    PrinterPreset(
        name = "مسودة مكتبية",
        protocol = PrinterProtocol.AUTO,
        paperSource = PaperSource.TRAY1,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.DRAFT,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "عادي"
    ),
    PrinterPreset(
        name = "صورة",
        protocol = PrinterProtocol.AUTO,
        paperSource = PaperSource.MP,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.HIGH,
        colorMode = ColorMode.COLOR,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "صورة"
    ),
    PrinterPreset(
        name = "أبيض وأسود",
        protocol = PrinterProtocol.AUTO,
        paperSource = PaperSource.AUTO,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.MONO,
        duplexMode = DuplexMode.SIMPLEX,
        margins = "عادي"
    ),
    PrinterPreset(
        name = "طباعة على الوجهين",
        protocol = PrinterProtocol.AUTO,
        paperSource = PaperSource.TRAY1,
        copies = 1,
        orientation = PageOrientation.PORTRAIT,
        paperSize = PaperSize.A4,
        quality = PrintQuality.NORMAL,
        colorMode = ColorMode.AUTO,
        duplexMode = DuplexMode.DUPLEX_LONG,
        margins = "عادي"
    )
)

fun safeProtocol(value: String?) = PrinterProtocol.entries.firstOrNull { it.name == value } ?: PrinterProtocol.AUTO
fun safePaperSource(value: String?) = PaperSource.entries.firstOrNull { it.name == value } ?: PaperSource.AUTO
fun safeOrientation(value: String?) = PageOrientation.entries.firstOrNull { it.name == value } ?: PageOrientation.PORTRAIT
fun safePaperSize(value: String?) = PaperSize.entries.firstOrNull { it.name == value } ?: PaperSize.UNKNOWN
fun safeQuality(value: String?) = PrintQuality.entries.firstOrNull { it.name == value } ?: PrintQuality.UNKNOWN
fun safeColorMode(value: String?) = ColorMode.entries.firstOrNull { it.name == value } ?: ColorMode.AUTO
fun safeDuplexMode(value: String?) = DuplexMode.entries.firstOrNull { it.name == value } ?: DuplexMode.AUTO
fun safeJobStatus(value: String?) = JobStatus.entries.firstOrNull { it.name == value } ?: JobStatus.PENDING
fun safeReachabilityTruth(value: String?) = ReachabilityTruth.entries.firstOrNull { it.name == value } ?: ReachabilityTruth.UNKNOWN
fun safeCapabilityAvailability(value: String?) =
    CapabilityAvailability.entries.firstOrNull { it.name == value } ?: CapabilityAvailability.UNKNOWN

fun PrinterDevice.supportsProtocol(protocol: PrinterProtocol): Boolean {
    return when (protocol) {
        PrinterProtocol.AUTO -> true
        PrinterProtocol.RAW -> rawSupported
        PrinterProtocol.IPP -> {
            ippSupported ||
                resolvedIppUrl().isNotBlank() ||
                endpointServiceType.contains("ipp", true) ||
                protocolGuessResolved().contains("IPP", true)
        }
        PrinterProtocol.LPD -> lpdSupported
    }
}

fun PrinterDevice.isConfirmedIppPath(): Boolean {
    if (!supportsProtocol(PrinterProtocol.IPP)) return false
    val endpointClass = endpointClassification.trim()
    if (endpointClass.equals("StandardIPP", true) || endpointClass.equals("CustomIPP", true)) return true
    val truth = parseCapabilityAvailability(capabilityTruth)
    return (truth == CapabilityAvailability.AVAILABLE || truth == CapabilityAvailability.LIMITED) &&
        capabilitiesJson.isNotBlank()
}

/**
 * What AUTO means. IPP wins whenever the printer has an IPP endpoint, confirmed or not.
 * RAW 9100 and LPD 515 are plain TCP with no TLS, so AUTO must not pick them only because IPP
 * has not been confirmed yet. They are chosen on AUTO only when the printer has no IPP endpoint
 * at all; otherwise the user has to select them.
 *
 * "Has an IPP endpoint" is [supportsProtocol] for IPP, which also counts an unconfirmed protocol
 * guess or service-type hint. That is wider than "answers" on purpose: unknown means IPP, and a
 * failed IPP job is visible, where a silent downgrade to an unencrypted port is not. There is no
 * field that says "IPP was probed and failed", so a printer whose IPP is broken stops printing on
 * AUTO and the user picks RAW explicitly. Do not restore the RAW-first order as a fix for that.
 * This stays a pure function of printer fields; the IPP probe that sets them is in the refresh path.
 */
fun PrinterDevice.resolveAutoProtocol(): PrinterProtocol {
    if (supportsProtocol(PrinterProtocol.IPP)) return PrinterProtocol.IPP
    if (supportsProtocol(PrinterProtocol.RAW)) return PrinterProtocol.RAW
    if (supportsProtocol(PrinterProtocol.LPD)) return PrinterProtocol.LPD
    return PrinterProtocol.AUTO
}

fun PrinterDevice.resolveRequestedProtocol(requested: PrinterProtocol): PrinterProtocol {
    return when {
        requested == PrinterProtocol.AUTO -> resolveAutoProtocol()
        supportsProtocol(requested) -> requested
        else -> resolveAutoProtocol()
    }
}

/**
 * 34.1: true when this printer is reached over USB: its connection type or its discovery channels say so.
 * The one definition of that test; the repository's isUsbPrinter delegates here so the send dispatch and the
 * job write cannot disagree about it.
 */
fun PrinterDevice.isUsbConnected(): Boolean =
    connectionType.contains("USB", true) || discoveryChannels.contains("USB", true)

/**
 * 34.1: which channel a send to this printer will use, in the order the send dispatch checks them: USB first,
 * then Bluetooth, then the network. The order is the dispatch's order (PrinterRepository.sendTextByProtocol), so
 * a printer that offers both USB and IPP classifies as USB - the branch that would really run.
 */
fun PrinterDevice.jobTransport(): JobTransport = when {
    isUsbConnected() -> JobTransport.USB
    connectionType.contains("Bluetooth", true) -> JobTransport.BLUETOOTH
    else -> JobTransport.NETWORK
}

/**
 * 34.1: what actually carried this job, for display. USB and Bluetooth have no protocol in the job's sense, so
 * the transport is the fact; a network job's protocol (IPP, RAW, LPD) is the fact. A row with no recorded
 * transport shows its protocol, which is what it showed before the column existed.
 */
fun PrintJob.transportOrProtocolLabel(): String =
    carrierLabelNeutral(protocolUsed, JobTransport.storedOrNull(transport))

/**
 * 51: what carried a send, as a value that belongs to no language. The same decision
 * [PrintJob.transportOrProtocolLabel] makes, for a caller that has the protocol and transport in hand rather than a
 * row - and it is the value a keyed line travels with, because a phrase like "بروتوكول RAW" in a message param would
 * put Arabic words on an English screen, which is the defect the keys exist to fix.
 */
fun carrierLabelNeutral(protocolUsed: String, transport: JobTransport?): String = when (transport) {
    JobTransport.USB -> "USB"
    JobTransport.BLUETOOTH -> "Bluetooth"
    JobTransport.NETWORK, null -> protocolUsed
}

/**
 * 34.1: the Arabic phrase for what carried a send, for a message body: the protocol when it went over the
 * network, the transport otherwise. The same decision [transportOrProtocolLabel] makes, phrased for a sentence.
 */
fun carrierLabelAr(protocolUsed: String, transport: JobTransport): String = when (transport) {
    JobTransport.NETWORK -> "بروتوكول $protocolUsed"
    JobTransport.USB -> "الاتصال USB"
    JobTransport.BLUETOOTH -> "الاتصال Bluetooth"
}

/**
 * 34.1: the network protocol that carried this job, for a field named "protocol" in something another program or
 * the on-device model reads. Empty when the job went over USB or Bluetooth, because then no protocol carried it:
 * the protocol column still holds the candidate the dispatch chose, and this is the value that must not claim it
 * was used. A row with no recorded transport keeps its stored value, which is the pre-v22 behaviour.
 */
fun PrintJob.carriedProtocolOrEmpty(): String = when (JobTransport.storedOrNull(transport)) {
    JobTransport.USB, JobTransport.BLUETOOTH -> ""
    JobTransport.NETWORK, null -> protocolUsed
}

/**
 * 34.1: the Arabic label for what [transportOrProtocolLabel] returns. A USB or Bluetooth row is showing a
 * transport, so calling it a protocol would be a second lie on the same line.
 */
fun PrintJob.transportOrProtocolLabelAr(): String = when (JobTransport.storedOrNull(transport)) {
    JobTransport.USB, JobTransport.BLUETOOTH -> "الاتصال"
    JobTransport.NETWORK, null -> "البروتوكول"
}

fun PrinterDevice.supportedProtocolsOrdered(): List<PrinterProtocol> {
    val ordered = linkedSetOf<PrinterProtocol>()
    resolveAutoProtocol().takeIf { it != PrinterProtocol.AUTO }?.let { ordered += it }
    if (supportsProtocol(PrinterProtocol.IPP)) ordered += PrinterProtocol.IPP
    if (supportsProtocol(PrinterProtocol.RAW)) ordered += PrinterProtocol.RAW
    if (supportsProtocol(PrinterProtocol.LPD)) ordered += PrinterProtocol.LPD
    return ordered.toList()
}

fun parsePaperSources(value: String) = value.split(',').mapNotNull { raw -> PaperSource.entries.firstOrNull { it.name == raw.trim() } }
// UNKNOWN is "not reported", never a reported capability, so it is not parsed into a list.
fun parsePaperSizes(value: String) = value.split(',').mapNotNull { raw -> PaperSize.entries.firstOrNull { it.name == raw.trim() && it != PaperSize.UNKNOWN } }
fun parseQualities(value: String) = value.split(',').mapNotNull { raw -> PrintQuality.entries.firstOrNull { it.name == raw.trim() && it != PrintQuality.UNKNOWN } }
fun parseColorModes(value: String) = value.split(',').mapNotNull { raw -> ColorMode.entries.firstOrNull { it.name == raw.trim() } }
fun parseDuplexModes(value: String) = value.split(',').mapNotNull { raw -> DuplexMode.entries.firstOrNull { it.name == raw.trim() } }
fun parseCommaList(value: String) = value.split(',').map { it.trim() }.filter { it.isNotBlank() }
fun parseDiscoveryChannels(value: String) = value.split(',').mapNotNull { raw -> DiscoveryChannel.entries.firstOrNull { it.name == raw.trim() } }.ifEmpty { listOf(DiscoveryChannel.LAN) }

private fun normalizeTelemetryToken(raw: String?): String {
    return raw.orEmpty().trim().lowercase()
}

fun parseReachabilityTruth(raw: String?): ReachabilityTruth {
    val token = normalizeTelemetryToken(raw)
    if (token.isBlank()) return ReachabilityTruth.NOT_REPORTED
    if (token.contains("unsupported")) return ReachabilityTruth.UNSUPPORTED
    if (token.contains("notreported") || token.contains("not_reported") || token.contains("not reported")) {
        return ReachabilityTruth.NOT_REPORTED
    }
    if (token.contains("limited") || token.contains("degraded") || token.contains("partial")) {
        return ReachabilityTruth.LIMITED
    }
    if (token.contains("reachable") || token.contains("online") || token.contains("ok")) return ReachabilityTruth.REACHABLE
    if (token.contains("unreachable") || token.contains("offline") || token.contains("failed")) return ReachabilityTruth.UNREACHABLE
    if (token.contains("unknown")) return ReachabilityTruth.UNKNOWN
    return ReachabilityTruth.UNKNOWN
}

fun parseOnlineState(raw: String?): PrinterOnlineState {
    val token = normalizeTelemetryToken(raw)
    if (token.isBlank()) return PrinterOnlineState.NOT_REPORTED
    if (token.contains("unsupported")) return PrinterOnlineState.UNSUPPORTED
    if (token.contains("notreported") || token.contains("not_reported") || token.contains("not reported")) {
        return PrinterOnlineState.NOT_REPORTED
    }
    if (token.contains("offline") || token.contains("unreachable")) return PrinterOnlineState.OFFLINE
    if (token.contains("busy") || token.contains("printing")) return PrinterOnlineState.BUSY
    if (token.contains("slow") || token.contains("degraded")) return PrinterOnlineState.DEGRADED
    if (token.contains("online") || token.contains("ready") || token.contains("idle") || token.contains("reachable")) {
        return PrinterOnlineState.ONLINE
    }
    if (token.contains("unknown")) return PrinterOnlineState.UNKNOWN
    return PrinterOnlineState.UNKNOWN
}

fun parseConsumableState(raw: String?): ConsumableState {
    val token = normalizeTelemetryToken(raw)
    if (token.isBlank()) return ConsumableState.NOT_REPORTED
    if (token.contains("unsupported")) return ConsumableState.UNSUPPORTED
    if (token.contains("notreported") || token.contains("not_reported") || token.contains("not reported")) {
        return ConsumableState.NOT_REPORTED
    }
    if (token.contains("empty") || token.contains("depleted") || token.contains("out")) return ConsumableState.EMPTY
    if (token.contains("low")) return ConsumableState.LOW
    if (token.contains("ok") || token.contains("ready") || token.contains("normal") || token.contains("good") || token.contains("full")) {
        return ConsumableState.OK
    }
    if (token.contains("unknown")) return ConsumableState.UNKNOWN
    return ConsumableState.UNKNOWN
}

fun parseTrayTelemetryState(raw: String?): TrayTelemetryState {
    val token = normalizeTelemetryToken(raw)
    if (token.isBlank()) return TrayTelemetryState.NOT_REPORTED
    if (token.contains("unsupported")) return TrayTelemetryState.UNSUPPORTED
    if (token.contains("notreported") || token.contains("not_reported") || token.contains("not reported")) {
        return TrayTelemetryState.NOT_REPORTED
    }
    if (token.contains("jam")) return TrayTelemetryState.JAMMED
    if (token.contains("open")) return TrayTelemetryState.OPEN
    if (token.contains("empty") || token.contains("out")) return TrayTelemetryState.EMPTY
    if (token.contains("low")) return TrayTelemetryState.LOW
    if (token.contains("ready") || token.contains("ok") || token.contains("full") || token.contains("loaded")) {
        return TrayTelemetryState.READY
    }
    if (token.contains("unknown")) return TrayTelemetryState.UNKNOWN
    return TrayTelemetryState.UNKNOWN
}

fun parsePaperTelemetryState(raw: String?): PaperTelemetryState {
    val token = normalizeTelemetryToken(raw)
    if (token.isBlank()) return PaperTelemetryState.NOT_REPORTED
    if (token.contains("unsupported")) return PaperTelemetryState.UNSUPPORTED
    if (token.contains("notreported") || token.contains("not_reported") || token.contains("not reported")) {
        return PaperTelemetryState.NOT_REPORTED
    }
    if (token.contains("jam")) return PaperTelemetryState.JAMMED
    if (token.contains("empty") || token.contains("out")) return PaperTelemetryState.EMPTY
    if (token.contains("low")) return PaperTelemetryState.LOW
    if (token.contains("ready") || token.contains("ok") || token.contains("available") || token.contains("loaded")) {
        return PaperTelemetryState.READY
    }
    if (token.contains("unknown")) return PaperTelemetryState.UNKNOWN
    return PaperTelemetryState.UNKNOWN
}

fun parseErrorTelemetryState(raw: String?): ErrorTelemetryState {
    val token = normalizeTelemetryToken(raw)
    if (token.isBlank()) return ErrorTelemetryState.NOT_REPORTED
    if (token.contains("unsupported")) return ErrorTelemetryState.UNSUPPORTED
    if (token.contains("notreported") || token.contains("not_reported") || token.contains("not reported")) {
        return ErrorTelemetryState.NOT_REPORTED
    }
    if (token.contains("no error") || token == "none" || token.contains("ok") || token.contains("ready")) {
        return ErrorTelemetryState.NONE
    }
    if (token.contains("warning") || token.contains("attention") || token.contains("low")) {
        return ErrorTelemetryState.WARNING
    }
    if (token.contains("error") || token.contains("fail") || token.contains("jam") || token.contains("offline")) {
        return ErrorTelemetryState.ERROR
    }
    if (token.contains("unknown")) return ErrorTelemetryState.UNKNOWN
    return ErrorTelemetryState.UNKNOWN
}

fun parseCapabilityAvailability(raw: String?): CapabilityAvailability {
    val token = normalizeTelemetryToken(raw)
    if (token.isBlank()) return CapabilityAvailability.NOT_REPORTED
    if (token.contains("unsupported")) return CapabilityAvailability.UNSUPPORTED
    if (token.contains("notreported") || token.contains("not_reported") || token.contains("not reported")) {
        return CapabilityAvailability.NOT_REPORTED
    }
    if (token.contains("limited") || token.contains("partial")) return CapabilityAvailability.LIMITED
    if (token.contains("available") || token.contains("supported") || token.contains("ok")) return CapabilityAvailability.AVAILABLE
    if (token.contains("unknown")) return CapabilityAvailability.UNKNOWN
    return CapabilityAvailability.UNKNOWN
}

fun PrinterDevice.onlineState(): PrinterOnlineState = parseOnlineState(status)

fun PrinterDevice.tonerState(): ConsumableState = parseConsumableState(tonerStatus)

fun PrinterDevice.paperState(): PaperTelemetryState = parsePaperTelemetryState(paperStatus)

fun PrinterDevice.errorState(): ErrorTelemetryState {
    val merged = listOf(lastStatusDetails, healthSummary).filter { it.isNotBlank() }.joinToString(" ")
    return parseErrorTelemetryState(merged)
}

private fun normalizeEndpointPath(raw: String): String {
    val clean = raw.trim().substringBefore('?').substringBefore('#').trim()
    if (clean.isBlank()) return ""
    return if (clean.startsWith("/")) clean else "/$clean"
}

/**
 * The host a request may be addressed to.
 *
 * A host is an address, so a value that is not host-shaped is skipped instead of returned. SNMP
 * sysName is the model ("TolbaPrint Lab LP-100"), it was stored in endpointHost, and it reached both
 * the dial path and the icon path as if it were an address: a URL with spaces in it, and a dial that
 * could not answer. The address the device answered on is the last fallback and the only one that is
 * always usable.
 */
fun PrinterDevice.endpointHostResolved(): String {
    val endpoint = endpointHost.trim().trimEnd('.')
    if (HostShape.isHostShaped(endpoint)) return endpoint
    val name = hostName.trim().trimEnd('.')
    if (HostShape.isHostShaped(name)) return name
    return ip.trim()
}

fun PrinterDevice.endpointPortResolved(): Int {
    return when {
        endpointPort > 0 -> endpointPort
        ippSupported && ippPort > 0 -> ippPort
        else -> 0
    }
}

fun PrinterDevice.endpointPathResolved(): String = normalizeEndpointPath(endpointPath)

fun PrinterDevice.protocolGuessResolved(): String {
    if (endpointProtocolGuess.isNotBlank()) return endpointProtocolGuess
    return when {
        ippSupported -> "IPP"
        rawSupported -> "RAW"
        lpdSupported -> "LPD"
        else -> "غير معروف"
    }
}

fun PrinterDevice.isIppEndpointHinted(): Boolean {
    if (ippSupported) return true
    val text = listOf(endpointProtocolGuess, endpointServiceType).joinToString(" ").lowercase(Locale.US)
    return text.contains("ipp")
}

fun PrinterDevice.resolvedIppUrl(): String {
    val explicit = ippUrl.trim()
    if (explicit.isNotBlank()) return explicit
    if (!isIppEndpointHinted()) return ""

    val host = endpointHostResolved()
    if (host.isBlank() || host == "0.0.0.0") return ""

    val text = listOf(endpointProtocolGuess, endpointServiceType).joinToString(" ").lowercase(Locale.US)
    val secure = text.contains("ipps")
    val scheme = if (secure) "https" else "http"
    val port = when {
        endpointPort > 0 -> endpointPort
        ippPort > 0 -> ippPort
        secure -> 443
        else -> 631
    }
    val path = endpointPathResolved().ifBlank { "/" }
    return if ((scheme == "http" && port == 80) || (scheme == "https" && port == 443)) {
        "$scheme://$host$path"
    } else {
        "$scheme://$host:$port$path"
    }
}

fun PrinterDevice.endpointReachabilityResolved(): String {
    if (endpointReachability.isNotBlank()) return endpointReachability
    return if (lastPingOk) "قابل للوصول" else "غير معروف"
}

