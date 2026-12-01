package com.mtolba.printerhubpro.brain.memory.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * Separate Room database for the learning memory ("tolbaprint_brain.db"), NOT part of AppDatabase.
 * Reasons: it never touches printers/jobs/history, it can be wiped without risk, and its version
 * numbers cannot collide with other teams' AppDatabase bumps.
 *
 * Everything here is derived, rebuildable data, so a schema change may use destructive migration.
 * (Contrast with AppDatabase, which must never do that.) Reset-by-user deletes the rows and, if wanted,
 * the whole file via [deleteDatabaseFiles].
 *
 * Excluded from backup and device transfer: see res/xml/backup_rules.xml and data_extraction_rules.xml.
 */
@Database(
    entities = [
        MemExampleEntity::class,
        GlossaryEntity::class,
        PrefPriorEntity::class,
        CacheEntity::class,
        PastPrintEntity::class,
        AuditEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class BrainMemoryDatabase : RoomDatabase() {
    abstract fun memoryDao(): MemoryDao

    companion object {
        const val FILE_NAME = "tolbaprint_brain.db"

        @Volatile
        private var INSTANCE: BrainMemoryDatabase? = null

        fun get(context: Context): BrainMemoryDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(context.applicationContext, BrainMemoryDatabase::class.java, FILE_NAME)
                    .fallbackToDestructiveMigration()
                    .build()
                    .also { INSTANCE = it }
            }

        /** Closes the instance and removes the db, -wal and -shm files. */
        @Synchronized
        fun deleteDatabaseFiles(context: Context): Boolean {
            INSTANCE?.close()
            INSTANCE = null
            return context.applicationContext.deleteDatabase(FILE_NAME)
        }
    }
}
