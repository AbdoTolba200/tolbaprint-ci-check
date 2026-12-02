package com.mtolba.printerhubpro.data

import androidx.room.Room
import com.mtolba.printerhubpro.model.PrintJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * Lookup of a print job by the app job id (traceId). A blank traceId means "none was
 * assigned", so it must never match: many rows carry the blank default. Real in-memory
 * Room, because the rule lives in the SQL.
 */
@RunWith(RobolectricTestRunner::class)
class PrintJobDaoTraceIdTest {

    private lateinit var db: AppDatabase
    private lateinit var dao: PrintJobDao

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.printJobDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun job(id: String, traceId: String, createdAt: Long = 1_000L) = PrintJob(
        id = id,
        printerName = "P",
        printerIp = "192.0.2.1",
        documentName = "d.pdf",
        protocolUsed = "IPP",
        traceId = traceId,
        createdAt = createdAt
    )

    @Test
    fun findsTheJobCarryingThatTraceId() = runBlocking {
        dao.upsert(job("j1", "TEXT-1"))
        dao.upsert(job("j2", "FILE-2"))
        assertEquals("j2", dao.findByTraceId("FILE-2")?.id)
    }

    @Test
    fun anUnknownTraceIdFindsNothing() = runBlocking {
        dao.upsert(job("j1", "TEXT-1"))
        assertNull(dao.findByTraceId("TEXT-9"))
    }

    @Test
    fun aBlankTraceIdNeverMatchesTheRowsThatHaveNone() = runBlocking {
        dao.upsert(job("j1", ""))
        dao.upsert(job("j2", ""))
        assertNull(dao.findByTraceId(""))
    }

    @Test
    fun whenTwoJobsShareATraceIdTheNewestWins() = runBlocking {
        dao.upsert(job("old", "TEXT-1", createdAt = 1_000L))
        dao.upsert(job("new", "TEXT-1", createdAt = 2_000L))
        assertEquals("new", dao.findByTraceId("TEXT-1")?.id)
    }
}
