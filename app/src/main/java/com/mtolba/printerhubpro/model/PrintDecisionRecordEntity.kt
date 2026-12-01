package com.mtolba.printerhubpro.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Spec §29: the decision a job was printed under, kept as history.
 *
 * Written once: a row is inserted when a decision is recorded and never rewritten, so a past decision
 * cannot be made to look better after the fact. The one write after that insert is [submissionKey] going
 * from NULL to a value, exactly once, when the submission this decision belongs to really goes out. The
 * JSON columns hold the inputs that produced the decision (document needs, printer facts with source and
 * age) and the decision itself.
 */
@Entity(
    tableName = "print_decisions",
    indices = [Index("printerId"), Index("createdAt")]
)
data class PrintDecisionRecordEntity(
    @PrimaryKey val id: String,
    val printerId: String,
    val printerName: String,
    val createdAt: Long,
    /** Journal key of the submission this decision belongs to, when it was submitted. */
    val submissionKey: String?,
    val needsJson: String,
    val decisionJson: String,
    val confidence: String,
    /** Bumped when the JSON shape changes, so old rows stay readable as they were written. */
    val schemaVersion: Int = 1
)
