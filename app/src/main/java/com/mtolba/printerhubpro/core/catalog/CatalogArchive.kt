package com.mtolba.printerhubpro.core.catalog

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/**
 * Verifies and unpacks tolbaprint-catalog.zip. Nothing reaches the live folder unless the zip hash, every entry
 * name and every entry hash match MANIFEST.sha256. Verification catches corruption and truncation; it does not
 * protect against a compromised repository, because the zip and the manifest come from the same place.
 */
internal object CatalogArchive {
    const val ZIP_NAME = "tolbaprint-catalog.zip"
    const val PREFIX = "catalog/"
    const val IN_ZIP_MANIFEST = "MANIFEST.sha256"
    const val MAX_ZIP_BYTES = 2 * 1024 * 1024
    const val MAX_MANIFEST_BYTES = 64 * 1024
    private const val MAX_ENTRIES = 300
    private const val MAX_UNPACKED = 32L * 1024 * 1024

    class Rejected(message: String) : Exception(message)

    fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** "<64 hex>  <path>" per line. Null when any non-blank line is malformed or a path repeats. */
    fun parseManifest(text: String): Map<String, String>? {
        val out = LinkedHashMap<String, String>()
        for (line in text.lines()) {
            if (line.isBlank()) continue
            val m = Regex("^([0-9a-fA-F]{64}) [ *](.+)$").matchEntire(line.trim()) ?: return null
            if (out.put(m.groupValues[2].trim(), m.groupValues[1].lowercase()) != null) return null
        }
        return out.ifEmpty { null }
    }

    /** True for a relative path with no way out of the target folder. */
    fun safeRelative(rel: String): Boolean =
        rel.isNotEmpty() && !rel.startsWith("/") && !rel.contains('\\') && !rel.contains(':') &&
            rel.split('/').none { it.isEmpty() || it == "." || it == ".." }

    /**
     * Unpacks into a fresh folder under [workDir] after every check passes and returns it. Throws [Rejected]
     * (and removes the folder) on any failure. The live folder is not touched.
     */
    fun stage(zip: ByteArray, manifestText: String, workDir: File, stamp: Long): File {
        val manifest = parseManifest(manifestText) ?: throw Rejected("manifest unreadable")
        val zipHash = manifest[ZIP_NAME] ?: throw Rejected("manifest has no line for the zip")
        if (zipHash != sha256(zip)) throw Rejected("zip hash mismatch")
        val staged = File(workDir, "incoming-$stamp")
        staged.deleteRecursively()
        try {
            if (!staged.mkdirs()) throw Rejected("cannot create staging folder")
            val root = staged.canonicalFile
            val seen = HashSet<String>()
            var total = 0L
            ZipInputStream(ByteArrayInputStream(zip)).use { zis ->
                var count = 0
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) continue
                    if (++count > MAX_ENTRIES) throw Rejected("too many entries")
                    if (!entry.name.startsWith(PREFIX)) throw Rejected("entry outside catalog/")
                    val rel = entry.name.removePrefix(PREFIX)
                    if (!safeRelative(rel)) throw Rejected("unsafe entry path")
                    // The published zip carries its own copy of the manifest, which cannot list itself. Ignored: the
                    // manifest that counts is the one downloaded next to the zip.
                    if (rel == IN_ZIP_MANIFEST) continue
                    val want = manifest[rel] ?: throw Rejected("entry not in manifest")
                    if (!seen.add(rel)) throw Rejected("duplicate entry")
                    val buf = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(16 * 1024)
                    while (true) {
                        val n = zis.read(chunk)
                        if (n < 0) break
                        total += n
                        if (total > MAX_UNPACKED) throw Rejected("unpacked size too large")
                        buf.write(chunk, 0, n)
                    }
                    val bytes = buf.toByteArray()
                    if (sha256(bytes) != want) throw Rejected("entry hash mismatch")
                    val target = File(root, rel).canonicalFile
                    if (!target.path.startsWith(root.path + File.separator)) throw Rejected("path escapes folder")
                    target.parentFile?.mkdirs()
                    target.writeBytes(bytes)
                }
            }
            val missing = manifest.keys.filter { it != ZIP_NAME && it !in seen }
            if (missing.isNotEmpty()) throw Rejected("manifest entries missing from zip")
            if (!File(root, "index.json").isFile) throw Rejected("no index.json")
            return staged
        } catch (e: Throwable) {
            staged.deleteRecursively()
            throw if (e is Rejected) e else Rejected("unpack failed: " + (e.message ?: e.javaClass.simpleName))
        }
    }

    /**
     * Replaces [live] by [staged]. If the second rename fails the old folder is put back, so a half swap never
     * leaves the app without a catalog it already had. Returns false on failure.
     */
    fun swap(staged: File, live: File, work: File): Boolean {
        val old = File(work, "previous")
        old.deleteRecursively()
        val hadLive = live.exists()
        try {
            if (hadLive) move(live, old)
            move(staged, live)
            old.deleteRecursively()
            return true
        } catch (_: Throwable) {
            if (!live.exists() && old.exists()) runCatching { move(old, live) }
            staged.deleteRecursively()
            return false
        }
    }

    /**
     * Puts a folder back as the live catalog after an interrupted swap: [from] must look like a catalog folder and
     * [live] must be absent. Both folders are left alone when either check fails or the move does not work, so a
     * caller never loses the only remaining copy while trying to restore it. Returns whether the restore happened.
     */
    fun restore(from: File, live: File): Boolean {
        if (!File(from, "index.json").isFile) return false
        if (live.exists()) return false
        return runCatching { move(from, live); true }.getOrDefault(false)
    }

    private fun move(from: File, to: File) {
        to.parentFile?.mkdirs()
        try {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath())
        }
    }
}
