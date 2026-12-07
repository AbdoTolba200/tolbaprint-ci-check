package com.mtolba.printerhubpro.data

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProfileEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Rows 2.6 and 50.27, v16 -> v17. Written, compiled and run by CI's Kotlin unit-test job (run 47797868579, green). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PrinterProfileMigrationTest {

    private fun info(db: SupportSQLiteDatabase): List<List<String>> =
        db.query("PRAGMA table_info(`printer_profiles`)").use { c ->
            buildList { while (c.moveToNext()) add(listOf(c.getString(1), c.getString(2), c.getInt(3).toString(), c.getString(4) ?: "NULL", c.getInt(5).toString())) }
        }

    @Test fun migrationCreatesExactlyTheTableRoomCreates() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name("profiles-v16.db")
                .callback(object : SupportSQLiteOpenHelper.Callback(16) {
                    override fun onCreate(db: SupportSQLiteDatabase) { db.execSQL("CREATE TABLE printers (id TEXT NOT NULL PRIMARY KEY, notes TEXT NOT NULL)"); db.execSQL("INSERT INTO printers VALUES ('p1', 'old note')") }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        val old = helper.writableDatabase
        AppDatabase.MIGRATION_16_17.migrate(old)
        val migrated = info(old)
        // nothing is copied in from the printers row
        old.query("SELECT count(*) FROM printer_profiles").use { it.moveToFirst(); assertEquals(0, it.getInt(0)) }
        old.close()
        val room = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            assertEquals(info(room.openHelper.writableDatabase), migrated)
            assertEquals(listOf("printerId", "placePhotoPath", "note", "roomOrRole", "modelImagePath", "updatedAt"), migrated.map { it[0] })
            assertEquals(listOf("1", "0", "0", "0", "0", "1"), migrated.map { it[2] })
            // only the key and updatedAt are NOT NULL; the four user-added fields are nullable with no default
            migrated.filter { it[0] in setOf("placePhotoPath", "note", "roomOrRole", "modelImagePath") }
                .forEach { assertEquals("0", it[2]); assertEquals("NULL", it[3]) }
        } finally { room.close() }
    }

    @Test fun v17IsInTheChain() {
        assertEquals(16 to 17, AppDatabase.MIGRATIONS.single { it.startVersion == 16 }.let { it.startVersion to it.endVersion })
    }

    @Test fun profileSurvivesReplaceOnPrinterRowAndNullStaysNull() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val room = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            runBlocking {
                room.printerDao().upsert(PrinterDevice(id = "p1", name = "P", ip = "10.0.0.5", notes = "legacy note", locationHint = "legacy room"))
                room.printerProfileDao().upsert(PrinterProfileEntity("p1", note = "by the window", roomOrRole = "Floor 2", updatedAt = 7))
                room.printerDao().upsert(PrinterDevice(id = "p1", name = "P2", ip = "10.0.0.6"))
                val got = room.printerProfileDao().get("p1")
                assertEquals("by the window", got?.note)
                assertEquals("Floor 2", got?.roomOrRole)
                assertNull(got?.placePhotoPath)
                assertNull(got?.modelImagePath)
                assertNull(room.printerProfileDao().get("never-added"))
                assertEquals(1, room.printerProfileDao().deleteForPrinter("p1"))
            }
        } finally { room.close() }
    }
}
