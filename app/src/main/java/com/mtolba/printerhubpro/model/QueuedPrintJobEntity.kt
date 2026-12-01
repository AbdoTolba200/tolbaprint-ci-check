package com.mtolba.printerhubpro.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * A print that had to WAIT for its printer's turn (spec 29/33). Metadata only: no document,
 * no payload, no PIN. A row is deleted as soon as the job gets its turn (the checkpoint journal
 * tracks it from then on) or is canceled. A row still WAITING after a restart means the app died
 * before anything was sent; it is flipped to LOST so the user can be told "nothing was printed,
 * please print again". state: WAITING | LOST.
 */
@Entity(
    tableName = "queued_print_jobs",
    indices = [Index("printerId")]
)
data class QueuedPrintJobEntity(
    @PrimaryKey val id: String,
    val submissionKey: String,
    val printerId: String,
    val kind: String,
    val enqueuedAt: Long,
    val state: String
)
