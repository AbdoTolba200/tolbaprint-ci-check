package com.mtolba.printerhubpro.network

import java.io.File
import org.json.JSONObject

/**
 * Spec 34.19: the job sent to a replacement printer is linked to the original job, and the first printer's
 * record is never touched. Append-only: this store has no way to edit or delete a link. One JSON object per
 * line; a line that cannot be read is skipped.
 */
class ReplacementJobLinks(private val file: File) {
    data class Link(
        val atMs: Long,
        val originalJobId: String,
        val replacementJobId: String,
        val fromPrinterId: String,
        val toPrinterId: String
    )

    /** False for blank ids, a job linked to itself, or an I/O failure. Adding the same pair twice writes nothing. */
    @Synchronized fun add(link: Link): Boolean {
        if (link.originalJobId.isBlank() || link.replacementJobId.isBlank()) return false
        if (link.originalJobId == link.replacementJobId) return false
        if (all().any { it.originalJobId == link.originalJobId && it.replacementJobId == link.replacementJobId }) return true
        return runCatching {
            file.parentFile?.mkdirs()
            file.appendText(
                JSONObject()
                    .put("at", link.atMs)
                    .put("original", link.originalJobId)
                    .put("replacement", link.replacementJobId)
                    .put("from", link.fromPrinterId)
                    .put("to", link.toPrinterId)
                    .toString() + "\n"
            )
            true
        }.getOrDefault(false)
    }

    @Synchronized fun all(): List<Link> {
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines().mapNotNull { line ->
                runCatching {
                    val o = JSONObject(line)
                    Link(o.getLong("at"), o.getString("original"), o.getString("replacement"), o.optString("from"), o.optString("to"))
                }.getOrNull()
            }
        }.getOrDefault(emptyList())
    }

    @Synchronized fun forOriginal(originalJobId: String): List<Link> = all().filter { it.originalJobId == originalJobId }
}
