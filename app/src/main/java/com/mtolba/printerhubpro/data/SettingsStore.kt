package com.mtolba.printerhubpro.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.mtolba.printerhubpro.model.AppSettings
import com.mtolba.printerhubpro.printing.DecisionPolicy
import com.mtolba.printerhubpro.printing.DecisionWeights
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "tolbaprint_settings")

/**
 * I-6 (spec §21): per-event notification gates. `eventNotificationsEnabled` on
 * AppSettings stays the master switch; these four flags are ANDed with it by the
 * notification paths in PrinterRepository. All of them are ON by default, so a user who has never opened settings keeps exactly the
 * notifications they already get. A key that was never written (the user never touched the
 * setting) reads as on; any explicitly saved value, including an explicit false, is kept
 * because saveNotificationPrefs writes the key.
 */
data class NotificationPrefs(
    val printerOffline: Boolean = true,
    val paperOut: Boolean = true,
    val tonerLow: Boolean = true,
    val jobCompleted: Boolean = true,
    /**
     * Critical printer errors (jam, service call, hardware fault). On by default by the
     * user's instruction of 2026-12-01 to turn alerts on; the switch exists so it can be
     * turned off, not so it ships off.
     */
    val criticalError: Boolean = true,
    /** 21.2 "Print Job Accepted": the printer took the job. Says accepted, never printed. */
    val jobAccepted: Boolean = true,
    /** 21.2 "Printing Started", only when the printer reported it. */
    val jobStarted: Boolean = true,
    /** 21.2 "Print Failed". */
    val jobFailed: Boolean = true
)

/**
 * Keys whose values must never leave the device in a settings export (spec §20.3).
 *
 * The rule is unconditional on purpose: there is no include-secrets parameter, no override
 * flag and no debug switch on this path. An export that can be told to include a printer
 * password leaks it the moment someone ticks a box, so the decision lives here and nowhere
 * else.
 *
 * Two layers:
 *  - [KEYS] names the secret keys this build writes today.
 *  - [PREFIXES] catches keys added by other layers later (per-printer PINs, TLS pins, IPP
 *    credentials) without anyone having to remember to edit this file.
 */
object SecretSettings {

    /** Secret keys written by this build. */
    val KEYS: Set<String> = setOf(
        "snmpCommunity",
        "snmpV3AuthPass",
        "printerPin",
        "printerPassword",
        "tlsPin",
        "ippCredential"
    )

    /** Any key starting with one of these is secret, whoever wrote it. */
    val PREFIXES: List<String> = listOf(
        "secret",
        "credential",
        "password",
        "printerPin",
        "printerPassword",
        "tlsPin",
        "ippCredential",
        "authToken",
        "apiKey",
        "snmpV3AuthPass"
    )

    fun isSecret(key: String): Boolean {
        if (key in KEYS) return true
        val lower = key.lowercase()
        return PREFIXES.any { lower.startsWith(it.lowercase()) }
    }

    /** Every key the export path must drop. */
    fun all(): Set<String> = KEYS.toSet()

    /** Drops secret keys from an export payload. Takes no opt-in by design. */
    fun <T> filterExport(entries: Map<String, T>): Map<String, T> =
        entries.filterKeys { !isSecret(it) }
}

class SettingsStore(private val context: Context) {
    /**
     * Every key this build writes.
     *
     * `internal` rather than `private` for one reason: SettingsStoreExportExhaustivenessTest has to
     * enumerate these keys to prove that each is either secret or safe, and a reflection-only route
     * could not find a private nested object - it came back empty and the test failed on it. Naming
     * the object in the source lets the compiler prove it exists. Nothing outside this module sees
     * it, and nothing writes to DataStore through it from outside.
     */
    internal object Keys {
        val darkMode = booleanPreferencesKey("darkMode")
        val defaultSubnet = stringPreferencesKey("defaultSubnet")
        val scanStart = intPreferencesKey("scanStart")
        val scanEnd = intPreferencesKey("scanEnd")
        val timeoutMs = intPreferencesKey("timeoutMs")
        val jobRetentionDays = intPreferencesKey("jobRetentionDays")
        val lanDiscoveryEnabled = booleanPreferencesKey("lanDiscoveryEnabled")
        val mdnsEnabled = booleanPreferencesKey("mdnsEnabled")
        val wifiDirectEnabled = booleanPreferencesKey("wifiDirectEnabled")
        val bluetoothDiscoveryEnabled = booleanPreferencesKey("bluetoothDiscoveryEnabled")
        val nfcDiscoveryEnabled = booleanPreferencesKey("nfcDiscoveryEnabled")
        val usbDiscoveryEnabled = booleanPreferencesKey("usbDiscoveryEnabled")
        val snmpEnabled = booleanPreferencesKey("snmpEnabled")
        val snmpCommunity = stringPreferencesKey("snmpCommunity")
        val vendorFallbackEnabled = booleanPreferencesKey("vendorFallbackEnabled")
        val advancedWebFingerprint = booleanPreferencesKey("advancedWebFingerprint")
        val askBeforePrinting = booleanPreferencesKey("askBeforePrinting")
        /** Spec chapter 12: the saved numeral choice. Absent = never chosen. Read it through [numeralStyleOnce]. */
        val numeralStyle = stringPreferencesKey("numeralStyle")
        val useLastSettings = booleanPreferencesKey("useLastSettings")
        val saveRecentFiles = booleanPreferencesKey("saveRecentFiles")
        val preferredVendorFilter = stringPreferencesKey("preferredVendorFilter")
        val securityLockEnabled = booleanPreferencesKey("securityLockEnabled")
        val privacyLogEnabled = booleanPreferencesKey("privacyLogEnabled")
        val foregroundFriendlyTasks = booleanPreferencesKey("foregroundFriendlyTasks")
        val showDynamicCapabilities = booleanPreferencesKey("showDynamicCapabilities")
        val autoRotate = booleanPreferencesKey("autoRotate")
        val previewBeforePrint = booleanPreferencesKey("previewBeforePrint")
        val printFrameworkEnabled = booleanPreferencesKey("printFrameworkEnabled")
        val localWebServiceEnabled = booleanPreferencesKey("localWebServiceEnabled")
        val localWebServicePort = intPreferencesKey("localWebServicePort")
        val localWebServicePairingRequired = booleanPreferencesKey("localWebServicePairingRequired")
        val ippAllowSelfSignedTls = booleanPreferencesKey("ippAllowSelfSignedTls")
        val ippJobPollingEnabled = booleanPreferencesKey("ippJobPollingEnabled")
        val eventNotificationsEnabled = booleanPreferencesKey("eventNotificationsEnabled")
        val notifPrinterOffline = booleanPreferencesKey("notifPrinterOffline")
        val notifPaperOut = booleanPreferencesKey("notifPaperOut")
        val notifTonerLow = booleanPreferencesKey("notifTonerLow")
        val notifJobCompleted = booleanPreferencesKey("notifJobCompleted")
        val notifCriticalError = booleanPreferencesKey("a60_alert_critical_enabled")
        val notifJobAccepted = booleanPreferencesKey("notifJobAccepted")
        val notifJobStarted = booleanPreferencesKey("notifJobStarted")
        val notifJobFailed = booleanPreferencesKey("notifJobFailed")
        val policyAllowAutoSwitch = booleanPreferencesKey("decisionAllowAutoSwitchWhenBusy")
        val policyLowSupply = intPreferencesKey("decisionLowSupplyThresholdPercent")
        val policyLowPaper = intPreferencesKey("decisionLowPaperThresholdPercent")
        val policyCloseScoreGap = doublePreferencesKey("decisionCloseScoreGap")
        val policyStaleAfter = longPreferencesKey("decisionStaleAfterSeconds")
        val weightQueue = doublePreferencesKey("decisionWeightQueue")
        val weightResources = doublePreferencesKey("decisionWeightResources")
        val weightFreshness = doublePreferencesKey("decisionWeightFreshness")
        val weightReliability = doublePreferencesKey("decisionWeightReliability")
        val weightPreference = doublePreferencesKey("decisionWeightPreference")
        val aiEnabled = booleanPreferencesKey("aiEnabled")
        val aiProviderId = stringPreferencesKey("aiProviderId")
        val aiTimeoutMs = intPreferencesKey("aiTimeoutMs")
        val aiRetryCount = intPreferencesKey("aiRetryCount")
        val aiAllowRawDocumentContent = booleanPreferencesKey("aiAllowRawDocumentContent")
        val pdfPresetName = stringPreferencesKey("pdfPresetName")
        val imagePresetName = stringPreferencesKey("imagePresetName")
        val textPresetName = stringPreferencesKey("textPresetName")
        val recentFilesJson = stringPreferencesKey("recentFilesJson")
        val recentSettingsJson = stringPreferencesKey("recentSettingsJson")
        val lastPrinterId = stringPreferencesKey("lastPrinterId")
        val lastProtocol = stringPreferencesKey("lastProtocol")
        val lastPaperSource = stringPreferencesKey("lastPaperSource")
        val quickTextTemplate = stringPreferencesKey("quickTextTemplate")
        val costCurrency = stringPreferencesKey("costCurrency")
        val paperCostPerSheet = doublePreferencesKey("paperCostPerSheet")
        val pageCost = doublePreferencesKey("pageCost")
        val colorSurchargePerPage = doublePreferencesKey("colorSurchargePerPage")
        val tonerCostPerPercent = doublePreferencesKey("tonerCostPerPercent")
        // 18.1: absent means the user never chose, which is not the same as off (see AppSettings).
        val costEstimationEnabled = booleanPreferencesKey("costEstimationEnabled")
        // 18.1: one "type=price" line per paper type. A text key, not JSON, so a backup stays readable and a
        // malformed line can be skipped without losing the rest.
        val paperCostByType = stringPreferencesKey("paperCostByType")
        val lastJobPrinterId = stringPreferencesKey("lastJobPrinterId")
        val lastJobProtocol = stringPreferencesKey("lastJobProtocol")
        val lastJobType = stringPreferencesKey("lastJobType")
        val lastJobDocumentName = stringPreferencesKey("lastJobDocumentName")
        val lastJobFilePath = stringPreferencesKey("lastJobFilePath")
    }

    /**
     * §20.3: keys that must never be exported. Unconditional; there is deliberately no
     * parameter to include them.
     */
    fun sensitiveSettingKeys(): Set<String> = SecretSettings.all()

    fun isSecret(key: String): Boolean = SecretSettings.isSecret(key)

    val settings: Flow<AppSettings> = context.dataStore.data.map { prefs -> prefs.toSettings() }

    val notificationPrefs: Flow<NotificationPrefs> = context.dataStore.data.map { prefs ->
        NotificationPrefs(
            printerOffline = prefs[Keys.notifPrinterOffline] ?: true,
            paperOut = prefs[Keys.notifPaperOut] ?: true,
            tonerLow = prefs[Keys.notifTonerLow] ?: true,
            jobCompleted = prefs[Keys.notifJobCompleted] ?: true,
            criticalError = prefs[Keys.notifCriticalError] ?: true,
            jobAccepted = prefs[Keys.notifJobAccepted] ?: true,
            jobStarted = prefs[Keys.notifJobStarted] ?: true,
            jobFailed = prefs[Keys.notifJobFailed] ?: true
        )
    }

    suspend fun notificationPrefsOnce(): NotificationPrefs = notificationPrefs.first()

    /**
     * The saved numeral style, or null when the user never chose one (the UI then uses its own default;
     * null is "not chosen", not a style). A stored value that is not a known style also reads as null.
     */
    suspend fun numeralStyleOnce(): String? =
        com.mtolba.printerhubpro.flutter.NumeralStyle.parse(context.dataStore.data.first()[Keys.numeralStyle])

    /** Saves a known style, or clears the choice when [style] is null. Anything else is refused before it is stored. */
    suspend fun saveNumeralStyle(style: String?) {
        val checked = if (style == null) null else
            com.mtolba.printerhubpro.flutter.NumeralStyle.parse(style)
                ?: throw IllegalArgumentException("Unknown numeral style")
        context.dataStore.edit { store ->
            if (checked == null) store.remove(Keys.numeralStyle) else store[Keys.numeralStyle] = checked
        }
    }

    suspend fun saveNotificationPrefs(prefs: NotificationPrefs) {
        context.dataStore.edit { store ->
            store[Keys.notifPrinterOffline] = prefs.printerOffline
            store[Keys.notifPaperOut] = prefs.paperOut
            store[Keys.notifTonerLow] = prefs.tonerLow
            store[Keys.notifJobCompleted] = prefs.jobCompleted
            store[Keys.notifCriticalError] = prefs.criticalError
            store[Keys.notifJobAccepted] = prefs.jobAccepted
            store[Keys.notifJobStarted] = prefs.jobStarted
            store[Keys.notifJobFailed] = prefs.jobFailed
        }
    }

    /**
     * The decision policy slice 5's engine scores with (spec §30). Storage only: the
     * meaning of every field lives in DecisionPolicy, and the defaults come from
     * DecisionPolicy() itself so there is one source of truth for them.
     */
    val decisionPolicy: Flow<DecisionPolicy> = context.dataStore.data.map { prefs ->
        prefs.toDecisionPolicy()
    }

    suspend fun decisionPolicyOnce(): DecisionPolicy = decisionPolicy.first()

    suspend fun saveDecisionPolicy(policy: DecisionPolicy) {
        context.dataStore.edit { store ->
            store[Keys.policyAllowAutoSwitch] = policy.allowAutoSwitchWhenBusy
            store[Keys.policyLowSupply] = policy.lowSupplyThresholdPercent
            store[Keys.policyLowPaper] = policy.lowPaperThresholdPercent
            store[Keys.policyCloseScoreGap] = policy.closeScoreGap
            store[Keys.policyStaleAfter] = policy.staleAfterSeconds
            store[Keys.weightQueue] = policy.weights.queue
            store[Keys.weightResources] = policy.weights.resources
            store[Keys.weightFreshness] = policy.weights.freshness
            store[Keys.weightReliability] = policy.weights.reliability
            store[Keys.weightPreference] = policy.weights.preference
        }
    }

    private fun Preferences.toDecisionPolicy(): DecisionPolicy {
        val defaults = DecisionPolicy()
        return DecisionPolicy(
            allowAutoSwitchWhenBusy = this[Keys.policyAllowAutoSwitch]
                ?: defaults.allowAutoSwitchWhenBusy,
            lowSupplyThresholdPercent = this[Keys.policyLowSupply]
                ?: defaults.lowSupplyThresholdPercent,
            lowPaperThresholdPercent = this[Keys.policyLowPaper]
                ?: defaults.lowPaperThresholdPercent,
            closeScoreGap = this[Keys.policyCloseScoreGap] ?: defaults.closeScoreGap,
            staleAfterSeconds = this[Keys.policyStaleAfter] ?: defaults.staleAfterSeconds,
            weights = DecisionWeights(
                queue = this[Keys.weightQueue] ?: defaults.weights.queue,
                resources = this[Keys.weightResources] ?: defaults.weights.resources,
                freshness = this[Keys.weightFreshness] ?: defaults.weights.freshness,
                reliability = this[Keys.weightReliability] ?: defaults.weights.reliability,
                preference = this[Keys.weightPreference] ?: defaults.weights.preference
            )
        )
    }

    suspend fun save(settings: AppSettings) {
        context.dataStore.edit { prefs -> applySettings(prefs, settings) }
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.dataStore.edit { prefs ->
            val newValue = transform(prefs.toSettings())
            applySettings(prefs, newValue)
        }
    }

    private fun applySettings(prefs: androidx.datastore.preferences.core.MutablePreferences, settings: AppSettings) {
        prefs[Keys.darkMode] = settings.darkMode
        prefs[Keys.defaultSubnet] = settings.defaultSubnet
        prefs[Keys.scanStart] = settings.scanStart
        prefs[Keys.scanEnd] = settings.scanEnd
        prefs[Keys.timeoutMs] = settings.timeoutMs
        prefs[Keys.jobRetentionDays] = settings.jobRetentionDays
        prefs[Keys.lanDiscoveryEnabled] = settings.lanDiscoveryEnabled
        prefs[Keys.mdnsEnabled] = settings.mdnsEnabled
        prefs[Keys.wifiDirectEnabled] = settings.wifiDirectEnabled
        prefs[Keys.bluetoothDiscoveryEnabled] = settings.bluetoothDiscoveryEnabled
        prefs[Keys.nfcDiscoveryEnabled] = settings.nfcDiscoveryEnabled
        prefs[Keys.usbDiscoveryEnabled] = settings.usbDiscoveryEnabled
        prefs[Keys.snmpEnabled] = settings.snmpEnabled
        prefs[Keys.snmpCommunity] = settings.snmpCommunity
        prefs[Keys.vendorFallbackEnabled] = settings.vendorFallbackEnabled
        prefs[Keys.advancedWebFingerprint] = settings.advancedWebFingerprint
        prefs[Keys.askBeforePrinting] = settings.askBeforePrinting
        prefs[Keys.useLastSettings] = settings.useLastSettings
        prefs[Keys.saveRecentFiles] = settings.saveRecentFiles
        prefs[Keys.preferredVendorFilter] = settings.preferredVendorFilter
        prefs[Keys.securityLockEnabled] = settings.securityLockEnabled
        prefs[Keys.privacyLogEnabled] = settings.privacyLogEnabled
        prefs[Keys.foregroundFriendlyTasks] = settings.foregroundFriendlyTasks
        prefs[Keys.showDynamicCapabilities] = settings.showDynamicCapabilities
        prefs[Keys.autoRotate] = settings.autoRotate
        prefs[Keys.previewBeforePrint] = settings.previewBeforePrint
        prefs[Keys.printFrameworkEnabled] = settings.printFrameworkEnabled
        prefs[Keys.localWebServiceEnabled] = settings.localWebServiceEnabled
        prefs[Keys.localWebServicePort] = settings.localWebServicePort
        prefs[Keys.localWebServicePairingRequired] = settings.localWebServicePairingRequired
        prefs[Keys.ippAllowSelfSignedTls] = settings.ippAllowSelfSignedTls
        prefs[Keys.ippJobPollingEnabled] = settings.ippJobPollingEnabled
        prefs[Keys.eventNotificationsEnabled] = settings.eventNotificationsEnabled
        prefs[Keys.aiEnabled] = settings.aiEnabled
        prefs[Keys.aiProviderId] = settings.aiProviderId
        prefs[Keys.aiTimeoutMs] = settings.aiTimeoutMs
        prefs[Keys.aiRetryCount] = settings.aiRetryCount
        prefs[Keys.aiAllowRawDocumentContent] = settings.aiAllowRawDocumentContent
        prefs[Keys.pdfPresetName] = settings.pdfPresetName
        prefs[Keys.imagePresetName] = settings.imagePresetName
        prefs[Keys.textPresetName] = settings.textPresetName
        prefs[Keys.recentFilesJson] = settings.recentFilesJson
        prefs[Keys.recentSettingsJson] = settings.recentSettingsJson
        settings.lastPrinterId?.let { prefs[Keys.lastPrinterId] = it } ?: prefs.remove(Keys.lastPrinterId)
        prefs[Keys.lastProtocol] = settings.lastProtocol
        prefs[Keys.lastPaperSource] = settings.lastPaperSource
        prefs[Keys.quickTextTemplate] = settings.quickTextTemplate
        prefs[Keys.costCurrency] = settings.costCurrency
        prefs[Keys.paperCostPerSheet] = settings.paperCostPerSheet
        prefs[Keys.pageCost] = settings.pageCost
        prefs[Keys.colorSurchargePerPage] = settings.colorSurchargePerPage
        prefs[Keys.tonerCostPerPercent] = settings.tonerCostPerPercent
        settings.costEstimationEnabled?.let { prefs[Keys.costEstimationEnabled] = it }
            ?: prefs.remove(Keys.costEstimationEnabled)
        prefs[Keys.paperCostByType] = PaperCostByTypeCodec.encode(settings.paperCostByType)
        settings.lastJobPrinterId?.let { prefs[Keys.lastJobPrinterId] = it } ?: prefs.remove(Keys.lastJobPrinterId)
        settings.lastJobProtocol?.let { prefs[Keys.lastJobProtocol] = it } ?: prefs.remove(Keys.lastJobProtocol)
        settings.lastJobType?.let { prefs[Keys.lastJobType] = it } ?: prefs.remove(Keys.lastJobType)
        settings.lastJobDocumentName?.let { prefs[Keys.lastJobDocumentName] = it } ?: prefs.remove(Keys.lastJobDocumentName)
        settings.lastJobFilePath?.let { prefs[Keys.lastJobFilePath] = it } ?: prefs.remove(Keys.lastJobFilePath)
    }

    private fun Preferences.toSettings(): AppSettings {
        return AppSettings(
            darkMode = this[Keys.darkMode] ?: false,
            // Blank, not "192.168.1": an unset subnet is derived from the live network by the engine.
            defaultSubnet = this[Keys.defaultSubnet] ?: "",
            scanStart = repairedScanStart(this[Keys.scanStart]),
            scanEnd = repairedScanEnd(this[Keys.scanEnd]),
            timeoutMs = this[Keys.timeoutMs] ?: 350,
            // A stored value that is not an allowed choice reads as "keep everything", never as a prune.
            jobRetentionDays = JobRetentionRules.repaired(this[Keys.jobRetentionDays]),
            lanDiscoveryEnabled = this[Keys.lanDiscoveryEnabled] ?: true,
            mdnsEnabled = this[Keys.mdnsEnabled] ?: true,
            // Rescue fix: read-path fallbacks were false while Models.kt said
            // true — DataStore-absent keys silently disabled every optional
            // discovery channel. They must match the Models.kt defaults.
            wifiDirectEnabled = this[Keys.wifiDirectEnabled] ?: true,
            bluetoothDiscoveryEnabled = this[Keys.bluetoothDiscoveryEnabled] ?: true,
            nfcDiscoveryEnabled = this[Keys.nfcDiscoveryEnabled] ?: true,
            usbDiscoveryEnabled = this[Keys.usbDiscoveryEnabled] ?: true,
            snmpEnabled = this[Keys.snmpEnabled] ?: true,
            snmpCommunity = this[Keys.snmpCommunity] ?: "public",
            vendorFallbackEnabled = this[Keys.vendorFallbackEnabled] ?: true,
            advancedWebFingerprint = this[Keys.advancedWebFingerprint] ?: true,
            askBeforePrinting = this[Keys.askBeforePrinting] ?: false,
            useLastSettings = this[Keys.useLastSettings] ?: true,
            saveRecentFiles = this[Keys.saveRecentFiles] ?: true,
            preferredVendorFilter = this[Keys.preferredVendorFilter] ?: "الكل",
            securityLockEnabled = this[Keys.securityLockEnabled] ?: false,
            privacyLogEnabled = this[Keys.privacyLogEnabled] ?: true,
            foregroundFriendlyTasks = this[Keys.foregroundFriendlyTasks] ?: true,
            showDynamicCapabilities = this[Keys.showDynamicCapabilities] ?: true,
            autoRotate = this[Keys.autoRotate] ?: true,
            previewBeforePrint = this[Keys.previewBeforePrint] ?: true,
            printFrameworkEnabled = this[Keys.printFrameworkEnabled] ?: false,
            localWebServiceEnabled = this[Keys.localWebServiceEnabled] ?: false,
            localWebServicePort = this[Keys.localWebServicePort] ?: 18737,
            localWebServicePairingRequired = this[Keys.localWebServicePairingRequired] ?: true,
            ippAllowSelfSignedTls = this[Keys.ippAllowSelfSignedTls] ?: false,
            ippJobPollingEnabled = this[Keys.ippJobPollingEnabled] ?: true,
            eventNotificationsEnabled = this[Keys.eventNotificationsEnabled] ?: true,
            aiEnabled = this[Keys.aiEnabled] ?: false,
            aiProviderId = this[Keys.aiProviderId] ?: "",
            aiTimeoutMs = this[Keys.aiTimeoutMs] ?: 7000,
            aiRetryCount = this[Keys.aiRetryCount] ?: 1,
            aiAllowRawDocumentContent = this[Keys.aiAllowRawDocumentContent] ?: false,
            pdfPresetName = this[Keys.pdfPresetName] ?: "مسودة مكتبية",
            imagePresetName = this[Keys.imagePresetName] ?: "صورة",
            textPresetName = this[Keys.textPresetName] ?: "أبيض وأسود",
            recentFilesJson = this[Keys.recentFilesJson] ?: "[]",
            recentSettingsJson = this[Keys.recentSettingsJson] ?: "[]",
            lastPrinterId = this[Keys.lastPrinterId],
            lastProtocol = this[Keys.lastProtocol] ?: "AUTO",
            lastPaperSource = this[Keys.lastPaperSource] ?: "AUTO",
            quickTextTemplate = this[Keys.quickTextTemplate] ?: "اختبار طباعة من TolbaPrint",
            costCurrency = this[Keys.costCurrency] ?: "",
            paperCostPerSheet = this[Keys.paperCostPerSheet] ?: 0.0,
            pageCost = this[Keys.pageCost] ?: 0.0,
            colorSurchargePerPage = this[Keys.colorSurchargePerPage] ?: 0.0,
            tonerCostPerPercent = this[Keys.tonerCostPerPercent] ?: 0.0,
            costEstimationEnabled = this[Keys.costEstimationEnabled],
            paperCostByType = PaperCostByTypeCodec.decode(this[Keys.paperCostByType]),
            lastJobPrinterId = this[Keys.lastJobPrinterId],
            lastJobProtocol = this[Keys.lastJobProtocol],
            lastJobType = this[Keys.lastJobType],
            lastJobDocumentName = this[Keys.lastJobDocumentName],
            lastJobFilePath = this[Keys.lastJobFilePath]
        )
    }
}

/**
 * 42.4: stored ranges predate the engine's bound. The old model default was 255 (the broadcast
 * address) and a typed range could store 0, both of which the engine now refuses with
 * HOST_OUT_OF_RANGE. Repair the value when it is read: this is not Kotlin choosing the bound -
 * the bound is the engine's - it is fixing stored data that predates it.
 */
internal fun repairedScanEnd(stored: Int?): Int = (stored ?: 254).coerceIn(1, 254)

internal fun repairedScanStart(stored: Int?): Int = (stored ?: 1).coerceIn(1, 254)

/**
 * 18.1: the stored shape of the per-type price map.
 *
 * One `type=price` line per entry, in the order the user entered them. A line that does not parse is skipped
 * rather than failing the whole read: a settings file that a newer version wrote must not make an older one
 * unreadable, and a hand-edited backup should lose only the line that was wrong. A type containing '=' or a
 * newline cannot be stored without ambiguity, so such a key is dropped on write instead of being mangled.
 */
object PaperCostByTypeCodec {
    fun encode(map: Map<String, Double>): String = map.entries
        .filter { it.key.isNotBlank() && !it.key.contains('=') && !it.key.contains('\n') && it.value.isFinite() && it.value >= 0.0 }
        .joinToString("\n") { "${it.key.trim()}=${it.value}" }

    fun decode(raw: String?): Map<String, Double> {
        if (raw.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, Double>()
        for (line in raw.split('\n')) {
            val at = line.lastIndexOf('=')
            if (at <= 0) continue
            val key = line.substring(0, at).trim()
            val value = line.substring(at + 1).trim().toDoubleOrNull() ?: continue
            if (key.isEmpty() || !value.isFinite() || value < 0.0) continue
            out[key] = value
        }
        return out
    }
}
