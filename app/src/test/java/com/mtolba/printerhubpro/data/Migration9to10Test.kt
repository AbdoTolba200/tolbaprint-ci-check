package com.mtolba.printerhubpro.data

import androidx.room.migration.bundle.SchemaBundle
import androidx.room.util.TableInfo
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream

/**
 * 9 -> 10 adds only `queued_print_jobs`. Test 1 runs the real migration SQL against a database that
 * already holds data in a stand-in table and checks the table, index, round trip and idempotency.
 * Test 2 compares the migrated table with Room's own exported schema.
 *
 * It compares against 12.json, not 10.json: Room exports only the version a build compiles, no commit
 * at version 10 exists in this history, and 10.json therefore can never be produced. 10 -> 11 adds
 * only `print_decisions` and 11 -> 12 alters only `printers`, so `queued_print_jobs` is the same table
 * in 12.json as it was at 10, and 12.json is the nearest committed export that still holds it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration9to10Test {

    private fun openMigrated(name: String): SupportSQLiteDatabase {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(10) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    // Stand-in for existing v9 data that must survive.
                    db.execSQL("CREATE TABLE `printers` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, PRIMARY KEY(`id`))")
                    db.execSQL("INSERT INTO `printers` VALUES ('p1','Office')")
                    AppDatabase.MIGRATION_9_10.migrate(db)
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()
        return FrameworkSQLiteOpenHelperFactory().create(configuration).writableDatabase
    }

    private fun count(db: SupportSQLiteDatabase, type: String, name: String): Int =
        db.query("SELECT COUNT(*) FROM sqlite_master WHERE type = ? AND name = ?", arrayOf(type, name)).use {
            it.moveToFirst(); it.getInt(0)
        }

    @Test fun migrationCreatesTableAndIndexKeepsDataAndIsIdempotent() {
        val db = openMigrated("mig-9-10-a.db")
        try {
            assertEquals(1, count(db, "table", "queued_print_jobs"))
            assertEquals(1, count(db, "index", "index_queued_print_jobs_printerId"))
            db.query("SELECT name FROM printers WHERE id='p1'").use {
                assertTrue(it.moveToFirst()); assertEquals("Office", it.getString(0))
            }
            db.execSQL("INSERT INTO queued_print_jobs VALUES ('j1','k','p1','TEXT',5,'WAITING')")
            AppDatabase.MIGRATION_9_10.migrate(db) // second run must not fail or drop rows
            db.query("SELECT COUNT(*) FROM queued_print_jobs").use { it.moveToFirst(); assertEquals(1, it.getInt(0)) }
        } finally { db.close() }
    }

    @Test fun migratedTableMatchesRoomsExportedSchema() {
        val rel = "schemas/com.mtolba.printerhubpro.data.AppDatabase/12.json"
        val start = File(System.getProperty("user.dir")).absoluteFile
        var dir: File? = start
        var file: File? = null
        repeat(6) { val c = File(dir, rel); if (file == null && c.isFile) file = c; dir = dir?.parentFile }
        val schema = requireNotNull(file) { "12.json not found under $start" }
        val bundle = FileInputStream(schema).use { SchemaBundle.deserialize(it) }
        val entity = bundle.database.entities.first { it.tableName == "queued_print_jobs" }
        val pk = entity.primaryKey.columnNames
        val expected = TableInfo(
            entity.tableName,
            entity.fields.associate { f ->
                f.columnName to TableInfo.Column(
                    f.columnName, f.affinity, f.isNonNull,
                    pk.indexOfFirst { it.equals(f.columnName, true) }.takeIf { it >= 0 }?.plus(1) ?: 0,
                    f.defaultValue, TableInfo.CREATED_FROM_ENTITY
                )
            },
            emptySet(),
            entity.indices.map { TableInfo.Index(it.name, it.isUnique, it.columnNames!!, it.orders!!) }.toSet()
        )
        val db = openMigrated("mig-9-10-b.db")
        try {
            assertEquals(expected, TableInfo.read(db, "queued_print_jobs"))
        } finally { db.close() }
    }
}
