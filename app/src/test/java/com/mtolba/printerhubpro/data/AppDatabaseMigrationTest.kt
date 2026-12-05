package com.mtolba.printerhubpro.data

import androidx.room.Room
import androidx.room.migration.bundle.EntityBundle
import androidx.room.migration.bundle.SchemaBundle
import androidx.room.util.TableInfo
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.mtolba.printerhubpro.model.JobEventEntity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileInputStream

/**
 * Room migration tests for AppDatabase v8 → v9 (unified printer history), and the whole
 * v8 → current chain opened through Room itself.
 *
 * Path taken (documented honestly): schema export was DISABLED historically
 * (`exportSchema = false`, no `room.schemaLocation` kapt arg), so NO exported
 * 8.json exists anywhere and a real v8 schema bundle cannot be reconstructed
 * without inventing one. What IS available:
 *  - 9.json, exported by Room itself since `exportSchema = true` was enabled
 *    (kapt `room.schemaLocation` → `app/schemas/.../9.json`);
 *  - the documented, code-review-verified invariant of [AppDatabase.MIGRATION_8_9]:
 *    it only ever ADDS the four history tables + indices; the pre-existing
 *    `printers` and `print_jobs` tables are untouched.
 *
 * The v8 fixture below is therefore built with raw SQL containing ONLY the two
 * pre-existing tables, using the `printers`/`print_jobs` CREATE statements copied
 * VERBATIM from Room's own generated `AppDatabase_Impl.createAllTables` (valid
 * under the additive-only invariant above — not hand-invented). The four
 * v9-only tables are intentionally ABSENT so the migration must create them.
 *
 * Why not androidx.room.testing.MigrationTestHelper directly? It loads schema
 * bundles EXCLUSIVELY from APK assets (`context.assets.open("$folder/$version.json")`),
 * and AGP 8.13.2's `packageDebugUnitTestForUnitTest` only packages MAIN-variant
 * assets into the local-test APK — test-sourceSet assets never reach it (verified
 * empirically; `androidx.test` instrumented tests would work, but require an
 * emulator). So Test 1 replicates MigrationTestHelper.validateMigration's exact
 * logic with the same public room APIs — `SchemaBundle.deserialize` (room-migration)
 * + `MigrationTestHelper.Companion.toTableInfo$room_testing_release` (room-testing)
 * compared against `TableInfo.read` (room-runtime) — reading the exported 9.json
 * from `app/schemas/` on disk. Test 2 additionally opens the migrated database
 * through Room itself, which re-validates the whole schema against the
 * compiled-in entities of the current version and proves the HistoryDao wiring works.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppDatabaseMigrationTest {

    private val v8FixtureDdl = listOf(
        // Copied verbatim from app/build/generated/.../AppDatabase_Impl.java
        // (Room's own generated schema for the two pre-existing tables; per the
        // MIGRATION_8_9 contract these are identical in v8 and v9).
        "CREATE TABLE IF NOT EXISTS `printers` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `ip` TEXT NOT NULL, " +
            "`customName` TEXT NOT NULL, `category` TEXT NOT NULL, `tag` TEXT NOT NULL, `notes` TEXT NOT NULL, " +
            "`brandHint` TEXT NOT NULL, `modelHint` TEXT NOT NULL, `connectionType` TEXT NOT NULL, " +
            "`status` TEXT NOT NULL, `deviceKind` TEXT NOT NULL, `serviceSummary` TEXT NOT NULL, " +
            "`rawSupported` INTEGER NOT NULL, `ippSupported` INTEGER NOT NULL, `lpdSupported` INTEGER NOT NULL, " +
            "`webSupported` INTEGER NOT NULL, `snmpSupported` INTEGER NOT NULL, `rawPort` INTEGER NOT NULL, " +
            "`ippPort` INTEGER NOT NULL, `lpdPort` INTEGER NOT NULL, `webPort` INTEGER NOT NULL, " +
            "`webUrl` TEXT NOT NULL, `ippUrl` TEXT NOT NULL, `endpointHost` TEXT NOT NULL, " +
            "`endpointPort` INTEGER NOT NULL, `endpointPath` TEXT NOT NULL, `endpointServiceType` TEXT NOT NULL, " +
            "`endpointProtocolGuess` TEXT NOT NULL, `endpointReachability` TEXT NOT NULL, " +
            "`endpointClassification` TEXT NOT NULL, `endpointReason` TEXT NOT NULL, " +
            "`endpointTxtRecords` TEXT NOT NULL, `reachabilityTruth` TEXT NOT NULL, `onlineTruth` TEXT NOT NULL, " +
            "`consumablesTruth` TEXT NOT NULL, `trayTruth` TEXT NOT NULL, `paperTruth` TEXT NOT NULL, " +
            "`errorTruth` TEXT NOT NULL, `capabilityTruth` TEXT NOT NULL, `diagnosticsJson` TEXT NOT NULL, " +
            "`jobTrackingJson` TEXT NOT NULL, `mdnsName` TEXT NOT NULL, `hostName` TEXT NOT NULL, " +
            "`locationHint` TEXT NOT NULL, `serialHint` TEXT NOT NULL, `macHint` TEXT NOT NULL, " +
            "`webTitle` TEXT NOT NULL, `webServer` TEXT NOT NULL, `presetName` TEXT NOT NULL, " +
            "`capabilitiesJson` TEXT NOT NULL, `supportedPaperSources` TEXT NOT NULL, " +
            "`supportedPaperSizes` TEXT NOT NULL, `supportedQualities` TEXT NOT NULL, " +
            "`supportedColorModes` TEXT NOT NULL, `supportedDuplexModes` TEXT NOT NULL, " +
            "`supportedResolutions` TEXT NOT NULL, `supportedMediaTypes` TEXT NOT NULL, " +
            "`vendorProfile` TEXT NOT NULL, `modelProfileKey` TEXT NOT NULL, `catalogModelName` TEXT NOT NULL, " +
            "`catalogImageUrl` TEXT NOT NULL, `catalogProductUrl` TEXT NOT NULL, `catalogDriverUrl` TEXT NOT NULL, " +
            "`catalogSource` TEXT NOT NULL, `catalogResolvedAt` INTEGER NOT NULL, `deviceImageHint` TEXT NOT NULL, " +
            "`discoveryChannels` TEXT NOT NULL, `connectionAddress` TEXT NOT NULL, " +
            "`compatibilityNotes` TEXT NOT NULL, `smartRecommendation` TEXT NOT NULL, `tonerStatus` TEXT NOT NULL, " +
            "`paperStatus` TEXT NOT NULL, `trayStatusJson` TEXT NOT NULL, `inkLevelsJson` TEXT NOT NULL, " +
            "`isFavorite` INTEGER NOT NULL, `isDefault` INTEGER NOT NULL, `ignored` INTEGER NOT NULL, " +
            "`authRequired` INTEGER NOT NULL, `authUser` TEXT NOT NULL, `authPassword` TEXT NOT NULL, " +
            "`sensitiveLocked` INTEGER NOT NULL, `defaultProtocol` TEXT NOT NULL, `defaultPaperSource` TEXT NOT NULL, " +
            "`defaultCopies` INTEGER NOT NULL, `defaultOrientation` TEXT NOT NULL, `defaultPaperSize` TEXT NOT NULL, " +
            "`defaultQuality` TEXT NOT NULL, `defaultColorMode` TEXT NOT NULL, `defaultDuplexMode` TEXT NOT NULL, " +
            "`defaultMargins` TEXT NOT NULL, `lastSeen` INTEGER NOT NULL, `lastSuccessAt` INTEGER NOT NULL, " +
            "`lastCapabilitiesSync` INTEGER NOT NULL, `lastPingOk` INTEGER NOT NULL, `lastOpenPorts` TEXT NOT NULL, " +
            "`responseTimeMs` INTEGER NOT NULL, `compatibilityScore` INTEGER NOT NULL, `healthSummary` TEXT NOT NULL, " +
            "`lastStatusDetails` TEXT NOT NULL, PRIMARY KEY(`id`))",
        "CREATE TABLE IF NOT EXISTS `print_jobs` (`id` TEXT NOT NULL, `printerId` TEXT, `printerName` TEXT NOT NULL, " +
            "`printerIp` TEXT NOT NULL, `documentName` TEXT NOT NULL, `protocolUsed` TEXT NOT NULL, " +
            "`createdAt` INTEGER NOT NULL, `status` TEXT NOT NULL, `lifecycleState` TEXT NOT NULL, " +
            "`progressPercent` INTEGER NOT NULL, `truthfulEstimate` INTEGER NOT NULL, `submittedAt` INTEGER NOT NULL, " +
            "`completedAt` INTEGER NOT NULL, `statusSource` TEXT NOT NULL, `traceId` TEXT NOT NULL, " +
            "`message` TEXT NOT NULL, `fileType` TEXT NOT NULL, `copies` INTEGER NOT NULL, " +
            "`durationMs` INTEGER NOT NULL, `fileSizeBytes` INTEGER NOT NULL, `pageCount` INTEGER NOT NULL, " +
            "`presetName` TEXT NOT NULL, `retried` INTEGER NOT NULL, `diagnosticLog` TEXT NOT NULL, " +
            "`pageRange` TEXT NOT NULL, `scalingMode` TEXT NOT NULL, `targetGroup` TEXT NOT NULL, " +
            "PRIMARY KEY(`id`))"
    )

    // ---- fixture helpers ----

    /** Creates a v8-labelled database file containing only the two pre-existing tables. */
    private fun createV8Fixture(name: String) {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(V8_VERSION) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    v8FixtureDdl.forEach(db::execSQL)
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    // Intentionally empty: upgrades from this fixture are performed
                    // by the migration under test, not by the fixture.
                }
            })
            .build()
        val openHelper = FrameworkSQLiteOpenHelperFactory().create(configuration)
        val db = openHelper.writableDatabase
        try {
            // The four v9-only tables must NOT exist before the migration runs.
            listOf("job_events", "supplies_history", "diagnostics_history", "discovery_history")
                .forEach { table ->
                    assertTrue("fixture must not contain $table before migrating", !tableExists(db, table))
                }
            seedPrinterRow(db, id = SEED_PRINTER_ID, ip = SEED_PRINTER_IP, name = SEED_PRINTER_NAME)
        } finally {
            db.close()
        }
    }

    /**
     * Seeds a full printers row. Every NOT NULL column of the Room schema must be
     * provided, so the column list is derived from the actual table (PRAGMA
     * table_info) and placeholder values are filled by declared affinity — no
     * schema knowledge is duplicated by hand.
     */
    private fun seedPrinterRow(db: SupportSQLiteDatabase, id: String, ip: String, name: String) {
        val columns = mutableListOf<Pair<String, String>>() // column name to declared type
        db.query("PRAGMA table_info(`printers`)").use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            val typeIdx = cursor.getColumnIndex("type")
            while (cursor.moveToNext()) {
                columns.add(cursor.getString(nameIdx) to cursor.getString(typeIdx))
            }
        }
        assertTrue("printers table must exist in the fixture", columns.isNotEmpty())
        val columnList = columns.joinToString(", ") { "`${it.first}`" }
        val valueList = columns.joinToString(", ") { (column, type) ->
            when (column) {
                "id" -> "'$id'"
                "ip" -> "'$ip'"
                "name" -> "'$name'"
                else -> if (type.contains("INT", ignoreCase = true)) "0" else "''"
            }
        }
        db.execSQL("INSERT INTO `printers` ($columnList) VALUES ($valueList)")
    }

    /**
     * Locates the exported v9 schema JSON. Gradle runs unit tests with the
     * working directory at the module directory (app/), where kapt
     * `room.schemaLocation` writes schemas/<package>/9.json; walk upward as a
     * fallback for other execution roots.
     */
    private fun locateV9SchemaFile(): File {
        val relative = "schemas/com.mtolba.printerhubpro.data.AppDatabase/9.json"
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir?.parentFile
        }
        error("Exported schema not found: $relative (run :app:kaptDebugKotlin once so Room exports it)")
    }

    private fun tableExists(db: SupportSQLiteDatabase, table: String): Boolean =
        countMasterEntries(db, table, "table") > 0

    /**
     * Replicates androidx.room.testing.MigrationTestHelper's internal bundle→TableInfo
     * conversion (its Companion is `internal`, so cross-module calls are impossible).
     * Bytecode-faithful: columns (name, affinity, notNull, primary key position,
     * defaultValue, createdFrom=ENTITY), foreign keys and indices. Note: the helper's
     * findPrimaryKeyPosition returns a 1-based position for PK columns and **0** for
     * non-PK columns (it computes -1 + 1), which matches TableInfo.read's raw PRAGMA pk.
     */
    private fun expectedTableInfo(bundle: EntityBundle): TableInfo {
        val pkColumns = bundle.primaryKey.columnNames
        val columns = bundle.fields.associate { field ->
            val pkPosition = pkColumns
                .indexOfFirst { it.equals(field.columnName, ignoreCase = true) }
                .takeIf { it >= 0 }
                ?.plus(1)
                ?: 0
            field.columnName to TableInfo.Column(
                field.columnName,
                field.affinity,
                field.isNonNull,
                pkPosition,
                field.defaultValue,
                TableInfo.CREATED_FROM_ENTITY
            )
        }
        val foreignKeys = bundle.foreignKeys.map { fk ->
            TableInfo.ForeignKey(fk.table, fk.onDelete, fk.onUpdate, fk.columns, fk.referencedColumns)
        }.toSet()
        val indices = bundle.indices.map { index ->
            // MigrationTestHelper applies Intrinsics.checkNotNull to both lists.
            TableInfo.Index(index.name, index.isUnique, index.columnNames!!, index.orders!!)
        }.toSet()
        return TableInfo(bundle.tableName, columns, foreignKeys, indices)
    }

    private fun indexExists(db: SupportSQLiteDatabase, index: String): Boolean =
        countMasterEntries(db, index, "index") > 0

    private fun countMasterEntries(db: SupportSQLiteDatabase, name: String, type: String): Int {
        db.query(
            "SELECT COUNT(*) FROM sqlite_master WHERE type = ? AND name = ?",
            arrayOf(type, name)
        ).use { cursor ->
            cursor.moveToFirst()
            return cursor.getInt(0)
        }
    }

    // ---- tests ----

    @Test
    fun migration8to9IsValidatedAgainstExportedV9SchemaAndKeepsSeedPrinter() {
        createV8Fixture(TEST_DB)

        // Open the v8 fixture with a v9 callback that runs the migration under test —
        // the framework sees user_version=8 < 9 and invokes onUpgrade(8, 9).
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val configuration = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(TEST_DB)
            .callback(object : SupportSQLiteOpenHelper.Callback(TARGET_VERSION) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    error("fixture must already exist; unexpected fresh create at v$TARGET_VERSION")
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                    assertEquals("fixture must migrate from v8", V8_VERSION, oldVersion)
                    AppDatabase.MIGRATION_8_9.migrate(db)
                }
            })
            .build()
        val migratedDb = FrameworkSQLiteOpenHelperFactory().create(configuration).writableDatabase
        try {
            // Same validation MigrationTestHelper.validateMigration performs: compare
            // the migrated database against Room's OWN exported 9.json schema bundle,
            // table by table (columns, affinities, NOT NULL, primary key, indices).
            val databaseBundle = SchemaBundle.deserialize(FileInputStream(locateV9SchemaFile())).database
            databaseBundle.entitiesByTableName.forEach { (tableName, entityBundle) ->
                val expected = expectedTableInfo(entityBundle)
                val found = TableInfo.read(migratedDb, tableName)
                assertEquals(
                    "Table $tableName does not match the exported v9 schema after MIGRATION_8_9",
                    expected,
                    found
                )
            }

            // Explicit spot checks (also covered by the TableInfo equality above).
            listOf("job_events", "supplies_history", "diagnostics_history", "discovery_history")
                .forEach { table -> assertTrue("$table must exist after migration", tableExists(migratedDb, table)) }
            listOf(
                "index_job_events_jobId",
                "index_job_events_traceId",
                "index_supplies_history_printerId",
                "index_diagnostics_history_printerId",
                "index_discovery_history_printerId"
            ).forEach { index -> assertTrue("$index must exist after migration", indexExists(migratedDb, index)) }

            // The seeded printer row survived the migration untouched.
            migratedDb.query(
                "SELECT `id`, `ip`, `name`, `endpointPort` FROM `printers` WHERE `id` = ?",
                arrayOf(SEED_PRINTER_ID)
            ).use { cursor ->
                assertTrue("seeded printer row must survive the migration", cursor.moveToFirst())
                assertEquals(SEED_PRINTER_ID, cursor.getString(cursor.getColumnIndex("id")))
                assertEquals(SEED_PRINTER_IP, cursor.getString(cursor.getColumnIndex("ip")))
                assertEquals(SEED_PRINTER_NAME, cursor.getString(cursor.getColumnIndex("name")))
                assertEquals(0, cursor.getInt(cursor.getColumnIndex("endpointPort")))
            }
        } finally {
            migratedDb.close()
        }
    }

    @Test
    fun migratedDatabaseOpensThroughRoomAndHistoryDaoIsUsable() {
        createV8Fixture(TEST_DB)

        val db = Room.databaseBuilder(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
            TEST_DB
        )
            // The full registered chain, from AppDatabase itself. Listing migrations here meant this
            // test drifted the moment version 12 landed: it kept registering three of four and
            // failed with "a migration from 8 to 12 was required but not found" while the app was
            // fine. One source of truth for both the builder and the test.
            .addMigrations(*AppDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            // Opening through Room validates the migrated schema against the
            // compiled-in entities; a schema mismatch would throw here.
            val seeded = kotlinx.coroutines.runBlocking {
                db.printerDao().getById(SEED_PRINTER_ID)
            }
            assertNotNull("seeded printer must be readable through Room after migration", seeded)
            assertEquals(SEED_PRINTER_NAME, seeded?.name)
            assertEquals(SEED_PRINTER_IP, seeded?.ip)
            // v12 added consumablesJson nullable with no default: a row that existed before the
            // column did was never asked for its consumables, so it must read null, never "[]".
            assertNull(
                "a pre-v12 printer row must read as never asked, not as an empty report",
                seeded?.consumablesJson
            )
            kotlinx.coroutines.runBlocking {
                db.printerDao().upsert(seeded!!.copy(id = "reported-none", consumablesJson = "[]"))
                assertEquals(
                    "a printer that really reported none is a different value from never asked",
                    "[]",
                    db.printerDao().getById("reported-none")?.consumablesJson
                )
            }

            kotlinx.coroutines.runBlocking {
                db.historyDao().insertJobEvent(
                    JobEventEntity(
                        id = "evt-1",
                        jobId = "job-1",
                        traceId = "trace-1",
                        state = "SUBMITTED",
                        statusSource = "MIGRATION_TEST",
                        truthfulEstimate = true,
                        progressPercent = 0,
                        message = "post-migration insert"
                    )
                )
                val events = db.historyDao().getJobEventsByJob("job-1", 10)
                assertEquals(1, events.size)
                assertEquals("trace-1", events.first().traceId)
            }

            // The chain must have run to the end, not stopped at v9: print_decisions is the v11 table.
            assertTrue(
                "print_decisions (v11) must exist after the full migration chain",
                tableExists(db.openHelper.writableDatabase, "print_decisions")
            )
        } finally {
            db.close()
        }
    }

    /**
     * Locates an exported schema bundle by version. Deliberately loud: the 21 -> 22 tests cannot be skipped,
     * because a skipped test that would have caught a launch crash is worse than no test at all.
     */
    private fun locateSchemaFile(version: Int): File {
        val relative = "schemas/com.mtolba.printerhubpro.data.AppDatabase/$version.json"
        val workingDirectory = File(System.getProperty("user.dir")).absoluteFile
        val tried = mutableListOf<String>()
        var dir: File? = workingDirectory
        repeat(6) {
            val base = dir ?: return@repeat
            // Two candidates per level: the module directory, which is where Gradle runs local unit tests, and
            // the repository root's app/ directory, for a run from anywhere else. A locator that only resolves
            // from one working directory fails quietly and sends the next reader to regenerate a file that
            // already exists one level down.
            listOf(File(base, relative), File(base, "app/$relative")).forEach { candidate ->
                tried += candidate.path
                if (candidate.isFile) return candidate
            }
            dir = base.parentFile
        }
        error(
            "Exported schema not found for version $version, so the v21 -> v22 migration has no proof. " +
                "Run :app:kaptDebugKotlin (or the CI android job) so Room exports it, commit the emitted file " +
                "unmodified, and rerun this test. Working directory: ${workingDirectory.path}. " +
                "Paths tried: ${tried.joinToString(", ")}"
        )
    }

    /**
     * Room's own CREATE statements for every entity and index in an exported bundle, read from the json rather
     * than copied by hand: a fixture that disagrees with the real v21 schema would prove nothing.
     */
    private fun exportedCreateStatements(schemaFile: File): List<String> {
        val root = JSONObject(schemaFile.readText())
        val entities = root.getJSONObject("database").getJSONArray("entities")
        val statements = mutableListOf<String>()
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            // The table's own createSql carries the placeholder too: CREATE TABLE IF NOT EXISTS `${TABLE_NAME}`.
            // Without this substitution the fixture creates a table literally named ${TABLE_NAME} and every
            // index on the real table then fails with "no such table: main.print_jobs".
            statements += entity.getString("createSql").replace(
                "\${TABLE_NAME}",
                entity.getString("tableName"),
            )
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                val index = indices.getJSONObject(j)
                val createSql = index.optString("createSql")
                if (createSql.isNotBlank()) {
                    // Room's exported index createSql keeps the ${TABLE_NAME} placeholder, which it
                    // substitutes at runtime. Executed as-is the statement targets a table literally
                    // named ${TABLE_NAME}, and SQLite reports the missing table as "no such column"
                    // on the first indexed column. Substitute the entity's own table name.
                    statements += createSql.replace(
                        "\${TABLE_NAME}",
                        entity.getString("tableName"),
                    )
                } else {
                    val unique = if (index.optBoolean("unique")) "UNIQUE " else ""
                    val columnNames = index.getJSONArray("columnNames")
                    val columns = (0 until columnNames.length()).joinToString(", ") { "`${columnNames.getString(it)}`" }
                    statements += "CREATE ${unique}INDEX IF NOT EXISTS `${index.getString("name")}` " +
                        "ON `${entity.getString("tableName")}` ($columns)"
                }
            }
        }
        return statements
    }

    /** Every column of a table, filled by declared affinity, with the given values overriding. */
    private fun seedRow(db: SupportSQLiteDatabase, table: String, overrides: Map<String, String>) {
        val columns = mutableListOf<Pair<String, String>>()
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            val typeIdx = cursor.getColumnIndex("type")
            while (cursor.moveToNext()) {
                columns.add(cursor.getString(nameIdx) to cursor.getString(typeIdx))
            }
        }
        assertTrue("$table must exist before seeding", columns.isNotEmpty())
        val columnList = columns.joinToString(", ") { "`${it.first}`" }
        val valueList = columns.joinToString(", ") { (column, type) ->
            overrides[column] ?: if (type.contains("INT", ignoreCase = true)) "0" else "''"
        }
        db.execSQL("INSERT INTO `$table` ($columnList) VALUES ($valueList)")
    }

    private fun columnExists(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
        db.query("PRAGMA table_info(`$table`)").use { cursor ->
            val nameIdx = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIdx) == column) return true
            }
        }
        return false
    }

    private fun createRawFixture(
        name: String,
        version: Int,
        ddl: List<String>,
        seedTable: String,
        seedValues: Map<String, String>
    ): SupportSQLiteDatabase {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(version) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        ddl.forEach(db::execSQL)
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        // Upgrades from a raw fixture are performed by the code under test.
                    }
                })
                .build()
        )
        val db = helper.writableDatabase
        seedRow(db, seedTable, seedValues)
        return db
    }

    /**
     * The real 21 -> 22 proof. The v21 fixture is built from the exported 21.json (Room's own create statements),
     * a job row is seeded, MIGRATION_21_22 runs, and the whole schema is compared table by table against the
     * exported 22.json - the same validation MigrationTestHelper performs.
     *
     * Fails loudly, never skips, when either bundle is missing. See [locateSchemaFile].
     */
    @Test
    fun migration21to22ValidatesAgainstExportedSchemas() {
        val v22Database = SchemaBundle.deserialize(FileInputStream(locateSchemaFile(22))).database
        val fixtureDdl = exportedCreateStatements(locateSchemaFile(21))

        val fixture = createRawFixture(
            name = SCHEMA_TEST_DB,
            version = 21,
            ddl = fixtureDdl,
            seedTable = "print_jobs",
            seedValues = mapOf("id" to "'seed-job-1'", "protocolUsed" to "'IPP'")
        )
        try {
            assertTrue("the exported v21 fixture must contain print_jobs", tableExists(fixture, "print_jobs"))
            assertFalse(
                "print_jobs.transport must not exist before the migration",
                columnExists(fixture, "print_jobs", "transport")
            )
        } finally {
            fixture.close()
        }

        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val migrated = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(SCHEMA_TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(DATABASE_VERSION) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        error("the v21 fixture must already exist; unexpected fresh create")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        assertEquals("the fixture must migrate from v21", 21, oldVersion)
                        AppDatabase.MIGRATION_21_22.migrate(db)
                    }
                })
                .build()
        ).writableDatabase
        try {
            v22Database.entitiesByTableName.forEach { (tableName, entityBundle) ->
                assertEquals(
                    "Table $tableName does not match the exported v22 schema after MIGRATION_21_22",
                    expectedTableInfo(entityBundle),
                    TableInfo.read(migrated, tableName)
                )
            }
            migrated.query("SELECT `protocolUsed`, `transport` FROM `print_jobs` WHERE `id` = 'seed-job-1'").use { cursor ->
                assertTrue("the seeded v21 job must survive the migration", cursor.moveToFirst())
                assertEquals("IPP", cursor.getString(0))
                assertTrue("a job written before v22 must read as not recorded", cursor.isNull(1))
            }
        } finally {
            migrated.close()
        }
    }

    /**
     * The same migration through Room itself: a raw v21 fixture opened at the current version with the registered
     * chain, so Room validates the migrated schema against its compiled entities and the job DAO is usable after
     * it. This is the "does it open" half; migration21to22ValidatesAgainstExportedSchemas is the "does it produce
     * the exported schema" half.
     */
    @Test
    fun migratedV21DatabaseOpensThroughRoomAndKeepsTheJob() {
        val fixture = createRawFixture(
            name = SCHEMA_OPEN_TEST_DB,
            version = 21,
            ddl = exportedCreateStatements(locateSchemaFile(21)),
            seedTable = "print_jobs",
            seedValues = mapOf("id" to "'seed-job-2'", "protocolUsed" to "'IPP'")
        )
        fixture.close()

        val db = Room.databaseBuilder(
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
            SCHEMA_OPEN_TEST_DB
        )
            .addMigrations(*AppDatabase.MIGRATIONS)
            .allowMainThreadQueries()
            .build()
        try {
            val job = kotlinx.coroutines.runBlocking { db.printJobDao().getById("seed-job-2") }
            assertNotNull("the migrated job must be readable through Room", job)
            assertEquals("IPP", job?.protocolUsed)
            assertNull(
                "a job written before v22 must read as not recorded, never as the network",
                job?.transport
            )
        } finally {
            db.close()
        }
    }

    @Test
    fun migrationChainCoversEveryVersionFromEightToCurrent() {
        assertEquals(
            "DATABASE_VERSION must equal the number of registered migrations plus the v8 base",
            DATABASE_VERSION,
            AppDatabase.MIGRATIONS.size + 8
        )
        AppDatabase.MIGRATIONS.forEachIndexed { index, migration ->
            assertEquals(
                "migration ${index + 1} must start where the previous one ended",
                8 + index,
                migration.startVersion
            )
            assertEquals(
                "migration ${index + 1} must end exactly one version later",
                9 + index,
                migration.endVersion
            )
        }
        assertEquals(
            "the last migration must end at the current version, or Room throws on open",
            DATABASE_VERSION,
            AppDatabase.MIGRATIONS.last().endVersion
        )
    }

    /**
     * 21 -> 22 adds print_jobs.transport. The migration only ALTERs, so it needs no exported v21 bundle and no
     * full v21 fixture: this test builds a v21-shaped print_jobs table, seeds a row, runs the migration, and
     * asserts the three things the app relies on. The column exists, it is nullable with no default, and a row
     * written before it reads as not recorded rather than as a value.
     */
    @Test
    fun migration21to22AddsTransportAsNotRecordedForExistingRows() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TRANSPORT_TEST_DB)

        val fixture = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TRANSPORT_TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(21) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `print_jobs` (`id` TEXT NOT NULL, " +
                                "`protocolUsed` TEXT NOT NULL, PRIMARY KEY(`id`))"
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        // The fixture is already v21; nothing to upgrade.
                    }
                })
                .build()
        ).writableDatabase
        try {
            fixture.execSQL("INSERT INTO `print_jobs` (`id`, `protocolUsed`) VALUES ('job-1', 'IPP')")
        } finally {
            fixture.close()
        }

        val migrated = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(TRANSPORT_TEST_DB)
                .callback(object : SupportSQLiteOpenHelper.Callback(DATABASE_VERSION) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        error("the v21 fixture must already exist; unexpected fresh create")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {
                        assertEquals("the fixture must migrate from v21", 21, oldVersion)
                        AppDatabase.MIGRATION_21_22.migrate(db)
                    }
                })
                .build()
        ).writableDatabase
        try {
            var found = false
            var nullable = false
            var defaultValue: String? = "sentinel"
            migrated.query("PRAGMA table_info(`print_jobs`)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                val notNullIdx = cursor.getColumnIndex("notnull")
                val defaultIdx = cursor.getColumnIndex("dflt_value")
                while (cursor.moveToNext()) {
                    if (cursor.getString(nameIdx) == "transport") {
                        found = true
                        nullable = cursor.getInt(notNullIdx) == 0
                        defaultValue = if (cursor.isNull(defaultIdx)) null else cursor.getString(defaultIdx)
                    }
                }
            }
            assertTrue("print_jobs.transport must exist after 21 -> 22", found)
            assertTrue("transport must be nullable: not recorded is a real state", nullable)
            assertNull("transport must have no SQL default, or old rows would claim a value", defaultValue)

            migrated.query("SELECT `transport` FROM `print_jobs` WHERE `id` = 'job-1'").use { cursor ->
                assertTrue("the seeded v21 row must survive the migration", cursor.moveToFirst())
                assertTrue(
                    "a row written before the column existed must read as not recorded, never as the network",
                    cursor.isNull(0)
                )
            }
        } finally {
            migrated.close()
        }
    }

    companion object {
        private const val TEST_DB = "migration-test.db"
        private const val TRANSPORT_TEST_DB = "migration-transport-test.db"
        private const val SCHEMA_TEST_DB = "migration-schema-test.db"
        private const val SCHEMA_OPEN_TEST_DB = "migration-schema-open-test.db"
        private const val V8_VERSION = 8
        private const val TARGET_VERSION = 9
        private const val SEED_PRINTER_ID = "seed-printer-1"
        private const val SEED_PRINTER_IP = "192.168.1.42"
        private const val SEED_PRINTER_NAME = "Test Printer"
    }
}
