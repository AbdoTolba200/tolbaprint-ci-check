package com.mtolba.printerhubpro.office

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Reads the parts of an Office Open XML package this renderer needs, and refuses a package that
 * would cost more to expand than the phone can pay for.
 *
 * Every bound here is enforced while reading, never trusted from the file: a zip header can claim
 * any size it likes, so the limit is counted on the bytes actually produced. The refusals are
 * separate codes because they mean different things to the person holding the phone, and a refusal
 * is never allowed to look like an empty document.
 *
 * On skipping parts, which is where a bomb would otherwise hide: `ZipInputStream.getNextEntry()`
 * does not seek past the entry it is leaving, it inflates the rest of it and throws the bytes away.
 * Measured on this JDK, advancing past an unread entry costs time proportional to its uncompressed
 * size, about a gigabyte a second: 25 MB took 28 ms, 50 MB 52 ms, 100 MB 105 ms, 200 MB 222 ms. A
 * package that holds a bomb in a part nobody wants would therefore burn that work with nothing
 * counting it, which is why [read] reads every entry it passes, wanted or not, under the same
 * budgets. [readFile] does not have that problem: indexed access seeks to the entries it wants and
 * never opens the others, so the integration seam should use it whenever it has a file.
 *
 * The two budgets are not the same budget. A part this reader keeps is held in memory and is capped
 * per part at [MAX_ENTRY_BYTES]; a part it only passes through is work, not memory, and is capped
 * only by the shared [MAX_TOTAL_BYTES] and [MAX_EXPANSION]. A twelve megabyte image in a part
 * nobody asked for is a normal Word file, not an attack, so no per-part cap applies to it: the work
 * it costs is counted against the same total as everything else, and a part that eats the whole
 * total refuses the document rather than starving a part that was actually wanted.
 *
 * No XML parser is involved anywhere in this package. Parts are scanned by [XmlTags], which has no
 * DTD support at all, so there is nothing for an external entity to resolve and no expansion to
 * trigger. That is a property of the design, not a setting somebody can flip back.
 */
internal object OfficePackage {

    /** A real document has a few dozen parts; anything past this is not a document. */
    const val MAX_ENTRIES = 512

    /** One part we keep, expanded. The largest real `word/document.xml` seen in a 200-page report is far under this. */
    const val MAX_ENTRY_BYTES = 8 * 1024 * 1024

    /** All wanted parts together, expanded. */
    const val MAX_TOTAL_BYTES = 24 * 1024 * 1024

    /** Expansion over the compressed size, checked only once past [RATIO_FLOOR_BYTES]. */
    const val MAX_EXPANSION = 200L

    /**
     * The largest file this reader will look at, before any part is opened. The integration seam
     * should refuse anything larger before calling in, so a phone never buffers a file it cannot
     * use; the check below makes that true even when a caller forgets.
     */
    const val MAX_FILE_BYTES = 32 * 1024 * 1024

    private const val RATIO_FLOOR_BYTES = 1_048_576L

    sealed class Result {
        data class Ok(val entries: Map<String, ByteArray>) : Result()
        data class Refused(val code: String, val detail: String) : Result()
    }

    /**
     * Reads from bytes, passing every entry under the budgets whether it is wanted or not. Use this
     * when the file arrived as bytes; use [readFile] when there is a file on disk.
     */
    fun read(bytes: ByteArray, wanted: Set<String>): Result {
        if (bytes.size > MAX_FILE_BYTES) {
            return Result.Refused(
                "FILE_TOO_LARGE",
                "${bytes.size} bytes, and the limit is $MAX_FILE_BYTES"
            )
        }
        if (bytes.isEmpty()) {
            return Result.Refused("PACKAGE_EMPTY", "the file has no bytes at all")
        }
        val found = LinkedHashMap<String, ByteArray>()
        val counter = Counter()
        var entries = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries++
                    if (entries > MAX_ENTRIES) {
                        return Result.Refused(
                            "PACKAGE_TOO_MANY_PARTS",
                            "$entries parts, and the limit is $MAX_ENTRIES"
                        )
                    }
                    if (entry.isDirectory) continue
                    val keep = entry.name in wanted
                    val sink = if (keep) ByteArrayOutputStream() else null
                    val refusal = copy(zip, entry.name, bytes.size.toLong(), counter, sink, keep)
                    if (refusal != null) return refusal
                    if (sink != null) found[entry.name] = sink.toByteArray()
                }
            }
        } catch (e: Exception) {
            return Result.Refused("PACKAGE_UNREADABLE", e.javaClass.simpleName)
        }
        return finish(found, entries, wanted)
    }

    /**
     * Reads from a file through indexed access, which seeks to the entries it wants and never
     * inflates the others. Same bounds on everything it does read.
     */
    fun readFile(file: File, wanted: Set<String>): Result {
        if (!file.isFile) return Result.Refused("PACKAGE_NO_FILE", "no file at ${file.name}")
        if (file.length() > MAX_FILE_BYTES) {
            return Result.Refused(
                "FILE_TOO_LARGE",
                "${file.length()} bytes, and the limit is $MAX_FILE_BYTES"
            )
        }
        val found = LinkedHashMap<String, ByteArray>()
        val counter = Counter()
        var entries = 0
        try {
            ZipFile(file).use { zip ->
                val names = zip.entries()
                while (names.hasMoreElements()) {
                    val entry = names.nextElement()
                    entries++
                    if (entries > MAX_ENTRIES) {
                        return Result.Refused(
                            "PACKAGE_TOO_MANY_PARTS",
                            "$entries parts, and the limit is $MAX_ENTRIES"
                        )
                    }
                    // Not opened, not inflated: the index gives this entry's stream on demand only.
                    if (entry.isDirectory || entry.name !in wanted) continue
                    val sink = ByteArrayOutputStream()
                    zip.getInputStream(entry).use { input ->
                        val refusal = copy(input, entry.name, file.length(), counter, sink, true)
                        if (refusal != null) return refusal
                    }
                    found[entry.name] = sink.toByteArray()
                }
            }
        } catch (e: Exception) {
            return Result.Refused("PACKAGE_UNREADABLE", e.javaClass.simpleName)
        }
        return finish(found, entries, wanted)
    }

    private fun finish(found: Map<String, ByteArray>, entries: Int, wanted: Set<String>): Result {
        if (entries == 0) {
            return Result.Refused("PACKAGE_UNREADABLE", "no zip entries could be read")
        }
        if (found.isEmpty()) {
            return Result.Refused("PACKAGE_HAS_NO_WANTED_PART", "none of $wanted was present")
        }
        return Result.Ok(found)
    }

    private class Counter {
        var total = 0L
    }

    /**
     * Reads one entry to its end under the budgets, keeping the bytes only when [sink] is not null.
     * Passing an unwanted entry through here is what makes a bomb in it cost the same budget as a
     * bomb in a part we asked for.
     */
    private fun copy(
        input: InputStream,
        name: String,
        compressedSize: Long,
        counter: Counter,
        sink: ByteArrayOutputStream?,
        retained: Boolean
    ): Result.Refused? {
        val buffer = ByteArray(16 * 1024)
        var partBytes = 0L
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            partBytes += read
            counter.total += read
            // A retained part also has its own per-part bound. A drained part has none: its size is
            // work, and the total below is what bounds work, so a large image this reader does not
            // need cannot refuse the document by itself.
            if (retained && partBytes > MAX_ENTRY_BYTES) {
                return Result.Refused("PART_TOO_LARGE", "$name expands past $MAX_ENTRY_BYTES bytes")
            }
            if (counter.total > MAX_TOTAL_BYTES) {
                return Result.Refused(
                    "PACKAGE_EXPANDS_TOO_FAR",
                    "the parts expand past $MAX_TOTAL_BYTES bytes"
                )
            }
            if (counter.total > RATIO_FLOOR_BYTES && counter.total > compressedSize * MAX_EXPANSION) {
                return Result.Refused(
                    "PACKAGE_EXPANSION_RATIO",
                    "${counter.total} bytes from $compressedSize compressed, past ${MAX_EXPANSION}x"
                )
            }
            sink?.write(buffer, 0, read)
        }
        return null
    }
}
