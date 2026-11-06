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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: PrintJob)

    @Query("DELETE FROM print_jobs WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM print_jobs")
    suspend fun clearAll()
}
