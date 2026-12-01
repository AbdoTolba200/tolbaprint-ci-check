package com.mtolba.printerhubpro.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.mtolba.printerhubpro.model.PrintDecisionRecordEntity

/**
 * Spec §29 decision trail. Insert and read only for the decision itself: no delete, and the one update
 * 7f adds touches `submissionKey` alone, so what a decision said stays exactly as it was written.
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

    /**
     * 7f: the decisions a submission could belong to: this printer's rows with no submission yet.
     * Bounded, because the choice is always the newest, never a scan of the whole history.
     */
    @Query("SELECT * FROM print_decisions WHERE printerId = :printerId AND submissionKey IS NULL ORDER BY createdAt DESC LIMIT 20")
    suspend fun unstampedForPrinter(printerId: String): List<PrintDecisionRecordEntity>

    /**
     * 7f: links a recorded decision to the submission that really happened. Update only, and only that
     * column: there is no insert here, so a submission can never create a decision it was not given, and
     * the `IS NULL` guard means an existing link can never be moved to a different submission.
     */
    @Query("UPDATE print_decisions SET submissionKey = :submissionKey WHERE id = :id AND submissionKey IS NULL")
    suspend fun stampSubmissionKey(id: String, submissionKey: String): Int

    /**
     * 7f: the decisions a submission could belong to: this printer's rows with no submission yet.
     * Bounded because the choice is always the newest, never a scan of the whole history.
     */
    @Query("SELECT * FROM print_decisions WHERE printerId = :printerId AND submittedAt IS NULL ORDER BY createdAt DESC LIMIT 20")
    suspend fun unstampedForPrinter(printerId: String): List<PrintDecisionRecordEntity>

    /**
     * 7f: links a recorded decision to the submission that really happened. Update only: there is no
     * insert here, so a submission can never create a decision it was never given.
     */
    @Query("UPDATE print_decisions SET submissionKey = :submissionKey, submittedAt = :submittedAt WHERE id = :id")
    suspend fun stampById(id: String, submissionKey: String, submittedAt: Long): Int
}
