package com.mtolba.printerhubpro.data

import androidx.datastore.preferences.core.Preferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec 20.3: the export path drops secrets by naming them, so a key that is secret and unnamed
 * leaves the device inside a settings backup. That failure is silent from both sides - a blacklist
 * misses keys nobody added to it, and a whitelist misses keys nobody classified - so the only place
 * it can be caught is before the build.
 *
 * The key list is not copied here. It is read out of `SettingsStore.Keys` at runtime and every key
 * the store declares must be either secret ([SecretSettings.all]) or safe ([safe], each with a
 * one-line reason). A key added tomorrow and classified nowhere fails this test, and so does a stale
 * entry for a key that no longer exists.
 *
 * How it reaches a private object, and why `Keys` is internal rather than private: a reflection-only
 * route was tried first and found nothing, which is the failure mode this whole test exists to
 * prevent, so the object is now `internal` and named in the source instead of by string. Kotlin
 * gives a test compilation visibility of internal members of its own module, so the test says
 * `SettingsStore.Keys` and the compiler proves the object exists. Only the field values still need
 * reflection, because they are `val` properties of a Preferences.Key and there is no other way to
 * read them from outside.
 *
 * What it cannot see, stated rather than assumed: this enumerates the members of `Keys`. A raw key
 * string written into DataStore anywhere else in the codebase - the per-printer PIN, TLS pin and IPP
 * credential keys are exactly that - is not in this list and never will be. Those are covered by
 * [SecretSettings.PREFIXES] at runtime, which is the second layer, and by their own tests. This test
 * closes the "declared here and classified nowhere" hole, not the "written somewhere else" hole.
 *
 * `SecretSettings.filterExport` is not modified by this patch. It is the behaviour under test, and a
 * test that edits the thing it measures proves nothing.
 */
class SettingsStoreExportExhaustivenessTest {

    /** Safe to leave the device in an export, with the reason it is safe. */
    private val safe: Map<String, String> = mapOf(
        "darkMode" to "a UI theme choice",
        "numeralStyle" to "the saved numeral choice, a short style name checked by NumeralStyle.parse before it is stored; no user text",
        "defaultSubnet" to "a subnet the user typed, a configuration value and not a credential",
        "scanStart" to "the start of a port range the scan walks",
        "scanEnd" to "the end of a port range the scan walks",
        "timeoutMs" to "a network timeout in milliseconds",
        "lanDiscoveryEnabled" to "a discovery toggle",
        "mdnsEnabled" to "a discovery toggle",
        "wifiDirectEnabled" to "a discovery toggle",
        "bluetoothDiscoveryEnabled" to "a discovery toggle",
        "nfcDiscoveryEnabled" to "a discovery toggle",
        "usbDiscoveryEnabled" to "a discovery toggle",
        "snmpEnabled" to "turns SNMP on or off; the community string next to it is the secret",
        "vendorFallbackEnabled" to "a protocol fallback toggle",
        "advancedWebFingerprint" to "a fingerprinting toggle",
        "askBeforePrinting" to "a confirmation preference",
        "useLastSettings" to "a convenience preference for reusing the last settings",
        "saveRecentFiles" to "a retention toggle; the file names it controls live in recentFilesJson",
        "preferredVendorFilter" to "a vendor filter string the user chose",
        "securityLockEnabled" to "whether the app lock is on, not the lock material",
        "privacyLogEnabled" to "a logging toggle",
        "foregroundFriendlyTasks" to "a scheduling toggle",
        "showDynamicCapabilities" to "a UI toggle",
        "autoRotate" to "a UI toggle",
        "previewBeforePrint" to "a UI toggle",
        "printFrameworkEnabled" to "a platform integration toggle",
        "localWebServiceEnabled" to "a service toggle",
        "localWebServicePort" to "a port number",
        "localWebServicePairingRequired" to "a pairing requirement toggle; the pairing material is not stored under this key",
        "ippAllowSelfSignedTls" to "a TLS policy toggle; it stores no certificate and no pin",
        "ippJobPollingEnabled" to "a polling toggle",
        "eventNotificationsEnabled" to "the master notification switch",
        "notifPrinterOffline" to "a per-event notification gate",
        "notifPaperOut" to "a per-event notification gate",
        "notifTonerLow" to "a per-event notification gate",
        "notifJobCompleted" to "a per-event notification gate",
        "notifJobAccepted" to "a per-event notification gate",
        "notifJobStarted" to "a per-event notification gate",
        "notifJobFailed" to "a per-event notification gate",
        "a60_alert_critical_enabled" to "a per-event notification gate; the key name is historical and says nothing about what it stores",
        "decisionAllowAutoSwitchWhenBusy" to "a decision policy flag",
        "decisionLowSupplyThresholdPercent" to "a decision threshold in percent",
        "decisionLowPaperThresholdPercent" to "a decision threshold in percent",
        "decisionCloseScoreGap" to "a decision score gap",
        "decisionStaleAfterSeconds" to "how long a decision stays fresh, in seconds",
        "decisionWeightQueue" to "a decision weight",
        "decisionWeightResources" to "a decision weight",
        "decisionWeightFreshness" to "a decision weight",
        "decisionWeightReliability" to "a decision weight",
        "decisionWeightPreference" to "a decision weight",
        "aiEnabled" to "an AI feature toggle",
        "aiProviderId" to "which provider is selected; the API key itself is caught by the apiKey prefix",
        "aiTimeoutMs" to "a request timeout in milliseconds",
        "aiRetryCount" to "a retry count",
        "aiAllowRawDocumentContent" to "a consent toggle for sending document text to the provider",
        "pdfPresetName" to "the name of a saved preset, not its contents",
        "imagePresetName" to "the name of a saved preset, not its contents",
        "textPresetName" to "the name of a saved preset, not its contents",
        "recentFilesJson" to "recent file names and paths as JSON: names, not file contents",
        "recentSettingsJson" to "recent print settings as JSON",
        "lastPrinterId" to "the internal id of the printer used last",
        "lastProtocol" to "the protocol used last",
        "lastPaperSource" to "the paper source used last",
        "quickTextTemplate" to "the user's own quick-text template, which is the sort of thing a settings export is for",
        "costCurrency" to "a currency code",
        "paperCostPerSheet" to "a cost figure the user typed",
        "pageCost" to "a cost figure the user typed",
        "colorSurchargePerPage" to "a cost figure the user typed",
        "tonerCostPerPercent" to "a cost figure the user typed",
        "costEstimationEnabled" to "whether the optional cost estimate is shown, a UI preference with no money behind it",
        "paperCostByType" to "cost figures the user typed per paper type, the same kind of value as paperCostPerSheet",
        "lastJobPrinterId" to "the last job's printer id, kept so the next print can preselect it",
        "lastJobProtocol" to "the last job's protocol",
        "lastJobType" to "the last job's kind",
        "lastJobDocumentName" to "the last job's document name",
        "lastJobFilePath" to "the last job's file path",
        "jobRetentionDays" to "how many days of job history the user keeps",
    )

    @Test
    fun `every key the store declares is either secret or safe, and none is both`() {
        val declared = declaredKeyNames()
        assertTrue(
            "SettingsStore.Keys was reached but declared no keys, so this test is measuring nothing",
            declared.isNotEmpty()
        )
        val secret = SecretSettings.all()
        val unclassified = declared - safe.keys - secret
        assertTrue("keys that would be exported unclassified: $unclassified", unclassified.isEmpty())
        val both = safe.keys intersect secret
        assertTrue("keys classified as both safe and secret: $both", both.isEmpty())
        val stale = safe.keys - declared
        assertTrue("safe names keys the store no longer declares: $stale", stale.isEmpty())
    }

    @Test
    fun `the enumeration finds the keys whose name and field differ`() {
        // A soundness check on the test itself. If the reflection ever stops seeing the object, this
        // fails naming the two keys that prove it is reading stored names rather than field names:
        // notifCriticalError is stored as a60_alert_critical_enabled, and the decision policy keys
        // are stored under their decision... names.
        val declared = declaredKeyNames()
        assertTrue(
            "the enumeration did not find the stored names of the notification and policy keys",
            declared.containsAll(
                setOf("a60_alert_critical_enabled", "decisionAllowAutoSwitchWhenBusy", "darkMode")
            )
        )
    }

    @Test
    fun `every safe entry carries a reason`() {
        val blank = safe.filterValues { it.isBlank() }
        assertTrue("safe entries with no reason: ${blank.keys}", blank.isEmpty())
    }

    @Test
    fun `filterExport keeps every safe key and drops every secret one`() {
        val entries = (safe.keys + SecretSettings.all()).associateWith { "value" }
        val kept = SecretSettings.filterExport(entries)
        assertEquals(safe.keys, kept.keys)
    }

    /**
     * The key names the store actually writes, read from the object itself.
     *
     * Two routes on purpose. The fields are the normal one; a `val` of a Preferences.Key is a private
     * field with a getter, and if a future Kotlin version stops emitting the field the getters still
     * answer. Both are read through the class object the compiler resolved, so no binary name is
     * assumed - the previous revision guessed `SettingsStore$Keys` by string and found nothing.
     */
    private fun declaredKeyNames(): Set<String> {
        val keysClass = SettingsStore.Keys::class.java
        val instanceField = keysClass.getDeclaredField("INSTANCE").apply { isAccessible = true }
        val instance = instanceField.get(null)
        val fromFields = keysClass.declaredFields
            .filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .onEach { it.isAccessible = true }
            .mapNotNull { field ->
                runCatching { (field.get(instance) as? Preferences.Key<*>)?.name }.getOrNull()
            }
        val fromGetters = keysClass.declaredMethods
            .filter { it.parameterCount == 0 && Preferences.Key::class.java.isAssignableFrom(it.returnType) }
            .onEach { it.isAccessible = true }
            .mapNotNull { method ->
                runCatching { (method.invoke(instance) as? Preferences.Key<*>)?.name }.getOrNull()
            }
        return (fromFields + fromGetters).toSet()
    }
}
