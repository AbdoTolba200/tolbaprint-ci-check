package com.mtolba.printerhubpro.data

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.mtolba.printerhubpro.flutter.FlutterUiBridgeMapper
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 27 -> 28: the four keyed-line columns on `print_jobs` - explanationKey/explanationParams and
 * messageKey/messageParams - are additive, and a row written before them reads exactly as it did.
 *
 * The case the row owes is the pre-migration row. It is the only one that can catch the two ways this migration
 * could be wrong and still compile: a column that arrives NULL (a nullable key would read as a key that exists
 * with no value, and the card would have to guess between "no key" and "keyed with nothing"), and a column whose
 * default is not the empty string (every old row would then carry a value nobody wrote).
 *
 * The v27 table below carries the columns this test reads, not the full v27 shape - the full shape is checked by
 * Room itself, which validates the whole schema when the app opens at 28 and refuses to open on a mismatch, and by
 * AppDatabaseMigrationTest's chain test. Hand-writing sixty columns here would be a second copy of the schema that
 * goes stale the next time a column lands, which is worse than a partial one that only claims what it reads.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration27to28Test {

    private val v27PrintJobs =
        "CREATE TABLE print_jobs (" +
            "id TEXT NOT NULL PRIMARY KEY, message TEXT NOT NULL, status TEXT NOT NULL, " +
            "lifecycleState TEXT NOT NULL, printerId TEXT NOT NULL, printerName TEXT NOT NULL, " +
            "documentName TEXT NOT NULL, protocolUsed TEXT NOT NULL, fileType TEXT NOT NULL, " +
            "createdAt INTEGER NOT NULL)"

    private fun openV27(name: String, before: (SupportSQLiteDatabase) -> Unit = {}): SupportSQLiteDatabase {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(27) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(v27PrintJobs)
                        before(db)
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        return helper.writableDatabase
    }

    @Test
    fun `a row written before the four columns keeps its sentence and reads as no key at all`() {
        val db = openV27("mig-27-28-a.db") { db ->
            db.execSQL(
                "INSERT INTO print_jobs (id, message, status, lifecycleState, printerId, printerName, " +
                    "documentName, protocolUsed, fileType, createdAt) VALUES " +
                    "('old-1', 'أُلغيت المهمة أثناء الإرسال.', 'canceled', 'canceled', 'printer-1', " +
                    "'Office HP', 'letter.pdf', 'RAW', 'pdf', 1765000000000)"
            )
        }
        try {
            AppDatabase.MIGRATION_27_28.migrate(db)

            val columns = mutableMapOf<String, Triple<String, Int, String?>>()
            db.query("PRAGMA table_info(`print_jobs`)").use { c ->
                while (c.moveToNext()) {
                    columns[c.getString(1)] = Triple(c.getString(2), c.getInt(3), c.getString(4))
                }
            }
            listOf("explanationKey", "explanationParams", "messageKey", "messageParams").forEach { name ->
                val column = requireNotNull(columns[name]) { "$name was not added to print_jobs" }
                assertEquals("$name affinity", "TEXT", column.first)
                assertEquals("$name must be NOT NULL, or an old row reads as a key with no value", 1, column.second)
                assertEquals("$name must default to the empty string, not to NULL", "''", column.third)
            }

            db.query(
                "SELECT message, status, explanationKey, explanationParams, messageKey, messageParams " +
                    "FROM print_jobs WHERE id = 'old-1'"
            ).use {
                assertTrue(it.moveToFirst())
                // The sentence the host wrote is untouched: the migration adds columns, it does not rewrite rows.
                assertEquals("أُلغيت المهمة أثناء الإرسال.", it.getString(0))
                assertEquals("canceled", it.getString(1))
                for (index in 2..5) {
                    assertEquals("column $index of a pre-migration row must be empty", "", it.getString(index))
                }
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `a job saved with no keys reads back with no keys, and the mapper hands over the host sentence`() =
        runBlocking {
            val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
            val room = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val sentence = "أُلغيت المهمة أثناء الإرسال."
                room.printJobDao().upsert(
                    PrintJob(
                        id = "job-1",
                        printerId = "printer-1",
                        printerName = "Office HP",
                        printerIp = "10.0.0.5",
                        documentName = "letter.pdf",
                        protocolUsed = PrinterProtocol.RAW.name,
                        status = "canceled",
                        lifecycleState = "canceled",
                        message = sentence
                    )
                )
                // Through the DAO and then through the mapper, because the mapper is what Dart reads: a column that
                // exists and is never mapped is the same as no column.
                val row = requireNotNull(room.printJobDao().getById("job-1"))
                assertEquals("", row.explanationKey)
                assertEquals("", row.explanationParams)
                assertEquals("", row.messageKey)
                assertEquals("", row.messageParams)

                val payload = FlutterUiBridgeMapper.jobFullSummary(row)
                assertEquals(sentence, payload["explanation"])
                assertEquals("", payload["explanationKey"])
                assertEquals("", payload["messageKey"])
                assertEquals("", payload["messageParams"])
            } finally {
                room.close()
            }
        }

    @Test
    fun `the migration is in the array the builder is given`() {
        assertTrue(
            "MIGRATION_27_28 is not in AppDatabase.MIGRATIONS, which is the array AppDatabase.get passes to " +
                "addMigrations",
            AppDatabase.MIGRATIONS.any { it === AppDatabase.MIGRATION_27_28 }
        )
        assertEquals(DATABASE_VERSION, AppDatabase.MIGRATIONS.maxOf { it.endVersion })
    }
}
