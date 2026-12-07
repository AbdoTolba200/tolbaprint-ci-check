package com.mtolba.printerhubpro.security

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * Row 20.3: the export produces a file the app can restore.
 *
 * The existing tests around this row prove the halves separately: ExportRedactionTest proves an export carries no
 * credential and that restore accepts a HAND-WRITTEN backup, and ExportRulesTest proves the version gate on plain
 * maps. None of them feeds an export back into restore, so nothing today would fail if exportBackup stopped writing
 * a field that toPrinter()/toJob() needs, or wrote a key under a name restore does not read. That is the gap these
 * two tests close: export -> restore -> read the row back through the repository's own API.
 *
 * What this does NOT cover:
 *  - No activity, picker or file I/O: it calls the repository directly, so it proves nothing about the Android
 *    import/export UI or the SAF document the user picks.
 *  - It does not prove a backup made on ANOTHER device restores: the same cipher writes and reads here, so the
 *    "enc:v1: from elsewhere decrypts to empty" degradation stays untested.
 *  - It restores into the same database it exported from, so it proves the file is accepted and reproduces the
 *    rows; it does not prove a restore into an empty database leaves nothing else behind.
 *  - It does not check that the restored printer is a usable endpoint; no probe is run, and endpoint fields are
 *    deliberately not asserted because savePrinter() merges them from the stored row.
 *  - Job fields are asserted only for the four the file is responsible for; the job's own history rows
 *    (job_events) are not exported at all and are not checked here.
 *
 * Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green), which was its first compile.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
// NATIVE SQLite mode for the same reason ExportRedactionTest uses it: the repository drives Room from several
// threads at once, which the legacy shadow's per-thread connection tracking cannot follow.
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class Row20_3BackupRoundTripTest {

    @get:Rule
    val engineRequired = com.mtolba.printerhubpro.testing.EngineRequiredRule()

    private lateinit var repo: PrinterRepository
    private val writerCipher = SoftwareAesGcmCipher()
    private val secret = "round-trip-secret-123"

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        repo = PrinterRepository(context, CredentialVault.forCipher(writerCipher))
    }

    /** Saves a printer that carries a credential and returns the row as the repository stored it. */
    private suspend fun savePrinterWithCredential(id: String, ip: String): PrinterDevice {
        repo.savePrinter(
            PrinterDevice(
                id = id,
                name = "Round trip $ip",
                ip = ip,
                authRequired = true,
                authUser = "admin",
                authPassword = secret
            )
        )
        return repo.listPrinters().first { it.ip == ip }
    }

    /**
     * A finished job on that printer. recordCancelledHold is the repository's own writer, so the row this test
     * exports is a row the app can actually produce, not a hand-built PrintJob.
     */
    private suspend fun finishedJob(printerId: String, ip: String) = repo.recordCancelledHold(
        printerName = "Round trip $ip",
        printerIp = ip,
        documentName = "round-trip.pdf",
        protocolUsed = "IPP",
        printerId = printerId
    )

    @Test
    fun anExportedBackupRestoresThePrinterItExported() = runBlocking {
        val saved = savePrinterWithCredential("row20-3-printer-a", "192.168.88.40")
        val job = finishedJob(saved.id, saved.ip)

        val json = repo.exportBackup(listOf(saved), listOf(job), repo.settings.first())
        val (printers, jobs) = repo.restoreBackup(json)

        assertEquals("one printer in the file must restore as one printer", 1, printers)
        assertEquals("one job in the file must restore as one job", 1, jobs)

        val atThatAddress = repo.listPrinters().filter { it.ip == saved.ip }
        assertEquals(
            "a restore must update the printer the file came from, not add a second row at the same address",
            1,
            atThatAddress.size
        )
        val restored = atThatAddress.single()
        assertEquals("the printer's id must travel, or the restored row is a new printer", saved.id, restored.id)
        assertEquals("the name must travel", saved.name, restored.name)
        assertEquals("authUser is not a secret and must travel", saved.authUser, restored.authUser)
        assertTrue("the printer still says it needs credentials", restored.authRequired)

        assertEquals(
            "the credential field must come back blank: the file carries the redaction placeholder and nothing else",
            "",
            restored.authPassword
        )
        assertFalse("the exported file must not contain the plaintext secret", json.contains(secret))
        assertFalse("the exported file must not contain the on-device ciphertext either", json.contains("enc:v1:"))
    }

    @Test
    fun anExportedBackupRestoresTheJobAndTheSettingsItExported() = runBlocking {
        val saved = savePrinterWithCredential("row20-3-printer-b", "192.168.88.41")
        val job = finishedJob(saved.id, saved.ip)

        val before = repo.settings.first()
        val darkModeInTheFile = !before.darkMode
        val settingsToExport = before.copy(darkMode = darkModeInTheFile)

        val json = repo.exportBackup(listOf(saved), listOf(job), settingsToExport)
        repo.restoreBackup(json)

        val restoredJob = repo.jobs.first().first { it.id == job.id }
        assertEquals("the job's id must travel, or a restored job is a different job", job.id, restoredJob.id)
        assertEquals("the document name must travel", job.documentName, restoredJob.documentName)
        assertEquals("the address the job was sent to must travel", job.printerIp, restoredJob.printerIp)
        assertEquals("the protocol must travel", job.protocolUsed, restoredJob.protocolUsed)
        assertEquals("the job's status must travel", job.status, restoredJob.status)

        assertEquals(
            "the settings section of the backup must be read back, not skipped",
            darkModeInTheFile,
            repo.settings.first().darkMode
        )
    }
}
