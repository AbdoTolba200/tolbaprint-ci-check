package com.mtolba.printerhubpro.data

import androidx.room.Room
import com.mtolba.printerhubpro.model.PrintDecisionRecordEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * 7f9: the SQL that links a submission to a decision, against a real in-memory Room database.
 *
 * These cases cannot be covered by [DecisionStampTest]: the rule that a link is written once and never moved
 * lives in the `IS NULL` guard and in the lookup by key, which are SQL. A pure test would pass while the
 * query was wrong.
 */
@RunWith(RobolectricTestRunner::class)
class PrintDecisionDaoTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: PrintDecisionDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.printDecisionDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun record(
        id: String,
        printerId: String? = "p1",
        submissionKey: String? = null,
        createdAt: Long = 1_000L
    ) = PrintDecisionRecordEntity(
        id = id,
        printerId = printerId,
        printerName = "Printer",
        createdAt = createdAt,
        submissionKey = submissionKey,
        needsJson = "{}",
        decisionJson = "{}",
        confidence = "HIGH"
    )

    @Test
    fun stampingAnOpenRowLinksIt() = runBlocking {
        dao.insert(record("d1"))
        assertEquals(1, dao.stampSubmissionKey("d1", "p1|abc"))
        assertEquals("d1", dao.findBySubmissionKey("p1|abc")?.id)
        assertEquals("the row is updated, not duplicated", 1, dao.count())
    }

    @Test
    fun stampingTheSameKeyAgainChangesNothing() = runBlocking {
        dao.insert(record("d1"))
        assertEquals(1, dao.stampSubmissionKey("d1", "p1|abc"))
        assertEquals("the IS NULL guard refuses the second write", 0, dao.stampSubmissionKey("d1", "p1|abc"))
        assertEquals("d1", dao.findBySubmissionKey("p1|abc")?.id)
        assertEquals(1, dao.count())
        assertEquals("no second row appears", 0, dao.unstampedForPrinter("p1").size)
    }

    @Test
    fun aRowThatAlreadyCarriesADifferentKeyIsNotRestamped() = runBlocking {
        dao.insert(record("d1", submissionKey = "p1|first"))
        assertEquals(0, dao.stampSubmissionKey("d1", "p1|second"))
        assertEquals("p1|first", dao.findBySubmissionKey("p1|first")?.submissionKey)
        assertNull("the second key was never written", dao.findBySubmissionKey("p1|second"))
    }

    @Test
    fun findReturnsNothingForAnUnknownKey() = runBlocking {
        dao.insert(record("d1"))
        assertNull(dao.findBySubmissionKey("p1|nope"))
    }

    @Test
    fun aStampedRowLeavesTheUnstampedList() = runBlocking {
        dao.insert(record("d1", createdAt = 2_000L))
        dao.insert(record("d2", createdAt = 1_000L))
        assertEquals(listOf("d1", "d2"), dao.unstampedForPrinter("p1").map { it.id })
        dao.stampSubmissionKey("d1", "p1|abc")
        assertEquals(listOf("d2"), dao.unstampedForPrinter("p1").map { it.id })
    }

    @Test
    fun aDecisionWithNoPrinterStoresNullRatherThanAnEmptyString() = runBlocking {
        // 38.15: "no printer chosen" is null, not "". An empty string is indistinguishable from a printer
        // with a blank id and never matches a query for a real one.
        dao.insert(record("no-printer", printerId = null))
        val stored = dao.recent(1).first()
        assertNull(stored.printerId)
        // And it is not found by a query for a printer, because it names none.
        assertTrue(dao.forPrinter("p1", 10).isEmpty())
    }

    @Test
    fun aDecisionWithAPrinterKeepsItsId() = runBlocking {
        dao.insert(record("with-printer", printerId = "p9"))
        assertEquals("p9", dao.recent(1).first().printerId)
        assertEquals(listOf("with-printer"), dao.forPrinter("p9", 10).map { it.id })
    }
}
