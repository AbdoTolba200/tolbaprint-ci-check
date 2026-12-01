package com.mtolba.printerhubpro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mtolba.printerhubpro.model.PrintDecisionRecordEntity

/**
 * Spec §29 decision trail. Insert and read only: there is deliberately no update or delete here, so a
 * recorded decision stays exactly as it was written.
 */
@Dao
interface PrintDecisionDao {

    @Insert
    suspend fun insert(record: PrintDecisionRecordEntity)

    @Query("SELECT * FROM print_decisions ORDER BY createdAt DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<PrintDecisionRecordEntity>

    @Query("SELECT * FROM print_decisions WHERE printerId = :printerId ORDER BY createdAt DESC LIMIT :limit")
    suspend fun forPrinter(printerId: String, limit: Int): List<PrintDecisionRecordEntity>

    @Query("SELECT COUNT(*) FROM print_decisions")
    suspend fun count(): Int
}
