package com.mtolba.printerhubpro.data

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterTlsPinEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Spec 42.2 / v14 -> v15. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green).
 * The table MIGRATION_14_15 creates must be the table Room itself creates for PrinterTlsPinEntity, and a pin must
 * survive the REPLACE writes the printers row gets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrinterTlsPinsMigrationTest {

    private fun tableInfo(db: SupportSQLiteDatabase, table: String): List<List<String>> =
        db.query("PRAGMA table_info(`$table`)").use { c ->
            buildList { while (c.moveToNext()) add(listOf(c.getString(1), c.getString(2), c.getInt(3).toString(), c.getString(4) ?: "NULL", c.getInt(5).toString())) }
        }

    @Test fun migrationCreatesExactlyTheTableRoomCreates() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        // A database labelled v14 that holds only a stub printers table: the migration only ADDS a table.
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name("pins-v14.db")
                .callback(object : SupportSQLiteOpenHelper.Callback(14) {
                    override fun onCreate(db: SupportSQLiteDatabase) { db.execSQL("CREATE TABLE printers (id TEXT NOT NULL PRIMARY KEY)"); db.execSQL("INSERT INTO printers VALUES ('keep-me')") }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        val old = helper.writableDatabase
        AppDatabase.MIGRATION_14_15.migrate(old)
        val migrated = tableInfo(old, "printer_tls_pins")
        old.query("SELECT id FROM printers").use { assertTrue(it.moveToFirst()); assertEquals("keep-me", it.getString(0)) }
        old.close()

        val room = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            assertEquals(tableInfo(room.openHelper.writableDatabase, "printer_tls_pins"), migrated)
            assertEquals(listOf("printerId", "hostPort", "fingerprint"), migrated.map { it[0] })
            assertEquals(listOf("1", "2", "0"), migrated.map { it[4] })
        } finally { room.close() }
    }

    @Test fun v15IsRegisteredInTheMigrationChain() {
        assertEquals(listOf(14 to 15), AppDatabase.MIGRATIONS.filter { it.startVersion == 14 }.map { it.startVersion to it.endVersion })
    }

    @Test fun pinSurvivesReplaceWritesOnThePrinterRowAndGoesWithThePrinter() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            runBlocking {
                val printer = PrinterDevice(id = "p1", name = "P", ip = "10.0.0.5")
                room.printerDao().upsert(printer)
                room.tlsPinDao().upsert(PrinterTlsPinEntity("p1", "10.0.0.5:631", "a".repeat(64)))
                // a rescan builds a fresh PrinterDevice and REPLACEs the row
                room.printerDao().upsert(PrinterDevice(id = "p1", name = "P2", ip = "10.0.0.6"))
                room.printerDao().upsertMany(listOf(PrinterDevice(id = "p1", name = "P3", ip = "10.0.0.7")))
                assertEquals(listOf(PrinterTlsPinEntity("p1", "10.0.0.5:631", "a".repeat(64))), room.tlsPinDao().getAll())
                room.tlsPinDao().upsert(PrinterTlsPinEntity("p2", "10.0.0.5:631", "b".repeat(64)))
                assertEquals(1, room.tlsPinDao().deleteForPrinter("p1"))
                assertEquals(listOf("p2"), room.tlsPinDao().getAll().map { it.printerId })
            }
        } finally { room.close() }
    }
}
