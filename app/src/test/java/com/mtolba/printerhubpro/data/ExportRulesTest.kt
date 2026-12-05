package com.mtolba.printerhubpro.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportRulesTest {
    @Test
    fun theRedactionMarkerIsNotASecret() {
        assertFalse(ExportRules.looksSecret("secretsRedacted"))
        assertEquals(emptyList<String>(), ExportRules.leakedKeys(mapOf("secretsRedacted" to true)))
    }

    @Test
    fun knownAndLookalikeSecretKeysAreRecognised() {
        listOf("snmpCommunity", "snmpV3AuthPass", "printerPin", "authPassword", "apiKey", "accessToken", "ippCredential")
            .forEach { assertTrue(it, ExportRules.looksSecret(it)) }
        listOf("darkMode", "timeoutMs", "jobRetentionDays", "localWebServicePort", "name")
            .forEach { assertFalse(it, ExportRules.looksSecret(it)) }
    }

    @Test
    fun aBlankRedactedPlaceholderIsAllowed() {
        assertEquals(emptyList<String>(), ExportRules.leakedKeys(mapOf("printers" to listOf(mapOf("name" to "A", "authPassword" to "")))))
        assertEquals(emptyList<String>(), ExportRules.leakedKeys(mapOf("authPassword" to null)))
    }

    @Test
    fun aRealValueUnderASecretKeyRefusesAtAnyDepthAndNamesOnlyTheKey() {
        val leaked = ExportRules.leakedKeys(mapOf("profiles" to listOf(mapOf("name" to "A", "authPassword" to "hunter2"))))
        assertEquals(listOf("authPassword"), leaked)
        assertFalse(ExportRefusedException(leaked).message!!.contains("hunter2"))
    }

    @Test
    fun aCleanExportPasses() {
        assertEquals(emptyList<String>(), ExportRules.leakedKeys(mapOf("settings" to mapOf("darkMode" to true, "scanStart" to 1))))
    }

    @Test
    fun onlyTheKnownVersionIsAccepted() {
        assertEquals(ExportRules.VersionCheck.Ok, ExportRules.checkVersion(1, legacyAllowed = false))
        assertEquals(ExportRules.VersionCheck.Refused("2"), ExportRules.checkVersion(2, legacyAllowed = true))
        assertEquals(ExportRules.VersionCheck.Refused("1"), ExportRules.checkVersion("1", legacyAllowed = true))
        assertEquals(ExportRules.VersionCheck.Refused("0"), ExportRules.checkVersion(0, legacyAllowed = true))
    }

    @Test
    fun unversionedIsLegacyOnlyWhereAllowed() {
        assertEquals(ExportRules.VersionCheck.LegacyUnversioned, ExportRules.checkVersion(null, legacyAllowed = true))
        assertEquals(ExportRules.VersionCheck.Refused("missing"), ExportRules.checkVersion(null, legacyAllowed = false))
    }

    @Test
    fun importingSettingsKeepsTheStoredSecrets() {
        val current = com.mtolba.printerhubpro.model.AppSettings(snmpCommunity = "stored-c", snmpV3AuthPass = "stored-p", darkMode = false)
        val fromFile = com.mtolba.printerhubpro.model.AppSettings(snmpCommunity = "public", snmpV3AuthPass = "", darkMode = true)
        val out = SettingsImport.keepStoredSecrets(fromFile, current)
        assertEquals("stored-c", out.snmpCommunity)
        assertEquals("stored-p", out.snmpV3AuthPass)
        assertTrue(out.darkMode)
    }

    @Test
    fun theRefusalNamesTheVersionAndNothingElse() {
        assertTrue(ImportRefusedException("7").message!!.contains("7"))
    }
}
