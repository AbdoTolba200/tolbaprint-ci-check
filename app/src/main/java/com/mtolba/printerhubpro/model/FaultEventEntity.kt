package com.mtolba.printerhubpro.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One fault the app saw on one printer, from the moment it was detected to the moment the printer itself confirmed it
 * was gone. This table is the single store of fault events: the alerts screen, the error history and the insights read
 * it, and the fault detector is its only writer.
 *
 * [faultKey] is what makes a recurrence a recurrence. It is built from the vendor, the model family, the match kind and
 * the matched value (a display message, a printed code or a light pattern), so the same fault on the same model lands
 * on the same key and does not open a second row. One open event per printer and key is enforced in
 * [com.mtolba.printerhubpro.data.FaultEventDao.recordOpen], because Room has no partial unique index.
 *
 * [clearedAt] is set only from the printer's own state, never because the user said it is fixed. [clearConfirmedBy]
 * records what confirmed it; it is never "user_said_so", because a user's word is not evidence that the paper jam is
 * gone, and an unconfirmed success is exactly the thing this app must not show.
 *
 * [snapshotJson] holds the technical detail the user is shown: raw IPP reasons, SNMP alert codes, the display text, the
 * light pattern. Printer data only. No user data goes in this table, and nothing here syncs anywhere.
 *
 * [attemptsJson] is an ordered JSON array of what was offered and what happened:
 * `[{"stepRef":"...","source":"vendor_doc|web_unconfirmed","outcome":"worked|did_not_work|skipped","at":0}]`.
 * Attempts are a column rather than a child table so the whole design stays one table.
 *
 * Retention is [MAX_ROWS_PER_PRINTER] rows per printer, pruned oldest-cleared-first by the DAO. An open event is never
 * pruned: losing the fault that is happening right now is worse than losing an old one.
 */
@Entity(
    tableName = "fault_events",
    indices = [
        Index(value = ["printerId", "detectedAt"]),
        Index(value = ["printerId", "clearedAt"]),
        Index(value = ["faultKey"])
    ]
)
data class FaultEventEntity(
    @PrimaryKey val id: String,
    /** The printer this happened on, in the same id space as the printers table. */
    val printerId: String,
    /** Stable key of the fault: vendor + model family + match kind + matched value. Dedupes recurrences. */
    val faultKey: String,
    /** Coarse kind the notification gate reads (offline, paper_out, toner_low, ...). Extendable without a migration. */
    val alertKind: String,
    /** Epoch millis of the first detection of this occurrence. */
    val detectedAt: Long,
    /** Epoch millis when the printer's own state confirmed the fault was gone. Null while it is still happening. */
    val clearedAt: Long? = null,
    /** What confirmed the clear: printer_state. Never the user saying so. */
    val clearConfirmedBy: String? = null,
    /** Where the signal came from: ipp_state_reasons, snmp_alert, display_message, printed_code, light_pattern. */
    val signalSource: String,
    /** The technical snapshot shown to the user. Printer data only. */
    val snapshotJson: String,
    /** Vendor of the printer, when it is known. */
    val vendor: String? = null,
    /** Model family the fault was matched against, when it is known. */
    val modelFamily: String? = null,
    /** The fault key of the vendor error-code database record that matched, or null when nothing matched. */
    val dbRecordRef: String? = null,
    /** What the app decided to do: guide_fix, order_supplies, replace_supplies, wait, service, refuse. */
    val appAction: String? = null,
    /** Where the escalation stands: see [Stage]. */
    val stage: String,
    /** Ordered JSON array of attempts. Never null; "[]" is "nothing tried yet". */
    val attemptsJson: String = "[]",
    /** Status of the web lookup when the escalation reached it: see [com.mtolba.printerhubpro.faults.web.WebFixStatus]. */
    val webStatus: String? = null,
    /** The page a web fix came from. Only set when [webStatus] is "found". */
    val webSourceUrl: String? = null,
    /** Epoch millis when the user dismissed the alert. The event stays in history. */
    val dismissedAt: Long? = null,
    /** Epoch millis when the notification gate fired for this event. */
    val notifiedAt: Long? = null
) {
    /** The stages of the escalation, in the order the flow walks them. */
    object Stage {
        const val DB_STEPS = "db_steps"
        const val OTHER_CANDIDATES = "other_candidates"
        const val WEB = "web"
        const val HANDOFF = "handoff"
        const val RESOLVED = "resolved"
    }

    /** Where a step that was offered came from. A web step is never labelled as a database step. */
    object Source {
        const val VENDOR_DOC = "vendor_doc"
        const val WEB_UNCONFIRMED = "web_unconfirmed"
    }

    companion object {
        /** Rows kept per printer. The oldest cleared events go first; an open event is never pruned. */
        const val MAX_ROWS_PER_PRINTER = 500
    }
}
