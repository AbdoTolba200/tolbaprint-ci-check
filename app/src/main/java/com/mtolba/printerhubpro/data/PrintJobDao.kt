package com.mtolba.printerhubpro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mtolba.printerhubpro.model.PrintJob
import kotlinx.coroutines.flow.Flow

@Dao
interface PrintJobDao {
    @Query("SELECT * FROM print_jobs ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PrintJob>>

    @Query("SELECT * FROM print_jobs ORDER BY createdAt DESC")
    suspend fun getAllOnce(): List<PrintJob>

    @Query("SELECT * FROM print_jobs ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLastJob(): PrintJob?

    @Query("SELECT * FROM print_jobs WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PrintJob?

    // traceId is the app job id. Blank means none was assigned, so it never matches; the
    // column is not indexed, so this scans print_jobs.
    @Query("SELECT * FROM print_jobs WHERE traceId = :traceId AND traceId != '' ORDER BY createdAt DESC LIMIT 1")
    suspend fun findByTraceId(traceId: String): PrintJob?

    /**
     * 50.4: the newest job of this document kind on this printer that the printer CONFIRMED complete. Only
     * COMPLETED and SUCCESS count. SUBMITTED and UNKNOWN mean the bytes were sent without proof of output, so
     * they never qualify. A completion the app inferred (truthfulEstimate, e.g. a purged job) does not qualify either,
     * the same rule syncedPrinterJobState uses for lastSuccessAt. In full: status COMPLETED or SUCCESS,
     * truthfulEstimate 0 and statusSource PRINTER. JobTrackingEngine.apply maps a COMPLETED event to status SUCCESS and
     * sets completedAt in the same step, so a confirmed row carries both, and ordering by completedAt is sound.
     * The fields it carries are the settings sent, not what the printer used.
     */
    @Query(
        "SELECT * FROM print_jobs WHERE printerId = :printerId AND fileType = :fileType " +
            "AND status IN ('COMPLETED', 'SUCCESS') AND truthfulEstimate = 0 AND statusSource = 'PRINTER' ORDER BY completedAt DESC, createdAt DESC LIMIT 1"
    )
    suspend fun lastConfirmedJobFor(printerId: String, fileType: String): PrintJob?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: PrintJob)

    @Query("DELETE FROM print_jobs WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM print_jobs")
    suspend fun clearAll()

    /**
     * 20.2 retention. Only jobs that have finished are ever counted or deleted: a queued, spooling,
     * printing, submitted or pending job is never pruned however old it is.
     */
    @Query(
        "SELECT COUNT(*) FROM print_jobs WHERE createdAt < :cutoff " +
            "AND status IN ('COMPLETED', 'SUCCESS', 'FAILED', 'CANCELED', 'UNKNOWN')"
    )
    suspend fun countFinishedOlderThan(cutoff: Long): Int

    @Query(
        "DELETE FROM print_jobs WHERE createdAt < :cutoff " +
            "AND status IN ('COMPLETED', 'SUCCESS', 'FAILED', 'CANCELED', 'UNKNOWN')"
    )
    suspend fun deleteFinishedOlderThan(cutoff: Long): Int
}