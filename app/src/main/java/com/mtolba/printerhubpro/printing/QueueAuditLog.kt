package com.mtolba.printerhubpro.printing

import java.io.File
import org.json.JSONObject

/**
 * Spec 33.6: where the queue's audit entries are kept after [PrintQueueHealth.audit] has computed
 * them. The entries used to be returned and dropped; this keeps them across a process restart.
 *
 * Append-only: nothing here edits or deletes an entry, except the oldest ones falling off when the
 * file passes its cap, which is stated by the cap and not hidden.
 */
interface QueueAuditStore {
    fun append(entries: List<PrintQueueHealth.AuditEntry>): Boolean
    fun load(): List<PrintQueueHealth.AuditEntry>
}

class InMemoryQueueAuditStore : QueueAuditStore {
    private val items = mutableListOf<PrintQueueHealth.AuditEntry>()
    @Synchronized override fun append(entries: List<PrintQueueHealth.AuditEntry>): Boolean { items += entries; return true }
    @Synchronized override fun load(): List<PrintQueueHealth.AuditEntry> = items.toList()
}

/** One JSON object per line. A line that cannot be read is skipped, never fatal to printing. */
class FileQueueAuditStore(private val file: File, private val maxEntries: Int = 2000) : QueueAuditStore {
    @Synchronized override fun append(entries: List<PrintQueueHealth.AuditEntry>): Boolean {
        if (entries.isEmpty()) return true
        return runCatching {
            file.parentFile?.mkdirs()
            file.appendText(entries.joinToString("") { toLine(it) + "\n" })
            val lines = file.readLines()
            if (lines.size > maxEntries) file.writeText(lines.takeLast(maxEntries).joinToString("") { it + "\n" })
            true
        }.getOrDefault(false)
    }

    @Synchronized override fun load(): List<PrintQueueHealth.AuditEntry> {
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines().mapNotNull { line ->
                runCatching {
                    val o = JSONObject(line)
                    PrintQueueHealth.AuditEntry(o.getLong("at"), o.getString("job"), o.getString("kind"), o.optString("detail"))
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    private fun toLine(e: PrintQueueHealth.AuditEntry): String =
        JSONObject().put("at", e.atMs).put("job", e.jobId).put("kind", e.kind).put("detail", e.detail).toString()
}

object QueueAudit {
    /** 33.6: an automatic decision (printer choice, switch, recovery target) as an audit entry. */
    fun decision(atMs: Long, jobId: String, plan: PrintOrchestrator.Plan): PrintQueueHealth.AuditEntry =
        PrintQueueHealth.AuditEntry(
            atMs, jobId, "DECISION",
            "selection=${plan.selection} chosen=${plan.decision.chosenPrinterId ?: "none"} auto=${plan.canSwitchAutomatically}"
        )

    fun recovery(atMs: Long, jobId: String, plan: PrintRecoveryPlanner.Plan): PrintQueueHealth.AuditEntry =
        PrintQueueHealth.AuditEntry(
            atMs, jobId, "RECOVERY",
            "target=${plan.targetPrinterId ?: "none"} resend=${plan.toResend.size} unknown=${plan.unknown.size} " +
                "needsApproval=${plan.needsUserApproval} auto=${plan.autoContinueAllowed}"
        )
}
