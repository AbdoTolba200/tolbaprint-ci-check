package com.mtolba.printerhubpro.data

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.mtolba.printerhubpro.model.PrintJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Row 50.4 / v15 -> v16. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). The stored fields are the settings SENT, after the app's
 * own adjustment, never what the printer used.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrintJobSettingsSentTests {

    private fun cols(db: SupportSQLiteDatabase, table: String, names: Set<String>): List<List<String>> =
        db.query("PRAGMA table_info(`$table`)").use { c ->
            buildList { while (c.moveToNext()) if (c.getString(1) in names) add(listOf(c.getString(1), c.getString(2), c.getInt(3).toString(), c.getString(4) ?: "NULL")) }
        }

    private fun job(id: String, printer: String, kind: String, status: String, at: Long, paper: String = "A4", estimate: Boolean = false, source: String = "PRINTER") =
        PrintJob(id = id, printerId = printer, printerName = "P", printerIp = "1.1.1.1", documentName = "d", protocolUsed = "IPP",
            fileType = kind, status = status, completedAt = at, createdAt = at, truthfulEstimate = estimate, statusSource = source,
            paperSize = paper, orientation = "LANDSCAPE", quality = "HIGH", margins = "عادي", paperSource = "TRAY2", mediaType = "Plain")

    @Test fun migrationAddsFourNullableColumnsAndTheIndexExactlyAsRoomDoes() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name("v15-jobs.db")
                .callback(object : SupportSQLiteOpenHelper.Callback(15) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE print_jobs (id TEXT NOT NULL PRIMARY KEY, printerId TEXT, fileType TEXT NOT NULL, completedAt INTEGER NOT NULL)")
                        db.execSQL("INSERT INTO print_jobs VALUES ('old', 'p1', 'pdf', 5)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        val old = helper.writableDatabase
        AppDatabase.MIGRATION_15_16.migrate(old)
        val names = setOf("orientation", "quality", "margins", "paperSource", "mediaType")
        val migrated = cols(old, "print_jobs", names)
        // an existing row keeps meaning "not recorded": every new column reads NULL
        old.query("SELECT orientation, quality, margins, paperSource, mediaType FROM print_jobs WHERE id = 'old'").use {
            it.moveToFirst(); (0..4).forEach { i -> assertEquals(true, it.isNull(i)) }
        }
        old.query("PRAGMA index_info(`index_print_jobs_printerId_fileType_completedAt`)").use {
            val got = buildList { while (it.moveToNext()) add(it.getString(2)) }
            assertEquals(listOf("printerId", "fileType", "completedAt"), got)
        }
        old.close()
        val room = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            assertEquals(cols(room.openHelper.writableDatabase, "print_jobs", names), migrated)
            assertEquals(5, migrated.size)
            migrated.forEach { assertEquals("0", it[2]); assertEquals("NULL", it[3]) }
        } finally { room.close() }
    }

    @Test fun migrationsFrom14AreRegisteredInOrder() {
        // 14->15 TLS pins, 15->16 settings-sent columns, 16->17 printer profiles, 17->18 per-job preset adjustments,
        // 18->19 print_jobs.errorCode, 19->20 printers.firmwareVersion.
        // Contiguous from 14 to the current version, one step per version, in order. The end is
        // read from the database's own version so a new migration extends this test instead of
        // breaking it - hard-coding 20 here is what made it red when fault_events landed.
        val steps = AppDatabase.MIGRATIONS.filter { it.startVersion >= 14 }
            .map { it.startVersion to it.endVersion }
        assertEquals((14 until DATABASE_VERSION).map { it to it + 1 }, steps)
    }

    @Test fun lastConfirmedJobCountsOnlyConfirmedCompletionOfThisKindOnThisPrinter() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            runBlocking {
                val dao = room.printJobDao()
                dao.upsert(job("older-ok", "p1", "pdf", "COMPLETED", 100, paper = "A5"))
                dao.upsert(job("newest-ok", "p1", "pdf", "SUCCESS", 200, paper = "A4"))
                dao.upsert(job("submitted-only", "p1", "pdf", "SUBMITTED", 300))
                dao.upsert(job("unknown", "p1", "pdf", "UNKNOWN", 310))
                dao.upsert(job("inferred", "p1", "pdf", "COMPLETED", 320, estimate = true))
                dao.upsert(job("not-printer", "p1", "pdf", "COMPLETED", 330, source = "PRINTER_INFERENCE"))
                dao.upsert(job("other-kind", "p1", "image", "COMPLETED", 400))
                dao.upsert(job("other-printer", "p2", "pdf", "COMPLETED", 500))
                dao.upsert(job("failed", "p1", "pdf", "FAILED", 600))
                val got = dao.lastConfirmedJobFor("p1", "pdf")
                assertEquals("newest-ok", got?.id)
                assertEquals("A4", got?.paperSize)
                assertEquals(listOf("LANDSCAPE", "HIGH", "عادي", "TRAY2", "Plain"), listOf(got?.orientation, got?.quality, got?.margins, got?.paperSource, got?.mediaType))
                assertNull(dao.lastConfirmedJobFor("p1", "docx"))
                assertNull(dao.lastConfirmedJobFor("p3", "pdf"))
            }
        } finally { room.close() }
    }
}
