package com.mtolba.printerhubpro.faults.text

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.brain.ui.BrainUiBridge
import com.mtolba.printerhubpro.brain.ui.BrainUiPort
import com.mtolba.printerhubpro.brain.ui.FaultView
import com.mtolba.printerhubpro.brain.ui.SavedListView
import com.mtolba.printerhubpro.brain.ui.SuggestionView
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.repo.PrinterRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.util.UUID

/**
 * The whole path, from the call the Flutter fault line already makes to the row in `fault_events`:
 * `BrainUiBridge.handle("explainFault", …)` → the installed [FaultDbAnswers] → the shipped vendor
 * database → the reply the screen reads → the recorded reading.
 *
 * This is the test that fails if the caller is not installed, if the asset is not in the APK, if the
 * lookup stops resolving, or if nothing is written. It uses the real shipped database
 * (`assets/faults/error_codes_v1.json`, 145 records) rather than a fixture, because the point is that
 * the asset the app ships answers for the model the device reported.
 *
 * The printer below is a Brother MFC-L2710DW reporting `Jam Tray`. In the shipped database that is
 * record 1: `brother | brother-mfc-l2710dw | display_message | Jam Tray`, two steps, action `guide_fix`.
 *
 * What this test deliberately does not do: it does not drive the brain's own answer, does not touch
 * stage 3, and does not exercise the web path. Those are other tests and other stages.
 *
 * Robolectric and NATIVE SQLite mode follow `PrinterRepositoryOpsTest`, which already builds a real
 * [PrinterRepository] and a real Room database under Robolectric. The test database is file backed and
 * survives between methods, so this test owns its own printer by a unique id and IP.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class FaultDbEndToEndTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * The brain, answering what it answers today. The words are irrelevant to this test: what matters is
     * that its answer still comes back beside the database's.
     */
    private class FakeBrain(private val view: FaultView) : BrainUiPort {
        var calls = 0
        override suspend fun explainFault(printerId: String): FaultView? {
            calls++
            return view
        }

        override suspend fun suggestSettings(
            printerId: String,
            fileFormat: String?,
            pageCount: Int?,
            kind: String?,
        ): SuggestionView? = null

        override suspend fun listSaved(): SavedListView = SavedListView(emptyList(), 0L)
        override suspend fun deleteSaved(id: String): Boolean = false
        override suspend fun resetSaved(): Boolean = false
    }

    private lateinit var repo: PrinterRepository
    private lateinit var printerId: String
    private val brain = FakeBrain(FaultView("PAPER_JAMMED", listOf("CLEAR_JAM")))

    @Before
    fun setUp() = runBlocking {
        repo = PrinterRepository(context)
        printerId = "p-fault-e2e-" + UUID.randomUUID().toString().take(8)
        repo.upsertPrinterRaw(
            PrinterDevice(
                id = printerId,
                name = "Fault end-to-end",
                ip = uniqueIp(),
                brandHint = "Brother",
                modelHint = "MFC-L2710DW",
                lastStatusDetails = "Jam Tray",
            ),
        )
        BrainUiBridge.port = brain
        BrainUiBridge.faultDb = null
        FaultDbAnswers.install(context, repo)
    }

    @After
    fun tearDown() {
        BrainUiBridge.port = null
        BrainUiBridge.faultDb = null
    }

    private fun uniqueIp(): String {
        val tail = UUID.randomUUID().toString().replace("-", "").take(4)
        return "10.99." + tail.substring(0, 2).toInt(16) + "." + tail.substring(2, 4).toInt(16)
    }

    @Test
    fun aFaultOnTheScreenReachesTheShippedTableAndIsRecorded() = runBlocking {
        // 1. The asset is in the app and the caller installed. Without this the rest of the test would
        //    pass vacuously: an uninstalled caller answers exactly as it does today and writes nothing.
        assertNotNull(
            "FaultDbAnswers.install found no records. Either assets/faults/error_codes_v1.json is not in " +
                "the APK, or unit tests do not see assets " +
                "(android.testOptions.unitTests.includeAndroidResources = true).",
            BrainUiBridge.faultDb,
        )

        // 2. The call the Flutter fault line makes.
        val reply = BrainUiBridge.handle(
            BrainUiBridge.METHOD_EXPLAIN_FAULT,
            mapOf("printerId" to printerId),
        )

        // 3. The brain still answered, unchanged.
        assertEquals(true, reply["ok"])
        assertEquals("PAPER_JAMMED", reply["faultKey"])
        assertEquals(listOf("CLEAR_JAM"), reply["actionKeys"])
        assertEquals(1, brain.calls)

        // 4. And the vendor table's own answer rides beside it, named to the record.
        assertEquals("brother|brother-mfc-l2710dw|display_message|Jam Tray", reply["dbRecordRef"])
        assertEquals("brother", reply["dbVendor"])
        assertEquals("brother-mfc-l2710dw", reply["dbFamily"])
        assertEquals("Jam Tray", reply["dbKey"])
        assertEquals("The paper is jammed in the indicated paper tray.", reply["dbMeaningEn"])
        assertEquals(
            "Pull the paper tray out completely and remove all jammed paper.\n" +
                "Put the paper tray firmly back in the machine.",
            reply["dbStepsEn"],
        )
        assertEquals("guide_fix", reply["dbAppAction"])

        // 5. The reading is recorded, and it says which record answered.
        val rows = AppDatabase.get(context).faultEventDao().historyForPrinter(printerId)
        assertEquals(1, rows.size)
        val row = rows.first()
        assertEquals("db|brother|brother-mfc-l2710dw|display_message|Jam Tray", row.faultKey)
        assertEquals("db_steps", row.stage)
        assertEquals("error_raised", row.alertKind)
        assertEquals("ipp_state_reasons", row.signalSource)
        assertEquals("brother|brother-mfc-l2710dw|display_message|Jam Tray", row.dbRecordRef)
        assertEquals("brother-mfc-l2710dw", row.modelFamily)
        assertEquals("Brother", row.vendor)
        assertEquals("guide_fix", row.appAction)
        assertTrue(row.snapshotJson.contains("Jam Tray"))
        assertTrue(row.snapshotJson.contains("\"resolved\":\"true\""))
    }
}
