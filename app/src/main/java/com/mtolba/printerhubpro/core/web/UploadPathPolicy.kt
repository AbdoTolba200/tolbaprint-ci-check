package com.mtolba.printerhubpro.core.web

import java.io.File
import java.io.IOException

/**
 * Keeps the web service's file access inside one directory (the upload directory).
 *
 * A path is accepted only when it is non-blank, has no NUL and no ".." segment, and its CANONICAL form
 * (symlinks resolved) is a regular file inside the canonical root. A relative path is taken relative to
 * the root. Anything else returns null; the caller answers with an error.
 */
object UploadPathPolicy {
    fun resolveInside(root: File, raw: String): File? {
        if (raw.isBlank() || raw.contains('\u0000')) return null
        val segments = raw.replace('\\', '/').split('/')
        if (segments.any { it == ".." }) return null
        return try {
            val rootCanonical = root.canonicalFile
            val candidate = File(raw).let { if (it.isAbsolute) it else File(rootCanonical, raw) }.canonicalFile
            val inside = candidate.path.startsWith(rootCanonical.path + File.separator)
            if (inside && candidate.isFile) candidate else null
        } catch (_: IOException) {
            null
        }
    }

    /** The regular files directly in [root] whose canonical location is still inside it (a symlink pointing out is dropped). */
    fun listInside(root: File): List<File> =
        root.listFiles().orEmpty()
            .filter { it.isFile }
            .mapNotNull { resolveInside(root, it.absolutePath) }
            .sortedByDescending { it.lastModified() }
}
