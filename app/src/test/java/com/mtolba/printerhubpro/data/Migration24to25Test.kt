package com.mtolba.printerhubpro.data

import androidx.room.Room
import androidx.room.migration.bundle.SchemaBundle
import androidx.room.util.TableInfo
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.runBlocking

/**
 * 24 -> 25 (spec 38.15): `print_decisions.printerId` becomes nullable, and the rows that stored an empty
 * string for "no printer was chosen" become null.
 *
 * Test 1 opens a database that already holds 24-era rows and runs the real migration over them. It is the
 * only test that says the data survived: a DAO test on a fresh 25 schema says what the code writes now, not
 * what the migration did to rows that were already on disk.
 *
 * Test 2 compares the migrated table with Room's exported schema. It reads 22.json, not 24.json or 25.json:
 * this history has no commit at 24 or 25 that produced an export, and the two migrations between 22 and 24
 * add a column to `print_jobs` and one to `printers` and touch nothing here, so `print_decisions` is the same
 * table at 24 as it is in 22.json. The one difference this migration makes - `printerId` no longer NOT NULL -
 * is applied to the expectation explicitly, so the comparison proves every other column and both indexes are
 * exactly what Room created, and that the nullability really changed and nothing else did.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Migration24to25Test {

    /** The v24 table as Room created it: `printerId` NOT NULL, both indexes, nothing nullable but submissionKey. */
    private fun createV24(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `print_decisions` (`id` TEXT NOT NULL, " +
                "`printerId` TEXT NOT NULL, `printerName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                "`submissionKey` TEXT, `needsJson` TEXT NOT NULL, `decisionJson` TEXT NOT NULL, " +
                "`confidence` TEXT NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))"
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_print_decisions_printerId` ON `print_decisions` (`printerId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_print_decisions_createdAt` ON `print_decisions` (`createdAt`)")
    }

    private fun openMigrated(name: String, beforeMigrate: (SupportSQLiteDatabase) -> Unit = {}): SupportSQLiteDatabase {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(name)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(25) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    createV24(db)
                    beforeMigrate(db)
                    AppDatabase.MIGRATION_24_25.migrate(db)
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

    @Test fun migrationKeepsRealIdsTurnsAnEmptyIdIntoNullAndKeepsEveryRow() {
        val db = openMigrated("mig-24-25-a.db") { db ->
            // Rows exactly as v24 wrote them: one decision that chose a printer, and two that chose none,
            // which v24 stored as an empty string because the column could not hold anything else.
            db.execSQL("INSERT INTO print_decisions VALUES ('d1','printer-a','Office',1000,NULL,'{}','{\"chosen\":\"printer-a\"}','HIGH',1)")
            db.execSQL("INSERT INTO print_decisions VALUES ('d2','','No printer',2000,NULL,'{}','{}','LOW',1)")
            db.execSQL("INSERT INTO print_decisions VALUES ('d3','','Also none',3000,'key-7','{}','{}','MEDIUM',1)")
        }
        try {
            db.query("SELECT printerId FROM print_decisions WHERE id = 'd1'").use {
                assertTrue(it.moveToFirst()); assertEquals("printer-a", it.getString(0))
            }
            db.query("SELECT printerId FROM print_decisions WHERE id = 'd2'").use {
                assertTrue(it.moveToFirst()); assertTrue(it.isNull(0)); assertNull(it.getString(0))
            }
            db.query("SELECT printerId FROM print_decisions WHERE id = 'd3'").use {
                assertTrue(it.moveToFirst()); assertTrue(it.isNull(0)); assertNull(it.getString(0))
            }
            // Nothing else moved: the row count is the same, the other columns came through, and the
            // rebuilt table left no scratch table or lost index behind.
            db.query("SELECT COUNT(*) FROM print_decisions").use { it.moveToFirst(); assertEquals(3, it.getInt(0)) }
            db.query("SELECT printerName, createdAt, submissionKey, decisionJson FROM print_decisions WHERE id = 'd1'").use {
                assertTrue(it.moveToFirst())
                assertEquals("Office", it.getString(0))
                assertEquals(1000L, it.getLong(1))
                assertTrue(it.isNull(2))
                assertEquals("{\"chosen\":\"printer-a\"}", it.getString(3))
            }
            db.query("SELECT submissionKey FROM print_decisions WHERE id = 'd3'").use {
                assertTrue(it.moveToFirst()); assertEquals("key-7", it.getString(0))
            }
            assertEquals(0, count(db, "table", "print_decisions_new"))
            assertEquals(1, count(db, "index", "index_print_decisions_printerId"))
            assertEquals(1, count(db, "index", "index_print_decisions_createdAt"))
        } finally { db.close() }
    }

    @Test fun migratedTableIsTheExportedSchemaWithPrinterIdNullable() {
        val bundle = bundleOf(22)
        val entity = bundle.database.entities.first { it.tableName == "print_decisions" }
        val pk = entity.primaryKey.columnNames
        val expected = TableInfo(
            entity.tableName,
            entity.fields.associate { f ->
                f.columnName to TableInfo.Column(
                    f.columnName, f.affinity,
                    // The one change: the column this migration makes nullable.
                    if (f.columnName.equals("printerId", true)) false else f.isNonNull,
                    pk.indexOfFirst { it.equals(f.columnName, true) }.takeIf { it >= 0 }?.plus(1) ?: 0,
                    f.defaultValue, TableInfo.CREATED_FROM_ENTITY
                )
            },
            emptySet(),
            entity.indices.map { TableInfo.Index(it.name, it.isUnique, it.columnNames!!, it.orders!!) }.toSet()
        )
        val db = openMigrated("mig-24-25-b.db")
        try {
            assertEquals(expected, TableInfo.read(db, "print_decisions"))
        } finally { db.close() }
    }

    /**
     * A migration that exists but is not in the array the builder is given opens fine in the two tests above -
     * they call the migration object directly - and throws IllegalStateException on the phone at startup, where
     * there is deliberately no destructive fallback to save it. This checks the wiring, not the migration.
     */
    @Test fun theMigrationIsInTheArrayTheBuilderIsGiven() {
        assertTrue(
            "MIGRATION_24_25 is not in AppDatabase.MIGRATIONS, which is the array AppDatabase.get passes to addMigrations",
            AppDatabase.MIGRATIONS.any { it === AppDatabase.MIGRATION_24_25 }
        )
        val ends = AppDatabase.MIGRATIONS.map { it.endVersion }.toSet()
        val oldest = AppDatabase.MIGRATIONS.minOf { it.startVersion }
        val gaps = (oldest + 1..DATABASE_VERSION).filter { it !in ends }
        assertTrue("no migration step reaches version(s) $gaps, and there is no destructive fallback", gaps.isEmpty())
        assertEquals(DATABASE_VERSION, AppDatabase.MIGRATIONS.maxOf { it.endVersion })
    }

    /**
     * The wiring test end to end: a file that is really at version 24 is opened by Room at 25 through the same
     * array the app passes to addMigrations, and the rows are read back through the DAO. Room validates the
     * whole schema after a migration and refuses to open on a mismatch, so this fails if the migration is
     * missing, misregistered, or produces a table the entities do not describe.
     *
     * The 24 file is built from Room's own exported 22 schema plus the two migrations this history has between
     * 22 and 24, rather than hand-written, so it is the schema Room actually created and not a copy of it.
     */
    @Test fun aDatabaseAt24OpensAt25AndTheDaoReadsTheMigratedRows() = runBlocking {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val name = "mig-24-25-c.db"
        context.deleteDatabase(name)
        val bundle = bundleOf(22)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(24) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    bundle.database.entities.forEach { entity ->
                        // Room's exported createSql keeps the ${TABLE_NAME} placeholder, which Room substitutes
                        // when it builds the statement. Executed as-is it creates a table literally named
                        // ${TABLE_NAME}, and the first index on the real table then fails with
                        // "no such table: main.print_jobs". AppDatabaseMigrationTest:413 carries the same note.
                        db.execSQL(entity.createSql.replace("\${TABLE_NAME}", entity.tableName))
                        entity.indices.forEach { index ->
                            // IndexBundle in this version has no createSql of its own, so the statement is
                            // built from the same fields Room exports. Nothing is taken on trust: the test
                            // below compares the migrated table's indexes with this same 22.json.
                            val columns = index.columnNames!!.joinToString(", ") { "`$it`" }
                            db.execSQL(
                                "CREATE ${if (index.isUnique) "UNIQUE " else ""}INDEX IF NOT EXISTS " +
                                    "`${index.name}` ON `${entity.tableName}` ($columns)"
                            )
                        }
                    }
                    AppDatabase.MIGRATION_22_23.migrate(db)
                    AppDatabase.MIGRATION_23_24.migrate(db)
                    db.execSQL("INSERT INTO print_decisions VALUES ('d1','printer-a','Office',1000,NULL,'{}','{}','HIGH',1)")
                    db.execSQL("INSERT INTO print_decisions VALUES ('d2','','No printer',2000,NULL,'{}','{}','LOW',1)")
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()
        FrameworkSQLiteOpenHelperFactory().create(configuration).writableDatabase.close()

        val db = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(*AppDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val rows = db.printDecisionDao().recent(10)
            assertEquals(2, rows.size)
            assertEquals("printer-a", rows.first { it.id == "d1" }.printerId)
            assertNull(rows.first { it.id == "d2" }.printerId)
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }

    private fun bundleOf(version: Int): SchemaBundle {
        val rel = "schemas/com.mtolba.printerhubpro.data.AppDatabase/$version.json"
        val start = File(System.getProperty("user.dir")).absoluteFile
        var dir: File? = start
        var file: File? = null
        repeat(6) { val c = File(dir, rel); if (file == null && c.isFile) file = c; dir = dir?.parentFile }
        val schema = requireNotNull(file) { "$version.json not found under $start" }
        return FileInputStream(schema).use { SchemaBundle.deserialize(it) }
    }
}
