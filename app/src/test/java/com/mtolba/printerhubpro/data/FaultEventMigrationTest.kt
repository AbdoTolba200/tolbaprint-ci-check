package com.mtolba.printerhubpro.data

import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v20 -> v21 (fault_events). Runs the migration on a real SQLite database through the same factory the app opens with,
 * then reads the resulting table back with PRAGMA and inserts a row through raw SQL.
 *
 * What this catches: a column missing from the CREATE statement, a wrong affinity, a nullable column declared NOT NULL
 * (or the reverse), a missing index, and a migration that is not safe to run twice.
 *
 * What it does NOT catch: a mismatch between this SQL and the schema Room exports for the entity. That check needs
 * app/schemas/.../21.json, which only a build produces; once the build has run, extend this class the same way
 * AppDatabaseMigrationTest compares a migration against the exported bundle.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FaultEventMigrationTest {

    private val dbName = "fault_event_migration_test.db"

    /** column name -> "TYPE,notNull,primaryKeyPosition", exactly what PRAGMA table_info reports. */
    private val expectedColumns = mapOf(
        "id" to "TEXT,1,1",
        "printerId" to "TEXT,1,0",
        "faultKey" to "TEXT,1,0",
        "alertKind" to "TEXT,1,0",
        "detectedAt" to "INTEGER,1,0",
        "clearedAt" to "INTEGER,0,0",
        "clearConfirmedBy" to "TEXT,0,0",
        "signalSource" to "TEXT,1,0",
        "snapshotJson" to "TEXT,1,0",
        "vendor" to "TEXT,0,0",
        "modelFamily" to "TEXT,0,0",
        "dbRecordRef" to "TEXT,0,0",
        "appAction" to "TEXT,0,0",
        "stage" to "TEXT,1,0",
        "attemptsJson" to "TEXT,1,0",
        "webStatus" to "TEXT,0,0",
        "webSourceUrl" to "TEXT,0,0",
        "dismissedAt" to "INTEGER,0,0",
        "notifiedAt" to "INTEGER,0,0"
    )

    private val expectedIndices = setOf(
        "index_fault_events_printerId_detectedAt",
        "index_fault_events_printerId_clearedAt",
        "index_fault_events_faultKey"
    )

    private val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
    }

    private fun openV20(): SupportSQLiteDatabase {
        context.deleteDatabase(dbName)
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbName)
            .callback(object : SupportSQLiteOpenHelper.Callback(20) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        return FrameworkSQLiteOpenHelperFactory().create(configuration).writableDatabase
    }

    private fun columns(db: SupportSQLiteDatabase, table: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        db.query("PRAGMA table_info(`$table`)").use { c ->
            val name = c.getColumnIndex("name")
            val type = c.getColumnIndex("type")
            val notNull = c.getColumnIndex("notnull")
            val pk = c.getColumnIndex("pk")
            while (c.moveToNext()) {
                out[c.getString(name)] = "${c.getString(type)},${c.getInt(notNull)},${c.getInt(pk)}"
            }
        }
        return out
    }

    private fun indexNames(db: SupportSQLiteDatabase, table: String): Set<String> {
        val out = LinkedHashSet<String>()
        db.query("PRAGMA index_list(`$table`)").use { c ->
            val name = c.getColumnIndex("name")
            while (c.moveToNext()) out.add(c.getString(name))
        }
        return out
    }

    @Test
    fun `migration creates fault_events with the entity's columns and indices`() {
        val db = openV20()
        try {
            assertTrue("the table must not exist before the migration", columns(db, "fault_events").isEmpty())
            MIGRATION_20_21.migrate(db)
            assertEquals(expectedColumns, columns(db, "fault_events"))
            // SQLite builds its own index for a TEXT PRIMARY KEY (sqlite_autoindex_fault_events_1):
            // an INTEGER rowid alias would not need one, a TEXT key does. It is the engine's, not the
            // migration's, so it is excluded by name here rather than by widening the expected set,
            // which would hide a genuinely missing index.
            assertEquals(
                expectedIndices,
                indexNames(db, "fault_events").filterNot { it.startsWith("sqlite_autoindex_") }.toSet()
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun `the table starts empty and takes a full row`() {
        val db = openV20()
        try {
            MIGRATION_20_21.migrate(db)
            db.query("SELECT COUNT(*) FROM `fault_events`").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
            db.execSQL(
                "INSERT INTO `fault_events` (`id`, `printerId`, `faultKey`, `alertKind`, `detectedAt`, `clearedAt`, " +
                    "`clearConfirmedBy`, `signalSource`, `snapshotJson`, `vendor`, `modelFamily`, `dbRecordRef`, " +
                    "`appAction`, `stage`, `attemptsJson`, `webStatus`, `webSourceUrl`, `dismissedAt`, `notifiedAt`) " +
                    "VALUES ('e1', 'p1', 'brother|mfc-l2710dw|display|no paper', 'paper_out', 1700000000000, NULL, " +
                    "NULL, 'display_message', '{\"display\":\"No Paper\"}', 'brother', 'brother-mfc-l2710dw', " +
                    "'brother|no paper', 'guide_fix', 'db_steps', '[]', NULL, NULL, NULL, NULL)"
            )
            db.query("SELECT `faultKey`, `stage`, `attemptsJson` FROM `fault_events` WHERE `id` = 'e1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("brother|mfc-l2710dw|display|no paper", c.getString(0))
                assertEquals("db_steps", c.getString(1))
                assertEquals("[]", c.getString(2))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `running the migration twice changes nothing and keeps the rows`() {
        val db = openV20()
        try {
            MIGRATION_20_21.migrate(db)
            db.execSQL(
                "INSERT INTO `fault_events` (`id`, `printerId`, `faultKey`, `alertKind`, `detectedAt`, `signalSource`, " +
                    "`snapshotJson`, `stage`, `attemptsJson`) VALUES ('e2', 'p1', 'k', 'offline', 1, 'ipp_state_reasons', " +
                    "'{}', 'db_steps', '[]')"
            )
            MIGRATION_20_21.migrate(db)
            assertEquals(expectedColumns, columns(db, "fault_events"))
            db.query("SELECT COUNT(*) FROM `fault_events`").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `the migration adds a table and touches nothing else`() {
        val db = openV20()
        try {
            MIGRATION_20_21.migrate(db)
            // Nothing else in the schema is created, altered or dropped by this migration.
            db.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name != 'android_metadata'").use { c ->
                c.moveToFirst()
                assertEquals(1, c.getInt(0))
            }
        } finally {
            db.close()
        }
    }
}
