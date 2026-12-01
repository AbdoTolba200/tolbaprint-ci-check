package com.mtolba.printerhubpro.brain

import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * Names a scan from what it is and when it was made: `Scan_photo_2026-12-01_001.jpg`.
 *
 * Same shape the rules provider answers for [BrainRequest.NameScan], kept here as plain functions
 * so a scan that runs on the main thread (the camera) can be named without a coroutine, a router
 * call or a printer. Pure apart from reading a directory listing: no Android, no model, no network.
 *
 * Only the file name is produced. Nothing here reads or stores the document.
 */
object ScanNaming {
    const val PREFIX = "Scan"
    const val MAX_SEQUENCE = 999

    /** The kind of a scan, from the format the scanner produced. */
    fun kindFor(format: FileFormat): DocKind = RulesProvider.kindOf(format)

    /** `Scan_<kind>_<yyyy-MM-dd>_<nnn>.<ext>`, the same text [RulesProvider] answers for NAME_SCAN. */
    fun name(kind: DocKind, year: Int, month: Int, day: Int, sequence: Int, extension: String): String {
        val y = year.coerceIn(2000, 2999)
        val m = month.coerceIn(1, 12)
        val d = day.coerceIn(1, 31)
        val n = sequence.coerceIn(0, MAX_SEQUENCE)
        return "%s_%s_%04d-%02d-%02d_%03d.%s".format(
            Locale.ROOT,
            PREFIX,
            kind.name.lowercase(Locale.ROOT),
            y, m, d, n,
            safeExtension(extension)
        )
    }

    /**
     * The first name for today that no file in [existing] uses, comparing without case so a name is
     * never reused on a file system that ignores case. Falls back to the timestamp when every
     * sequence number for today is taken, which keeps a scan from ever overwriting another.
     */
    fun next(existing: Set<String>, kind: DocKind, atMs: Long, extension: String): String {
        val (year, month, day) = dateOf(atMs)
        val taken = existing.mapTo(HashSet(existing.size)) { it.lowercase(Locale.ROOT) }
        for (sequence in 1..MAX_SEQUENCE) {
            val candidate = name(kind, year, month, day, sequence, extension)
            if (candidate.lowercase(Locale.ROOT) !in taken) return candidate
        }
        return "%s_%s_%d.%s".format(
            Locale.ROOT, PREFIX, kind.name.lowercase(Locale.ROOT), atMs, safeExtension(extension)
        )
    }

    /** Same, from the directory the scan will be written to. A missing directory counts as empty. */
    fun next(dir: File?, kind: DocKind, atMs: Long, extension: String): String =
        next(dir?.list()?.toSet() ?: emptySet(), kind, atMs, extension)

    /**
     * Renames a scan the scanner has just written to the rules' name, in the same directory, and
     * returns the new path. Naming is cosmetic, so anything unexpected (no path, no file, no usable
     * extension, a refused rename) keeps the original path and the scan still succeeds.
     */
    fun renameScanned(outputPath: String): String {
        if (outputPath.isBlank()) return outputPath
        val source = try {
            File(outputPath)
        } catch (e: RuntimeException) {
            return outputPath
        }
        if (!source.isFile) return outputPath
        val extension = FileKindReader.extensionOf(source.name)
        if (extension.isEmpty()) return outputPath
        val dir = source.parentFile ?: return outputPath
        val target = File(dir, next(dir, kindFor(FileKindReader.formatOfToken(extension)), System.currentTimeMillis(), extension))
        return try {
            if (target.exists()) outputPath else if (source.renameTo(target)) target.absolutePath else outputPath
        } catch (e: RuntimeException) {
            outputPath
        }
    }

    /** The last segment of a path, or "" when there is none. What the UI shows as the scan's name. */
    fun fileNameOf(path: String?): String {
        val trimmed = path?.trim() ?: return ""
        if (trimmed.isEmpty()) return ""
        return trimmed.substringAfterLast('/').substringAfterLast('\\')
    }

    /** Local year, month (1-12) and day of month for [atMs]. */
    fun dateOf(atMs: Long): Triple<Int, Int, Int> {
        val c = Calendar.getInstance()
        c.timeInMillis = atMs
        return Triple(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    /** The extension is a constant at every call site; this only keeps a bad one out of the name. */
    private fun safeExtension(raw: String): String {
        val cleaned = raw.trim().lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        return cleaned.take(5).ifEmpty { "bin" }
    }
}
