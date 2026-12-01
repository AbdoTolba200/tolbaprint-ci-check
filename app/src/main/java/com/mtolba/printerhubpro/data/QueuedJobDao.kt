package com.mtolba.printerhubpro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mtolba.printerhubpro.model.QueuedPrintJobEntity

@Dao
interface QueuedJobDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: QueuedPrintJobEntity)

    @Query("DELETE FROM queued_print_jobs WHERE id = :id")
    suspend fun delete(id: String)

    /** Rows queued by an EARLIER process (enqueuedAt before this process started) are lost. */
    @Query("UPDATE queued_print_jobs SET state = 'LOST' WHERE state = 'WAITING' AND enqueuedAt < :processStartMs")
    suspend fun markStaleWaitingAsLost(processStartMs: Long): Int

    @Query("SELECT * FROM queued_print_jobs WHERE state = 'LOST' ORDER BY enqueuedAt ASC")
    suspend fun listLost(): List<QueuedPrintJobEntity>

    @Query("DELETE FROM queued_print_jobs WHERE state = 'LOST'")
    suspend fun dismissLost(): Int

    @Query("SELECT COUNT(*) FROM queued_print_jobs WHERE state = 'WAITING'")
    suspend fun waitingCount(): Int
}
