package com.mtolba.printerhubpro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mtolba.printerhubpro.model.DiagnosticRunEntity
import com.mtolba.printerhubpro.model.DiscoveryRecordEntity
import com.mtolba.printerhubpro.model.JobEventEntity
import com.mtolba.printerhubpro.model.SupplySnapshotEntity
import kotlinx.coroutines.flow.Flow

/**
 * Read/write access to the unified printer history tables added in DB v9:
 * job_events, supplies_history, diagnostics_history and discovery_history.
 * Rows are plain indexed columns (no foreign keys) so pruning stays trivial
 * and the v8 -> v9 migration only ever ADDS tables and indices.
 */
@Dao
interface HistoryDao {
    // ---- Job events ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertJobEvent(item: JobEventEntity)

    @Query("SELECT * FROM job_events ORDER BY createdAt DESC LIMIT 100")
    fun observeRecentJobEvents(): Flow<List<JobEventEntity>>

    @Query("SELECT * FROM job_events WHERE jobId = :jobId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun getJobEventsByJob(jobId: String, limit: Int): List<JobEventEntity>

    @Query(
        "SELECT job_events.* FROM job_events " +
            "INNER JOIN print_jobs ON print_jobs.id = job_events.jobId " +
            "WHERE print_jobs.printerId = :printerId " +
            "ORDER BY job_events.createdAt DESC LIMIT :limit"
    )
    suspend fun getJobEventsByPrinter(printerId: String, limit: Int): List<JobEventEntity>

    @Query("DELETE FROM job_events WHERE createdAt < :cutoff")
    suspend fun pruneJobEventsOlderThan(cutoff: Long)

    // ---- Supply snapshots ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSupplySnapshot(item: SupplySnapshotEntity)

    @Query("SELECT * FROM supplies_history ORDER BY recordedAt DESC LIMIT 100")
    fun observeRecentSupplySnapshots(): Flow<List<SupplySnapshotEntity>>

    @Query("SELECT * FROM supplies_history WHERE printerId = :printerId ORDER BY recordedAt DESC LIMIT :limit")
    suspend fun getSuppliesByPrinter(printerId: String, limit: Int): List<SupplySnapshotEntity>

    @Query("DELETE FROM supplies_history WHERE recordedAt < :cutoff")
    suspend fun pruneSupplySnapshotsOlderThan(cutoff: Long)

    // ---- Diagnostic runs ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDiagnosticRun(item: DiagnosticRunEntity)

    @Query("SELECT * FROM diagnostics_history ORDER BY ranAt DESC LIMIT 100")
    fun observeRecentDiagnosticRuns(): Flow<List<DiagnosticRunEntity>>

    @Query("SELECT * FROM diagnostics_history WHERE printerId = :printerId ORDER BY ranAt DESC LIMIT :limit")
    suspend fun getDiagnosticsByPrinter(printerId: String, limit: Int): List<DiagnosticRunEntity>

    @Query("DELETE FROM diagnostics_history WHERE ranAt < :cutoff")
    suspend fun pruneDiagnosticRunsOlderThan(cutoff: Long)

    // ---- Discovery records ----
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDiscoveryRecord(item: DiscoveryRecordEntity)

    @Query("SELECT * FROM discovery_history ORDER BY discoveredAt DESC LIMIT 100")
    fun observeRecentDiscoveryRecords(): Flow<List<DiscoveryRecordEntity>>

    @Query("SELECT * FROM discovery_history WHERE printerId = :printerId ORDER BY discoveredAt DESC LIMIT :limit")
    suspend fun getDiscoveriesByPrinter(printerId: String, limit: Int): List<DiscoveryRecordEntity>

    /** I-5 (spec §3): newest-first discovery history page for the bridge (bounded). */
    @Query("SELECT * FROM discovery_history ORDER BY discoveredAt DESC LIMIT :limit")
    suspend fun getRecentDiscoveryRecords(limit: Int): List<DiscoveryRecordEntity>

    @Query(
        "SELECT discoveredAt FROM discovery_history WHERE printerId = :printerId " +
            "ORDER BY discoveredAt DESC LIMIT 1"
    )
    suspend fun getLastDiscoveryAtForPrinter(printerId: String): Long?

    @Query("DELETE FROM discovery_history WHERE discoveredAt < :cutoff")
    suspend fun pruneDiscoveryRecordsOlderThan(cutoff: Long)
}
