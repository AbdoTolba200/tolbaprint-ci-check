package com.mtolba.printerhubpro.flutter

import com.mtolba.printerhubpro.printing.TraceIdRules
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 50.65: the first-page image of a job, kept under the job's trace id so it outlives the preview
 * session that rendered it.
 *
 * Storage: one file per job in [dir]: `<traceId>.png` for the image, `<traceId>.err` for the reason a
 * thumbnail could not be kept. Written to a temp name and renamed, so a half-written image is never read.
 *
 * Three answers on read, never collapsed: [Read.None] (this job never had one recorded), [Read.Saved],
 * [Read.Failed] (we tried and could not keep or read it, with the reason). If even the failure note cannot
 * be written, it is held in memory for the life of the process so the row still says "failed", not "none".
 */
class JobThumbnailStore(private val dir: File) {

    sealed class Read {
        object None : Read()
        class Saved(val bytes: ByteArray) : Read()
        class Failed(val reason: String) : Read()
    }

    private val memoryFailures = ConcurrentHashMap<String, String>()

    /** Returns failure instead of throwing; the caller must then call [recordFailure]. */
    fun save(traceId: String, png: ByteArray): Result<Unit> = runCatching {
        require(TraceIdRules.isValid(traceId)) { "INVALID_TRACE_ID" }
        require(png.isNotEmpty()) { "EMPTY_IMAGE" }
        check(dir.isDirectory || dir.mkdirs()) { "STORAGE_UNAVAILABLE" }
        val tmp = File(dir, "$traceId.png.tmp")
        tmp.writeBytes(png)
        val target = File(dir, "$traceId.png")
        check(tmp.renameTo(target)) { "RENAME_FAILED" }
        File(dir, "$traceId.err").delete()
        memoryFailures.remove(traceId)
        Unit
    }

    /** Records why this job has no kept thumbnail. Never throws. */
    fun recordFailure(traceId: String, reason: String) {
        val clean = reason.ifBlank { "UNKNOWN" }.take(200)
        if (!TraceIdRules.isValid(traceId)) return
        memoryFailures[traceId] = clean
        runCatching {
            if (dir.isDirectory || dir.mkdirs()) File(dir, "$traceId.err").writeText(clean)
        }
    }

    /** True when an image file exists for this job. Cheap: does not read the bytes. */
    fun hasImage(traceId: String): Boolean =
        TraceIdRules.isValid(traceId) && File(dir, "$traceId.png").exists()

    /** Removes everything kept for one job. Failure is returned, not swallowed. */
    fun delete(traceId: String): Result<Unit> = runCatching {
        require(TraceIdRules.isValid(traceId)) { "INVALID_TRACE_ID" }
        memoryFailures.remove(traceId)
        val failed = listOf("$traceId.png", "$traceId.err", "$traceId.png.tmp")
            .map { File(dir, it) }
            .filter { it.exists() && !it.delete() }
        check(failed.isEmpty()) { "DELETE_FAILED: " + failed.joinToString { it.name } }
    }

    /** Removes every kept thumbnail, including ones whose job row is already gone. Returns how many files went. */
    fun deleteAll(): Result<Int> = runCatching {
        memoryFailures.clear()
        val files = dir.listFiles().orEmpty()
        val failed = files.filter { !it.delete() }
        check(failed.isEmpty()) { "DELETE_FAILED: ${failed.size} of ${files.size} files" }
        files.size
    }

    fun read(traceId: String): Read {
        if (!TraceIdRules.isValid(traceId)) return Read.None
        val png = File(dir, "$traceId.png")
        if (png.exists()) {
            return try {
                val bytes = png.readBytes()
                if (bytes.isEmpty()) Read.Failed("EMPTY_FILE") else Read.Saved(bytes)
            } catch (e: Exception) {
                Read.Failed("READ_FAILED")
            }
        }
        val err = File(dir, "$traceId.err")
        if (err.exists()) {
            val text = runCatching { err.readText() }.getOrNull().orEmpty()
            return Read.Failed(text.ifBlank { "UNKNOWN" })
        }
        memoryFailures[traceId]?.let { return Read.Failed(it) }
        return Read.None
    }
}
