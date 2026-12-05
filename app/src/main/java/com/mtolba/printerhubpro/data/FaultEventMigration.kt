package com.mtolba.printerhubpro.data

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v20 -> v21: adds `fault_events`, the single store of fault events, and its three indexes.
 *
 * Only ADDS a table. No ALTER on an existing table, no backfill: nothing was ever persisted about faults (the old alert
 * derivation lived in memory, one per printer), so there is nothing to copy in and the table starts empty.
 *
 * The SQL mirrors Room's generated schema for [com.mtolba.printerhubpro.model.FaultEventEntity] exactly: column order,
 * TEXT/INTEGER affinity, NOT NULL rules, no SQL defaults, and the three index names Room derives from the entity's
 * indices. Room validates the live schema against the exported 21.json on open and fails loudly on any difference, so
 * the entity and this statement have to move together.
 *
 * This migration is one of several that may land in the same version window. It is a plain CREATE TABLE IF NOT EXISTS
 * plus CREATE INDEX IF NOT EXISTS, so it composes with another migration's statements in any order and runs harmlessly
 * twice.
 */
val MIGRATION_20_21 = object : Migration(20, 21) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(SQL_20_21_CREATE_FAULT_EVENTS)
        db.execSQL(SQL_20_21_INDEX_PRINTER_DETECTED)
        db.execSQL(SQL_20_21_INDEX_PRINTER_CLEARED)
        db.execSQL(SQL_20_21_INDEX_FAULT_KEY)
    }
}

const val SQL_20_21_CREATE_FAULT_EVENTS =
    "CREATE TABLE IF NOT EXISTS `fault_events` (`id` TEXT NOT NULL, `printerId` TEXT NOT NULL, " +
        "`faultKey` TEXT NOT NULL, `alertKind` TEXT NOT NULL, `detectedAt` INTEGER NOT NULL, `clearedAt` INTEGER, " +
        "`clearConfirmedBy` TEXT, `signalSource` TEXT NOT NULL, `snapshotJson` TEXT NOT NULL, `vendor` TEXT, " +
        "`modelFamily` TEXT, `dbRecordRef` TEXT, `appAction` TEXT, `stage` TEXT NOT NULL, " +
        "`attemptsJson` TEXT NOT NULL, `webStatus` TEXT, `webSourceUrl` TEXT, `dismissedAt` INTEGER, " +
        "`notifiedAt` INTEGER, PRIMARY KEY(`id`))"

const val SQL_20_21_INDEX_PRINTER_DETECTED =
    "CREATE INDEX IF NOT EXISTS `index_fault_events_printerId_detectedAt` ON `fault_events` (`printerId`, `detectedAt`)"

const val SQL_20_21_INDEX_PRINTER_CLEARED =
    "CREATE INDEX IF NOT EXISTS `index_fault_events_printerId_clearedAt` ON `fault_events` (`printerId`, `clearedAt`)"

const val SQL_20_21_INDEX_FAULT_KEY =
    "CREATE INDEX IF NOT EXISTS `index_fault_events_faultKey` ON `fault_events` (`faultKey`)"
