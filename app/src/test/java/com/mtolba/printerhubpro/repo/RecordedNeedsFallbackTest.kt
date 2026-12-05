package com.mtolba.printerhubpro.repo

import androidx.test.platform.app.InstrumentationRegistry
import com.mtolba.printerhubpro.data.AppDatabase
import com.mtolba.printerhubpro.model.PrintDecisionRecordEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

/**
 * 33.4's decision-record fallback: a queued submission whose journal checkpoint holds no needs still
 * gets them from the newest decision record for that submission key, decoded by readNeeds.
 *
 * Robolectric and the app's own Room database, the fixture PrinterRepositoryOpsTest uses: the fallback
 * is SQL (printDecisionDao.recent) plus the stored JSON shape, and a pure test would pass while either
 * was wrong.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class RecordedNeedsFallbackTest {

    private fun context() = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun insert(id: String, key: String?, createdAt: Long, needsJson: String) {
        AppDatabase.get(context()).printDecisionDao().insert(
            PrintDecisionRecordEntity(
                id = id,
                printerId = "p1",
                printerName = "Printer",
                createdAt = createdAt,
                submissionKey = key,
                needsJson = needsJson,
                decisionJson = "{}",
                confidence = "HIGH"
            )
        )
    }

    @Test
    fun needsComeFromTheNewestDecisionRecordForTheKey() = runBlocking {
        val key = "recorded-needs-${System.nanoTime()}"
        insert("d-old-$key", key, 1_000L, """{"copies":1,"wantsDuplex":false}""")
        insert("d-new-$key", key, 2_000L, """{"copies":3,"wantsDuplex":true,"pages":7}""")
        val got = PrinterRepository(context()).recordedNeedsFor(listOf(key))[key]
        assertTrue("the key must be answered from its decision record", got != null)
        assertEquals(3, got!!.copies)
        assertTrue(got.wantsDuplex)
        assertEquals(7, got.pages)
    }

    @Test
    fun aKeyWithNoRecordAndNoCheckpointIsAbsent() = runBlocking {
        val key = "recorded-needs-none-${System.nanoTime()}"
        assertFalse(PrinterRepository(context()).recordedNeedsFor(listOf(key)).containsKey(key))
    }

    @Test
    fun unusableStoredNeedsAreAbsentNotEmpty() = runBlocking {
        val key = "recorded-needs-unusable-${System.nanoTime()}"
        insert("d-bad-$key", key, 1_000L, """{"pages":4}""")
        assertFalse(PrinterRepository(context()).recordedNeedsFor(listOf(key)).containsKey(key))
    }
}
