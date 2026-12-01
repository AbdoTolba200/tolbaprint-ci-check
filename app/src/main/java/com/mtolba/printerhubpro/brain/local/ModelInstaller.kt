package com.mtolba.printerhubpro.brain.local

import java.io.File
import java.io.IOException
import java.security.DigestInputStream
import java.security.MessageDigest

sealed interface InstallResult {
    /** This build has no model. Not an error: rules-only is a supported configuration. */
    object NotPackaged : InstallResult

    data class Installed(val file: File, val descriptor: ModelDescriptor, val copied: Boolean) : InstallResult

    data class Failure(val reason: FailReason, val detail: String) : InstallResult
}

/**
 * Copies the packaged model to app-private storage once and proves it with SHA-256.
 *
 * Fast path (every later start): the target exists, its length matches and a marker file written
 * after a verified copy names the same SHA-256 and size. The full hash is not recomputed on each
 * start (0.67 GB would cost seconds); [verifyFull] does it on demand.
 *
 * Blocking. Call from a background thread only.
 */
class ModelInstaller(
    private val location: ModelLocation,
    private val dir: File,
) {
    fun ensureInstalled(): InstallResult {
        val d = location.descriptor() ?: return InstallResult.NotPackaged
        try {
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
                return InstallResult.Failure(FailReason.COPY_FAILED, "cannot create model dir")
            }
            val target = File(dir, d.fileName)
            val marker = File(dir, d.fileName + ".ok")
            if (target.isFile && target.length() == d.sizeBytes && readMarker(marker) == markerText(d)) {
                return InstallResult.Installed(target, d, copied = false)
            }
            return copyAndVerify(d, target, marker)
        } catch (e: IOException) {
            return InstallResult.Failure(FailReason.COPY_FAILED, e.javaClass.simpleName)
        } catch (e: SecurityException) {
            return InstallResult.Failure(FailReason.COPY_FAILED, "SecurityException")
        }
    }

    /** Re-hashes the installed file. Use after a crash during load or from a diagnostics action. */
    fun verifyFull(): Boolean {
        val d = location.descriptor() ?: return false
        val target = File(dir, d.fileName)
        if (!target.isFile || target.length() != d.sizeBytes) return false
        return try {
            target.inputStream().use { sha256Hex(it) } == d.sha256
        } catch (e: IOException) {
            false
        }
    }

    private fun copyAndVerify(d: ModelDescriptor, target: File, marker: File): InstallResult {
        // Remove stale models and partials from older versions first so space is available.
        dir.listFiles()?.forEach { f ->
            if (f.name != target.name && (f.name.endsWith(".gguf") || f.name.endsWith(".part") || f.name.endsWith(".ok"))) {
                f.delete()
            }
        }
        marker.delete()
        target.delete()
        val needed = d.sizeBytes + SPACE_MARGIN
        if (dir.usableSpace < needed) {
            return InstallResult.Failure(FailReason.COPY_FAILED, "insufficient storage")
        }
        val part = File(dir, d.fileName + ".part")
        part.delete()
        val digest = MessageDigest.getInstance("SHA-256")
        var written = 0L
        location.open().use { raw ->
            DigestInputStream(raw, digest).use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(BUF)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        written += n
                    }
                    out.fd.sync()
                }
            }
        }
        val actual = hex(digest.digest())
        if (written != d.sizeBytes || actual != d.sha256) {
            part.delete()
            return InstallResult.Failure(FailReason.CHECKSUM_MISMATCH, "size or SHA-256 differs from manifest")
        }
        if (!part.renameTo(target)) {
            part.delete()
            return InstallResult.Failure(FailReason.COPY_FAILED, "rename failed")
        }
        marker.writeText(markerText(d))
        return InstallResult.Installed(target, d, copied = true)
    }

    private fun readMarker(f: File): String? = try {
        if (f.isFile) f.readText() else null
    } catch (e: IOException) {
        null
    }

    private fun markerText(d: ModelDescriptor) = d.sha256 + ":" + d.sizeBytes

    companion object {
        private const val BUF = 1 shl 20
        private const val SPACE_MARGIN = 64L * 1024 * 1024

        fun sha256Hex(input: java.io.InputStream): String {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(BUF)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
            return hex(md.digest())
        }

        private fun hex(b: ByteArray): String {
            val sb = StringBuilder(b.size * 2)
            for (x in b) sb.append(String.format("%02x", x))
            return sb.toString()
        }
    }
}
