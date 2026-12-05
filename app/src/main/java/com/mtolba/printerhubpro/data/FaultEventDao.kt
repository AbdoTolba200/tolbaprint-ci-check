package com.mtolba.printerhubpro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.mtolba.printerhubpro.model.FaultEventEntity
import kotlinx.coroutines.flow.Flow

/** One fault key on one printer, with how often it came back. Read by the insights screen. */
data class FaultRecurrence(
    val printerId: String,
    val faultKey: String,
    val occurrences: Int,
    val lastSeenAt: Long
)

/**
 * Read and write access to `fault_events`, the single store of fault events.
 *
 * An abstract class rather than an interface only because of [recordOpen]: Room runs a `@Transaction` method with a
 * body through the same transaction as the queries it calls, and an abstract class is the shape that is stable across
 * Room versions for that. Everything else is a plain query.
 *
 * The one rule that cannot be a constraint: "at most one open event per printer and fault key". SQLite has partial
 * indexes, Room has no annotation for them, so [recordOpen] enforces it inside one transaction.
 */
@Dao
abstract class FaultEventDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insert(event: FaultEventEntity)

    @Query(
        "SELECT * FROM fault_events WHERE printerId = :printerId AND faultKey = :faultKey " +
            "AND clearedAt IS NULL ORDER BY detectedAt DESC LIMIT 1"
    )
    abstract suspend fun findOpen(printerId: String, faultKey: String): FaultEventEntity?

    @Query("SELECT * FROM fault_events WHERE id = :id LIMIT 1")
    abstract suspend fun get(id: String): FaultEventEntity?

    /** The alerts screen: what is happening now and has not been dismissed. */
    @Query(
        "SELECT * FROM fault_events WHERE clearedAt IS NULL AND dismissedAt IS NULL " +
            "ORDER BY detectedAt DESC"
    )
    abstract fun observeActive(): Flow<List<FaultEventEntity>>

    /** The alerts screen for one printer, open or dismissed. */
    @Query(
        "SELECT * FROM fault_events WHERE printerId = :printerId AND clearedAt IS NULL " +
            "ORDER BY detectedAt DESC"
    )
    abstract fun observeOpenForPrinter(printerId: String): Flow<List<FaultEventEntity>>

    /** Error history: everything that ever happened on this printer, newest first. */
    @Query("SELECT * FROM fault_events WHERE printerId = :printerId ORDER BY detectedAt DESC LIMIT :limit")
    abstract suspend fun historyForPrinter(printerId: String, limit: Int = 200): List<FaultEventEntity>

    /** Insights: which faults come back, per printer. */
    @Query(
        "SELECT printerId, faultKey, COUNT(*) AS occurrences, MAX(detectedAt) AS lastSeenAt " +
            "FROM fault_events GROUP BY printerId, faultKey ORDER BY occurrences DESC LIMIT :limit"
    )
    abstract suspend fun recurrence(limit: Int = 50): List<FaultRecurrence>

    @Query("SELECT COUNT(*) FROM fault_events WHERE printerId = :printerId")
    abstract suspend fun countForPrinter(printerId: String): Int

    /** The rows retention is allowed to drop: the oldest events that are actually over. */
    @Query(
        "SELECT id FROM fault_events WHERE printerId = :printerId AND clearedAt IS NOT NULL " +
            "ORDER BY clearedAt ASC LIMIT :limit"
    )
    abstract suspend fun oldestCleared(printerId: String, limit: Int): List<String>

    @Query("DELETE FROM fault_events WHERE id IN (:ids)")
    abstract suspend fun deleteByIds(ids: List<String>)

    @Query("UPDATE fault_events SET clearedAt = :at, clearConfirmedBy = :confirmedBy WHERE id = :id")
    abstract suspend fun markCleared(id: String, at: Long, confirmedBy: String)

    @Query("UPDATE fault_events SET stage = :stage WHERE id = :id")
    abstract suspend fun setStage(id: String, stage: String)

    @Query("UPDATE fault_events SET attemptsJson = :attemptsJson WHERE id = :id")
    abstract suspend fun setAttempts(id: String, attemptsJson: String)

    @Query("UPDATE fault_events SET webStatus = :status, webSourceUrl = :sourceUrl WHERE id = :id")
    abstract suspend fun setWebResult(id: String, status: String, sourceUrl: String?)

    @Query("UPDATE fault_events SET dismissedAt = :at WHERE id = :id")
    abstract suspend fun dismiss(id: String, at: Long)

    @Query("UPDATE fault_events SET notifiedAt = :at WHERE id = :id")
    abstract suspend fun markNotified(id: String, at: Long)

    /** A newer snapshot of the same fault that is still happening: the details get fresher, the event does not restart. */
    @Query(
        "UPDATE fault_events SET snapshotJson = :snapshotJson, signalSource = :signalSource, alertKind = :alertKind " +
            "WHERE id = :id"
    )
    abstract suspend fun refreshSnapshot(id: String, snapshotJson: String, signalSource: String, alertKind: String)

    /**
     * The only way a fault event is opened.
     *
     * If this printer already has an open event for this fault key, the event is the same occurrence and its snapshot is
     * refreshed; the caller gets that event's id and no second row is written. Otherwise the event is inserted and
     * retention runs.
     *
     * Returns the id of the open event, which is [event]'s id when it was inserted.
     */
    @Transaction
    open suspend fun recordOpen(event: FaultEventEntity): String {
        val open = findOpen(event.printerId, event.faultKey)
        if (open != null) {
            refreshSnapshot(open.id, event.snapshotJson, event.signalSource, event.alertKind)
            return open.id
        }
        insert(event)
        prune(event.printerId)
        return event.id
    }

    /**
     * Keeps the printer at [FaultEventEntity.MAX_ROWS_PER_PRINTER] rows by dropping the oldest events that are over.
     * An open event is never a candidate: the query only returns rows with a clearedAt. When every row is open and the
     * printer is over the limit, nothing is dropped and the count is allowed to exceed it, because the alternative is
     * forgetting a fault that is still happening.
     */
    @Transaction
    open suspend fun prune(printerId: String) {
        val count = countForPrinter(printerId)
        val over = count - FaultEventEntity.MAX_ROWS_PER_PRINTER
        if (over <= 0) return
        val victims = oldestCleared(printerId, over)
        if (victims.isNotEmpty()) deleteByIds(victims)
    }
}
