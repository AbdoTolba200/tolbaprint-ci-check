package com.mtolba.printerhubpro.network

import java.io.File
import org.json.JSONObject

/**
 * Spec 34.19: the job sent to a replacement printer is linked to the original job, and the first printer's
 * record is never touched. Append-only: this store has no way to edit or delete a link. One JSON object per
 * line.
 *
 * This store is not a duplicate gate and must not be used as one. A line that cannot be read is counted and
 * reported rather than dropped in silence, a file that cannot be read at all is a different answer from a
 * file with no links in it, and a write whose duplicate check was blind says so. The duplicate check for a
 * job is the job's own submission key; this file is the record of what was linked, kept because it is
 * append-only, and nothing downstream may read "not in this list" as "no such job".
 *
 * The three-state shape here matches the rest of the app's failure reporting - health()'s failure branch,
 * ArpTableReader's readable=false with a reason, SnmpV3Client's reason field, scanPlan's named engine errors.
 */
class ReplacementJobLinks(private val file: File) {
    data class Link(
        val atMs: Long,
        val originalJobId: String,
        val replacementJobId: String,
        val fromPrinterId: String,
        val toPrinterId: String
    )

    /**
     * What one read found.
     *
     * [unreadable] is non-blank when the file exists but could not be read. [links] is then empty because
     * nothing was read, not because there are no links, and [complete] is false so a reader can tell the
     * two apart.
     *
     * [skippedLines] counts lines that were not a link. The good ones still come back: a half-readable
     * file is reported as half-readable rather than as shorter.
     *
     * [dedupeBlind] is true when this process appended a link without being able to read the file first,
     * so a duplicate may now be in it. A reader must not treat the list as proof that a job was never
     * linked.
     */
    data class Read(
        val links: List<Link>,
        val unreadable: String = "",
        val skippedLines: Int = 0,
        val dedupeBlind: Boolean = false
    ) {
        /** True only when the file was read and every non-blank line in it was a link. */
        val complete: Boolean get() = unreadable.isBlank() && skippedLines == 0
    }

    /** What an append did. [Appended] is the only state in which the link is on disk and was checked. */
    sealed class Append {
        object Appended : Append()
        /** The same pair is already recorded; nothing was written, and that is the intended answer. */
        object Duplicate : Append()
        /** Blank ids or a job linked to itself: nothing was written. */
        data class Refused(val reason: String) : Append()
        /** The write itself failed; the link is NOT on disk. */
        data class Failed(val reason: String) : Append()
        /**
         * The link is on disk, but the file could not be read first, so the duplicate check was blind and
         * this pair may already have been recorded.
         */
        data class AppendedBlind(val reason: String) : Append()
    }

    /**
     * Appends that happened without a readable file to check against, for the lifetime of this instance.
     * Internal so the flag it produces can be tested: a plain file cannot be made to fail a read and
     * succeed a write on demand, so the counter is the seam.
     */
    @Volatile internal var blindAppends = 0

    /**
     * False for blank ids, a job linked to itself, or an I/O failure. Adding the same pair twice writes
     * nothing and is not an error. The lossy form of [append]: it cannot say whether the write was checked
     * or blind, so a caller that records the outcome uses [append].
     */
    @Synchronized fun add(link: Link): Boolean = when (append(link)) {
        Append.Appended, Append.Duplicate, is Append.AppendedBlind -> true
        is Append.Refused, is Append.Failed -> false
    }

    /** Appends one link, or says why it did not. */
    @Synchronized fun append(link: Link): Append {
        if (link.originalJobId.isBlank() || link.replacementJobId.isBlank()) return Append.Refused("ID_REQUIRED")
        if (link.originalJobId == link.replacementJobId) return Append.Refused("SELF_LINK")
        val existing = read()
        if (existing.links.any { it.originalJobId == link.originalJobId && it.replacementJobId == link.replacementJobId }) {
            return Append.Duplicate
        }
        val written = runCatching {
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
        }
        val failure = written.exceptionOrNull()?.let { error ->
            error.message.orEmpty().ifBlank { error.javaClass.simpleName }
        }
        val outcome = outcomeOf(existing, failure)
        if (outcome is Append.AppendedBlind) {
            // The record is worth more than the duplicate: the link is written, and the fact that it was
            // written unchecked is carried so nothing downstream trusts this list as a duplicate gate.
            blindAppends += 1
        }
        return outcome
    }

    companion object {
        /**
         * The one decision that turns a read and a write into an outcome, kept pure so the blind case is
         * testable without a file whose read fails and whose write succeeds - a state a plain file cannot
         * be put into on demand.
         */
        internal fun outcomeOf(existing: Read, writeFailure: String?): Append = when {
            writeFailure != null -> Append.Failed(writeFailure)
            existing.unreadable.isNotBlank() -> Append.AppendedBlind(existing.unreadable)
            else -> Append.Appended
        }
    }

    /** The full answer, including why a link is missing or why the list may be incomplete. */
    @Synchronized fun read(): Read {
        val blind = blindAppends > 0
        if (!file.exists()) return Read(emptyList(), dedupeBlind = blind)
        val text = runCatching { file.readText() }.getOrElse { error ->
            return Read(
                emptyList(),
                unreadable = error.message.orEmpty().ifBlank { error.javaClass.simpleName },
                dedupeBlind = blind
            )
        }
        var skipped = 0
        val links = mutableListOf<Link>()
        for (line in text.lineSequence()) {
            // The writer ends every record with a newline, so the last line is empty on every healthy
            // file; an empty line is not a corrupt one.
            if (line.isBlank()) continue
            val link = runCatching {
                val o = JSONObject(line)
                Link(o.getLong("at"), o.getString("original"), o.getString("replacement"), o.optString("from"), o.optString("to"))
            }.getOrNull()
            if (link == null) skipped += 1 else links.add(link)
        }
        return Read(links, skippedLines = skipped, dedupeBlind = blind)
    }

    /** The lossy form of [read]: a list, with no way to say it could not be read. */
    @Synchronized fun all(): List<Link> = read().links

    @Synchronized fun forOriginal(originalJobId: String): List<Link> = all().filter { it.originalJobId == originalJobId }
}
