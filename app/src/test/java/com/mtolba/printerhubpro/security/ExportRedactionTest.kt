package com.mtolba.printerhubpro.security

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * S-2 (spec §22) tests: exported/backup JSON must not carry printer credentials
 * by default, restore must accept BOTH legacy (plaintext) and redacted backups,
 * and the S-1 write boundary must have encrypted the credential at rest.
 *
 * Runs against a real PrinterRepository on Robolectric (real Room database) with
 * the pure-JVM [SoftwareAesGcmCipher] injected as the vault cipher, since
 * AndroidKeyStore does not exist on the JVM.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
// NATIVE SQLite mode: the repository drives Room from several threads at once
// (async init jobs + the test's own suspend calls); the legacy shadow's
// per-thread connection tracking cannot handle that concurrency.
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ExportRedactionTest {


    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()
    private lateinit var repo: PrinterRepository
    private val secret = "super-secret-pass-123"

    /** Shared software key: one cipher writes (via the repo), one vault reads back. */
    private val writerCipher = SoftwareAesGcmCipher()
    private val readerVault = CredentialVault.forCipher(SoftwareAesGcmCipher(writerCipher.softwareKey))

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        repo = PrinterRepository(
            context,
            CredentialVault.forCipher(writerCipher)
        )
    }

    private fun saveSecretPrinter(ip: String): PrinterDevice = runBlocking {
        val printer = PrinterDevice(
            name = "Test Printer $ip",
            ip = ip,
            authRequired = true,
            authUser = "admin",
            authPassword = secret
        )
        repo.savePrinter(printer)
        repo.listPrinters().first { it.ip == ip }
    }

    /**
     * The file-backed test database persists across test methods, so exported
     * arrays can contain rows from other methods (encrypted with another key).
     * Select THIS test's row by IP.
     */
    private fun exportedPrinterByIp(json: String, ip: String): JSONObject {
        val array = JSONObject(json).getJSONArray("printers")
        for (i in 0 until array.length()) {
            val entry = array.getJSONObject(i)
            if (entry.optString("ip") == ip) return entry
        }
        error("exported backup does not contain a printer with ip=$ip")
    }

    // ---- S-1 write boundary (observed through the repo's own read API) ----

    @Test
    fun savedCredentialIsEncryptedAtRestNotPlaintext() = runBlocking {
        val saved = saveSecretPrinter("192.168.77.10")
        assertTrue(
            "authPassword must be stored in the vault format after save",
            saved.authPassword.startsWith("enc:v1:")
        )
        assertNotEquals("stored value must not be the plaintext", secret, saved.authPassword)
    }

    // ---- S-2 default redaction ----

    @Test
    fun exportBackupRedactsCredentialsByDefaultAndMarksSecretsRedacted() = runBlocking {
        saveSecretPrinter("192.168.77.11")
        val json = repo.exportBackup(repo.printers.first(), repo.jobs.first(), repo.settings.first())

        assertFalse("default backup must not contain the plaintext secret", json.contains(secret))
        assertFalse(
            "default backup must not contain the on-device ciphertext either",
            json.contains("enc:v1:")
        )
        val root = JSONObject(json)
        assertTrue("backup must carry the honest redaction marker", root.getBoolean("secretsRedacted"))
        val exported = exportedPrinterByIp(json, "192.168.77.11")
        assertEquals("redacted export keeps the field but empties it", "", exported.getString("authPassword"))
        assertEquals("authUser is not a secret and is preserved", "admin", exported.getString("authUser"))
    }

    @Test
    fun exportBackupWithSecretsOptInStillRedactsBecausePlaintextSecretsAreForbidden() = runBlocking {
        saveSecretPrinter("192.168.77.12")
        // includeSecrets is still in the signature for callers that pass it, but the spec
        // forbids exporting passwords or secret keys as plaintext with no opt-in and no
        // exception, so it no longer changes what is written. This case used to assert the
        // opposite; it now pins the rule the implementation follows.
        val json = repo.exportBackup(
            repo.printers.first(),
            repo.jobs.first(),
            repo.settings.first(),
            includeSecrets = true
        )
        assertTrue(
            "an opt-in export still marks secrets redacted",
            JSONObject(json).getBoolean("secretsRedacted")
        )
        val exported = exportedPrinterByIp(json, "192.168.77.12")
        assertFalse(
            "no plaintext secret may be exported, opt-in or not",
            exported.getString("authPassword").contains(secret)
        )
        assertFalse(
            "no ciphertext either",
            exported.getString("authPassword").contains("enc:v1:")
        )
    }

    @Test
    fun exportPrintersJsonIsRedactedByDefaultToo() = runBlocking {
        saveSecretPrinter("192.168.77.13")
        val json = repo.exportPrintersJson(repo.printers.first())
        assertFalse("printers export must not leak the plaintext secret", json.contains(secret))
        assertFalse("printers export must not leak the ciphertext", json.contains("enc:v1:"))
        assertTrue(JSONObject(json).getBoolean("secretsRedacted"))
    }

    // ---- restore paths ----

    @Test
    fun restoreLegacyPlaintextBackupReEncryptsCredential() = runBlocking {
        val legacyJson = """
            {
              "app": "TolbaPrint",
              "printers": [
                {
                  "id": "legacy-printer-1",
                  "name": "Legacy Printer",
                  "ip": "192.168.77.14",
                  "authRequired": true,
                  "authUser": "admin",
                  "authPassword": "$secret"
                }
              ],
              "jobs": []
            }
        """.trimIndent()

        val (printers, jobs) = repo.restoreBackup(legacyJson)
        assertEquals(1, printers)
        assertEquals(0, jobs)

        val restored = repo.listPrinters().first { it.ip == "192.168.77.14" }
        assertTrue(
            "legacy plaintext must be re-encrypted on the restore save",
            restored.authPassword.startsWith("enc:v1:")
        )
        // Vault roundtrip proves the value is still the original credential.
        assertEquals(secret, readerVault.decrypt(restored.authPassword))
    }

    @Test
    fun restoreRedactedBackupKeepsCredentialFieldEmpty() = runBlocking {
        val redactedJson = """
            {
              "app": "TolbaPrint",
              "secretsRedacted": true,
              "printers": [
                {
                  "id": "redacted-printer-1",
                  "name": "Redacted Printer",
                  "ip": "192.168.77.15",
                  "authRequired": true,
                  "authUser": "admin",
                  "authPassword": ""
                }
              ],
              "jobs": []
            }
        """.trimIndent()

        repo.restoreBackup(redactedJson)
        val restored = repo.listPrinters().first { it.ip == "192.168.77.15" }
        assertEquals(
            "redacted import keeps the credential field honestly empty",
            "",
            restored.authPassword
        )
    }

    // ---- other export surfaces ----

    @Test
    fun jobExportsCarryNoCredentialMaterial() = runBlocking {
        saveSecretPrinter("192.168.77.16")
        val csv = repo.exportJobsCsv(repo.jobs.first())
        val html = repo.exportJobsHtmlReport(repo.jobs.first())
        val jobsJson = repo.exportJobsJson(repo.jobs.first())
        listOf(csv, html, jobsJson).forEach { export ->
            assertFalse("job export must not contain the secret", export.contains(secret))
            assertFalse("job export must not contain the ciphertext", export.contains("enc:v1:"))
        }
    }
}
