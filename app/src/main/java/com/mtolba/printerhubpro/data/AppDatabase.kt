package com.mtolba.printerhubpro.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mtolba.printerhubpro.model.DiagnosticRunEntity
import com.mtolba.printerhubpro.model.DiscoveryRecordEntity
import com.mtolba.printerhubpro.model.FaultEventEntity
import com.mtolba.printerhubpro.model.JobEventEntity
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.PrinterProfileEntity
import com.mtolba.printerhubpro.model.PrinterTlsPinEntity
import com.mtolba.printerhubpro.model.PrintDecisionRecordEntity
import com.mtolba.printerhubpro.model.QueuedPrintJobEntity
import com.mtolba.printerhubpro.model.SupplySnapshotEntity

/**
 * Local Room database ("tolbaprint.db").
 *
 * Migration policy (spec §25-1, S-5): every version bump MUST ship a real
 * [Migration] registered in [Companion.get] via `addMigrations`. There is
 * deliberately NO `fallbackToDestructiveMigration()`: if a future version ever
 * ships without a matching Migration, opening the database fails loudly
 * (IllegalStateException at startup) instead of silently wiping the user's
 * printers, jobs and history. A loud failure is recoverable (ship the missing
 * migration in a hotfix); a silent wipe is not.
 *
 * Pre-upgrade recommendation: before installing any app update, users can run
 * the in-app backup export (exportBackup) — that file restores cleanly into a
 * fresh or migrated database. This is the documented escape hatch; the app
 * never destroys user data as a "fallback".
 *
 * Migration 8→9 is covered by `AppDatabaseMigrationTest` (androidx.room:room-testing):
 * it runs [MIGRATION_8_9] through MigrationTestHelper, validates the migrated schema
 * against the exported 9.json schema (kapt `room.schemaLocation` → `app/schemas/`),
 * asserts a pre-migration printer row survives and that the HistoryDao tables are
 * usable through Room after the migration. Schema export (exportSchema = true)
 * MUST stay enabled so every future version bump is testable the same way.
 */
/**
 * The database version, in one place: the annotation reads it, and the migration-chain tests
 * assert their chain reaches it instead of a literal that goes stale the next time a migration lands.
 */
const val DATABASE_VERSION = 28

@Database(
    entities = [
        PrinterDevice::class,
        PrintJob::class,
        JobEventEntity::class,
        SupplySnapshotEntity::class,
        DiagnosticRunEntity::class,
        DiscoveryRecordEntity::class,
        QueuedPrintJobEntity::class,
        PrintDecisionRecordEntity::class,
        PrinterTlsPinEntity::class,
        PrinterProfileEntity::class,
        FaultEventEntity::class
    ],
    version = DATABASE_VERSION,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun printerDao(): PrinterDao
    abstract fun printJobDao(): PrintJobDao
    abstract fun historyDao(): HistoryDao
    abstract fun queuedJobDao(): QueuedJobDao
    abstract fun printDecisionDao(): PrintDecisionDao
    abstract fun tlsPinDao(): TlsPinDao
    abstract fun printerProfileDao(): PrinterProfileDao
    abstract fun faultEventDao(): FaultEventDao

    companion object {
        /**
         * v8 -> v9 (unified printer history): the migration only ADDS four new tables and
         * their indices; existing printers/print_jobs rows and columns are untouched.
         * The SQL mirrors Room's own generated schema for the new entities exactly
         * (column order, TEXT/INTEGER affinity, NOT NULL rules, no SQL DEFAULTs) so the
         * runtime schema validation passes.
         */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `job_events` (`id` TEXT NOT NULL, `jobId` TEXT NOT NULL, " +
                        "`traceId` TEXT NOT NULL, `state` TEXT NOT NULL, `statusSource` TEXT NOT NULL, " +
                        "`truthfulEstimate` INTEGER NOT NULL, `progressPercent` INTEGER NOT NULL, " +
                        "`message` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_job_events_jobId` ON `job_events` (`jobId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_job_events_traceId` ON `job_events` (`traceId`)")

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `supplies_history` (`id` TEXT NOT NULL, `printerId` TEXT NOT NULL, " +
                        "`recordedAt` INTEGER NOT NULL, `inkLevelsJson` TEXT NOT NULL, " +
                        "`consumablesTruth` TEXT NOT NULL, `tonerStatus` TEXT NOT NULL, " +
                        "`rawJson` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_supplies_history_printerId` ON `supplies_history` (`printerId`)"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `diagnostics_history` (`id` TEXT NOT NULL, `printerId` TEXT NOT NULL, " +
                        "`traceId` TEXT NOT NULL, `ranAt` INTEGER NOT NULL, `healthSummary` TEXT NOT NULL, " +
                        "`onlineTruth` TEXT NOT NULL, `reachabilityTruth` TEXT NOT NULL, " +
                        "`resultJson` TEXT NOT NULL, `classification` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_diagnostics_history_printerId` ON `diagnostics_history` (`printerId`)"
                )

                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `discovery_history` (`id` TEXT NOT NULL, `printerId` TEXT, " +
                        "`ip` TEXT NOT NULL, `hostname` TEXT NOT NULL, `discoveryChannels` TEXT NOT NULL, " +
                        "`discoveredAt` INTEGER NOT NULL, `method` TEXT NOT NULL, " +
                        "`identityJson` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_discovery_history_printerId` ON `discovery_history` (`printerId`)"
                )
            }
        }

        /**
         * v9 -> v10 (waiting print jobs, spec 29/33): only ADDS the `queued_print_jobs` table and
         * its index. Existing tables are untouched. SQL mirrors Room's generated schema for
         * [QueuedPrintJobEntity] (column order, affinity, NOT NULL, no defaults).
         */
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `queued_print_jobs` (`id` TEXT NOT NULL, " +
                        "`submissionKey` TEXT NOT NULL, `printerId` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                        "`enqueuedAt` INTEGER NOT NULL, `state` TEXT NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_queued_print_jobs_printerId` ON `queued_print_jobs` (`printerId`)"
                )
            }
        }

        /**
         * v10 -> v11 (decision trail, spec 29): only ADDS the `print_decisions` table and its two
         * indexes. Existing tables are untouched. SQL mirrors Room's generated schema for
         * [PrintDecisionRecordEntity] (column order, affinity, NOT NULL, no defaults).
         */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `print_decisions` (`id` TEXT NOT NULL, " +
                        "`printerId` TEXT NOT NULL, `printerName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`submissionKey` TEXT, `needsJson` TEXT NOT NULL, `decisionJson` TEXT NOT NULL, " +
                        "`confidence` TEXT NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_print_decisions_printerId` ON `print_decisions` (`printerId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_print_decisions_createdAt` ON `print_decisions` (`createdAt`)"
                )
            }
        }

        /**
         * v11 -> v12 (discovery identity + consumables, spec 51.24 and 31.7): only ADDS three
         * columns to the existing `printers` table, nothing else is touched.
         *
         * kindOverride and kindOverrideAt (51.24, the classification the user corrected by hand)
         * are NOT NULL with a default, because SQLite refuses to add a NOT NULL column to a table
         * that already has rows without one, and every existing printer row must survive this
         * upgrade. Their defaults are the exact pair of the @ColumnInfo(defaultValue = ...) on the
         * entity: Room validates the pair on open and fails loudly if they ever disagree. Both are
         * live: PrinterRepository carries them across rediscovery and through backup export/import.
         *
         * consumablesJson (31.7) is the exception: nullable, no default. NULL means no consumables
         * information was ever recorded for that printer. It does not mean the printer reported
         * none, and it must never be read as one - "[]" is that statement, and it takes a writer.
         * Nothing populates this column at this branch head, so every row holds NULL and will keep
         * holding it until something writes it; the first reader to query it will be tempted to
         * take NULL for an answer.
         */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Nullable with no default on purpose, and the difference is the point: NULL means
                // no consumables information was ever recorded for this printer. It does not mean
                // the printer reported none - that is '[]', a value something has to write, and
                // nothing writes this column at this branch head. Every row here is NULL, and a
                // NULL must never be read as the printer having said anything about its supplies.
                // kindOverride and kindOverrideAt keep their defaults because '' and 0 cannot be
                // mistaken for something a printer said: they mean "never overridden" and "never".
                db.execSQL("ALTER TABLE printers ADD COLUMN consumablesJson TEXT")
                db.execSQL("ALTER TABLE printers ADD COLUMN kindOverride TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE printers ADD COLUMN kindOverrideAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * v12 -> v13: a model the device answered with and a model read off a web page are
         * different things, and the column that carries evidence must never hold the second.
         * modelHint stays the observed value; modelHintInferred holds one derived from a page's
         * words or from a catalog match. '' rather than NULL because both mean nothing was
         * recorded, and '' cannot be mistaken for something a printer said.
         */
        const val SQL_12_13_ADD_MODEL_HINT_INFERRED =
            "ALTER TABLE printers ADD COLUMN modelHintInferred TEXT NOT NULL DEFAULT ''"

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_12_13_ADD_MODEL_HINT_INFERRED)
            }
        }

        /**
         * v13 -> v14 (11.2): print_jobs gains the per-job facts the job centre lists. All five are
         * nullable with no default on purpose: NULL means "not recorded", which is not "A4", "colour",
         * "simplex", "no job id" or "zero pages confirmed". Existing rows keep NULL and keep meaning
         * exactly what they meant.
         */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN paperSize TEXT")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN colorMode TEXT")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN duplex INTEGER")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN ippJobId INTEGER")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN confirmedPages INTEGER")
                // 15.2: printer groups. '' means in no group; it cannot be mistaken for a stored list.
                db.execSQL("ALTER TABLE printers ADD COLUMN groupKeys TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * v14 -> v15 (42.2): adds the printer_tls_pins table, the trusted certificate fingerprint per printer,
         * host and port. Only ADDS a table: no existing row or column is touched. There is nothing to copy in:
         * pins were kept in SharedPreferences, and the spec decision was a clean cut (no real pins exist yet).
         * The SQL mirrors Room's generated schema for PrinterTlsPinEntity exactly.
         */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_14_15_CREATE_PRINTER_TLS_PINS)
            }
        }

        /**
         * v15 -> v16 (50.4): print_jobs gains the five settings (orientation, quality, margins, paperSource, mediaType) a job was submitted with, and an index for "last
         * confirmed job of this kind on this printer". The columns are nullable with no default on purpose: NULL
         * means not recorded, and existing rows keep meaning exactly that. Nothing is back-filled.
         */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN orientation TEXT")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN quality TEXT")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN margins TEXT")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN paperSource TEXT")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN mediaType TEXT")
                db.execSQL(SQL_15_16_INDEX)
            }
        }

        /**
         * v16 -> v17 (2.6, 50.27): adds the printer_profiles table. Only ADDS a table. Every column except the key
         * and updatedAt is nullable with no default: NULL means not provided, and nothing is copied in from the
         * printers row. The SQL mirrors Room's generated schema for PrinterProfileEntity.
         */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(SQL_16_17_CREATE_PRINTER_PROFILES)
            }
        }

        /**
         * v17 -> v18 (7.3): print_jobs gains presetAdjustmentsJson, what the app changed in the stored defaults for
         * that job. Nullable with no default: NULL means not recorded, and existing rows keep meaning exactly that.
         */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN presetAdjustmentsJson TEXT")
            }
        }

        /**
         * v18 -> v19 (11.2): print_jobs gains errorCode, the structured code of a failed job (an IPP status
         * keyword, for example). Nullable with no default on purpose: NULL means no code was reported, and
         * existing rows keep meaning exactly that. Nothing is back-filled from the message text.
         */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN errorCode TEXT")
            }
        }

        /**
         * v19 -> v20: printers gains firmwareVersion, what the printer reported about itself. Nullable with no
         * default: NULL means it never reported one, and existing rows keep meaning exactly that.
         */
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE printers ADD COLUMN firmwareVersion TEXT")
            }
        }

        /**
         * v21 -> v22: print_jobs gains transport, which channel actually carried the job.
         *
         * Nullable with no default and no backfill: NULL means the row never recorded a transport, which is
         * every row written before this version, and the app treats it exactly as it treated those rows before
         * (the protocol decides). A backfill is impossible without inventing: the stored data cannot tell a LAN
         * IPP job from a job sent over a cable that recorded IPP.
         */
        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN transport TEXT")
            }
        }

        /**
         * 50.45: the submission key a job was journaled under, carried on the row.
         *
         * Additive and defaulted, so every existing row reads as "not recorded" rather than as a key that was never
         * checked: the recovery surface is not offered for those rows.
         */
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN submissionKey TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * v23 -> v24: printers gains reportedDeviceId, the IEEE 1284 device id the printer itself reported.
         *
         * Additive and defaulted, and it only creates: no backfill, because the stored rows cannot say what a
         * printer reported before this column existed, and inventing one would let the catalog match on a value
         * the printer never sent. '' means "never reported", which is what every existing row is.
         */
        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE printers ADD COLUMN reportedDeviceId TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * v24 -> v25 (spec 38.15): print_decisions.printerId becomes nullable.
         *
         * The column said NOT NULL, so a decision that chose no printer was written as an empty string -
         * which reads as a printer with a blank id and never matches a query for a real one. SQLite cannot
         * drop NOT NULL in place, so the table is rebuilt: the rows are copied with NULLIF(printerId, ''),
         * which turns exactly those empty strings into nulls and leaves every real id untouched, then the
         * old table is dropped, the new one renamed, and both indexes recreated.
         *
         * Nothing is backfilled and nothing is invented: a row that said "" said nothing, so it becomes
         * null, which is what it meant.
         */
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `print_decisions_new` (`id` TEXT NOT NULL, " +
                        "`printerId` TEXT, `printerName` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`submissionKey` TEXT, `needsJson` TEXT NOT NULL, `decisionJson` TEXT NOT NULL, " +
                        "`confidence` TEXT NOT NULL, `schemaVersion` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                db.execSQL(
                    "INSERT INTO `print_decisions_new` (`id`, `printerId`, `printerName`, `createdAt`, " +
                        "`submissionKey`, `needsJson`, `decisionJson`, `confidence`, `schemaVersion`) " +
                        "SELECT `id`, NULLIF(`printerId`, ''), `printerName`, `createdAt`, " +
                        "`submissionKey`, `needsJson`, `decisionJson`, `confidence`, `schemaVersion` " +
                        "FROM `print_decisions`"
                )
                db.execSQL("DROP TABLE `print_decisions`")
                db.execSQL("ALTER TABLE `print_decisions_new` RENAME TO `print_decisions`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_print_decisions_printerId` " +
                        "ON `print_decisions` (`printerId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_print_decisions_createdAt` " +
                        "ON `print_decisions` (`createdAt`)"
                )
            }
        }

        /**
         * v25 -> v26: print_jobs gains the origin of the job.
         *
         * A job can arrive from another app's print dialog through the Android print service, and the queue row
         * says so. Existing rows recorded nothing, and "" is exactly that: no row is backfilled and no origin is
         * invented, because this app has no way to tell afterwards which of them came through the service. The
         * column is NOT NULL with a default so every insert that does not know about it keeps working.
         */
        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN origin TEXT NOT NULL DEFAULT ''")
            }
        }

        /**
         * 27: the document check a job's own file went through (PrintJob.documentCheck). Nullable with no
         * default: every row written before this version recorded no check, and null is the honest value for
         * that - it is not "confirmed".
         */
        val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN documentCheck TEXT")
            }
        }

        /**
         * 28: the keyed lines a job can carry - 50.13.a's explanation and the job-message channel's own. Additive
         * only: four columns with a NOT NULL default, no rename, no rebuild, no table touched but print_jobs. Every
         * row written before this version keeps all four empty, which reads as "no key" and renders the host's
         * sentence for it exactly as it did before these columns existed.
         *
         * The two message columns are here rather than in a second migration a day later: the same shape, one
         * version bump, and an app that upgrades once instead of twice for one idea.
         */
        val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN explanationKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN explanationParams TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN messageKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN messageParams TEXT NOT NULL DEFAULT ''")
            }
        }

        const val SQL_16_17_CREATE_PRINTER_PROFILES =
            "CREATE TABLE IF NOT EXISTS `printer_profiles` (`printerId` TEXT NOT NULL, `placePhotoPath` TEXT, " +
                "`note` TEXT, `roomOrRole` TEXT, `modelImagePath` TEXT, `updatedAt` INTEGER NOT NULL, " +
                "PRIMARY KEY(`printerId`))"

        const val SQL_15_16_INDEX =
            "CREATE INDEX IF NOT EXISTS `index_print_jobs_printerId_fileType_completedAt` " +
                "ON `print_jobs` (`printerId`, `fileType`, `completedAt`)"

        const val SQL_14_15_CREATE_PRINTER_TLS_PINS =
            "CREATE TABLE IF NOT EXISTS `printer_tls_pins` (`printerId` TEXT NOT NULL, `hostPort` TEXT NOT NULL, " +
                "`fingerprint` TEXT NOT NULL, PRIMARY KEY(`printerId`, `hostPort`))"

        /**
         * Every migration, in one place. The production builder and the migration test both read
         * this array, so a new version bump cannot leave one of them behind: a test that lists
         * migrations itself drifts silently the next time the database version moves.
         */
        val MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_8_9,
            MIGRATION_9_10,
            MIGRATION_10_11,
            MIGRATION_11_12,
            MIGRATION_12_13,
            MIGRATION_13_14,
            MIGRATION_14_15,
            MIGRATION_15_16,
            MIGRATION_16_17,
            MIGRATION_17_18,
            MIGRATION_18_19,
            MIGRATION_19_20,
            MIGRATION_20_21,
            MIGRATION_21_22,
            MIGRATION_22_23,
            MIGRATION_23_24,
            MIGRATION_24_25,
            MIGRATION_25_26,
            MIGRATION_26_27,
            MIGRATION_27_28
        )

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tolbaprint.db"
                )
                    // S-5 (spec §25-1): no fallbackToDestructiveMigration — an
                    // un-migrated upgrade must fail loudly, never wipe user data.
                    .addMigrations(*MIGRATIONS)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
