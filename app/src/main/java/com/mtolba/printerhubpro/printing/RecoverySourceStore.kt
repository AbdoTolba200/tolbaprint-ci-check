package com.mtolba.printerhubpro.printing

import java.io.File

/**
 * 36.4: where the document of a journaled job came from, kept so a recovery part can be built from the same file.
 * File-backed, one line per job: key, path, display name, mime type, separated by tabs. Only what is safe to
 * replay is recorded (see [recordable]); a job with no record is refused by the part builder, never guessed.
 * Written, not compiled, not run.
 */
class RecoverySourceStore(private val file: File, private val maxEntries: Int = 200) {
    data class Source(val key: String, val path: String, val displayName: String, val mimeType: String)

    private val lock = Any()

    /** A source is recordable only when it is one plain file on disk, all pages, with no tab or line break in any field. */
    fun recordable(path: String?, displayName: String, mimeType: String, fileCount: Int, pageRange: String): Boolean =
        fileCount == 1 && !path.isNullOrBlank() && pageRange.isBlank() &&
            listOf(path, displayName, mimeType).none { it.contains('\t') || it.contains('\n') || it.contains('\r') }

    fun record(source: Source): Boolean = synchronized(lock) {
        if (source.key.isBlank() || source.key.contains('\t') || source.key.contains('\n')) return false
        val all = read().filterNot { it.key == source.key } + source
        val kept = all.takeLast(maxEntries)
        return runCatching {
            file.parentFile?.mkdirs()
            file.writeText(kept.joinToString("\n") { listOf(it.key, it.path, it.displayName, it.mimeType).joinToString("\t") } + "\n")
            true
        }.getOrDefault(false)
    }

    fun get(key: String): Source? = synchronized(lock) { read().lastOrNull { it.key == key } }

    private fun read(): List<Source> {
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines().mapNotNull { line ->
                val p = line.split('\t')
                if (p.size == 4 && p[0].isNotBlank()) Source(p[0], p[1], p[2], p[3]) else null
            }
        }.getOrDefault(emptyList())
    }
}

/**
 * 36.4: whether the units to resend can be one job: the same set of pages in every copy that has units. Pure.
 * pages are 1-based document pages (the journal's pageIndex + 1); copies is how many copies carry units.
 */
object RecoveryPartShape {
    data class Shape(val pages: List<Int>, val copies: Int) {
        /** "1-3,5" form; never empty. */
        val rangeText: String get() {
            val out = mutableListOf<String>()
            var start = pages.first(); var prev = start
            for (p in pages.drop(1)) {
                if (p == prev + 1) { prev = p; continue }
                out += if (start == prev) "$start" else "$start-$prev"
                start = p; prev = p
            }
            out += if (start == prev) "$start" else "$start-$prev"
            return out.joinToString(",")
        }
    }

    fun of(toResend: List<PrintRecoveryPlanner.UnitKey>): Shape? {
        if (toResend.isEmpty()) return null
        val perCopy = toResend.groupBy { it.copyIndex }.mapValues { (_, units) -> units.map { it.pageIndex + 1 }.toSortedSet().toList() }
        if (toResend.any { it.pageIndex < 0 }) return null
        if (toResend.groupBy { it.copyIndex to it.pageIndex }.any { it.value.size > 1 }) return null
        val first = perCopy.values.first()
        if (perCopy.values.any { it != first }) return null
        return Shape(first, perCopy.size)
    }
}
