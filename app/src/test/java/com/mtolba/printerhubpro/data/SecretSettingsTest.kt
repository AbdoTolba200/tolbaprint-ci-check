package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretSettingsTest {

    @Test
    fun snmpCommunityIsSecret() = assertTrue(SecretSettings.isSecret("snmpCommunity"))

    @Test
    fun ordinarySettingsAreNotSecret() {
        assertFalse(SecretSettings.isSecret("darkMode"))
        assertFalse(SecretSettings.isSecret("defaultSubnet"))
        assertFalse(SecretSettings.isSecret("a60_alert_critical_enabled"))
        assertFalse(SecretSettings.isSecret("decisionWeightQueue"))
    }

    @Test
    fun perPrinterSecretsAreCaughtByPrefix() {
        assertTrue(SecretSettings.isSecret("printerPin:10.0.0.5"))
        assertTrue(SecretSettings.isSecret("printerPassword:10.0.0.5"))
        assertTrue(SecretSettings.isSecret("tlsPin:abc123"))
        assertTrue(SecretSettings.isSecret("ippCredential:queue"))
        assertTrue(SecretSettings.isSecret("secretBackup"))
        assertTrue(SecretSettings.isSecret("credentialBlob"))
    }

    @Test
    fun filterExportDropsOnlySecrets() {
        val payload = mapOf(
            "darkMode" to "true",
            "snmpCommunity" to "public",
            "printerPassword:10.0.0.5" to "hunter2",
            "scanStart" to "1"
        )
        assertEquals(setOf("darkMode", "scanStart"), SecretSettings.filterExport(payload).keys)
    }

    @Test
    fun declaredKeysAllReportAsSecret() =
        assertTrue(SecretSettings.all().all { SecretSettings.isSecret(it) })

    @Test
    fun snmpV3PassphraseIsSecretButNotUsername() {
        assertTrue(SecretSettings.isSecret("snmpV3AuthPass"))
        assertTrue(SecretSettings.isSecret("snmpV3AuthPass:10.0.0.5"))
        assertFalse(SecretSettings.isSecret("snmpV3Username"))
        assertFalse(SecretSettings.isSecret("snmpV3AuthProtocol"))
    }
}
