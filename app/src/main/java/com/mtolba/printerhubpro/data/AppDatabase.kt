package com.mtolba.printerhubpro.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mtolba.printerhubpro.model.DiagnosticRunEntity
import com.mtolba.printerhubpro.model.DiscoveryRecordEntity
import com.mtolba.printerhubpro.model.JobEventEntity
import com.mtolba.printerhubpro.model.PrintJob
import com.mtolba.printerhubpro.model.PrinterDevice
import com.mtolba.printerhubpro.model.SupplySnapshotEntity

/**
 * Local Room database ("tolbaprint.db").
 *
 * Migration policy: every known version bump ships a real [Migration] registered
 * in [Companion.get] via `addMigrations`. `fallbackToDestructiveMigration()` is
 * kept enabled as an explicit LAST-RESORT safety net only: if a future version
 * ever ships without a matching Migration, Room wipes and recreates the database
 * instead of crashing the app. That trade-off is deliberate (losing cached
 * printers/jobs/history beats an unrecoverable startup crash), but it is NOT a
 * migration strategy — a destructive wipe silently discards user-visible data.
 *
 * Migration 8→9 is covered by `AppDatabaseMigrationTest` (androidx.room:room-testing):
 * it runs [MIGRATION_8_9] through MigrationTestHelper, validates the migrated schema
 * against the exported 9.json schema (kapt `room.schemaLocation` → `app/schemas/`),
 * asserts a pre-migration printer row survives and that the HistoryDao tables are
 * usable through Room after the migration. Schema export (exportSchema = true)
 * MUST stay enabled so every future version bump is testable the same way.
 */
@Database(
    entities = [
        PrinterDevice::class,
        PrintJob::class,
        JobEventEntity::class,
        SupplySnapshotEntity::class,
        DiagnosticRunEntity::class,
        DiscoveryRecordEntity::class
    ],
    version = 9,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun printerDao(): PrinterDao
    abstract fun printJobDao(): PrintJobDao
    abstract fun historyDao(): HistoryDao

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

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun get(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "tolbaprint.db"
                )
                    .addMigrations(MIGRATION_8_9)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
