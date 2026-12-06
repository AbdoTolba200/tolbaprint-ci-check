package com.mtolba.printerhubpro.camera

import java.io.File

/**
 * Row 52.26: the scanner's page files, resolved only inside the app's own scans directory.
 *
 * The names cross the bridge, so they are data and not paths: a name that climbs out of the directory
 * (`../`, an absolute path, a sibling directory) must never resolve to a file this flow did not write.
 * The guard is the canonical parent, the same one readScreenText uses, for the same reason.
 */
object ScanPageFiles {

    /**
     * The files [names] name, in that order, or null when any one of them is missing or outside
     * [scansDir]. All or nothing on purpose: a rebuild from a shorter list would compose a document
     * with a page missing, and a document with a page missing reads as a complete one.
     */
    fun resolveAll(scansDir: File, names: List<String>): List<File>? {
        if (names.isEmpty()) return null
        val dir = runCatching { scansDir.canonicalFile }.getOrNull() ?: return null
        return names.map { name ->
            val file = runCatching {
                val candidate = File(dir, name).canonicalFile
                candidate.takeIf { it.parentFile == dir && it.isFile }
            }.getOrNull() ?: return null
            file
        }
    }

    /**
     * The ones that exist directly inside [scansDir], skipping anything that does not. For a delete a
     * missing file is already the goal, and a name that escapes is ignored rather than resolved.
     */
    fun resolveExisting(scansDir: File, names: List<String>): List<File> {
        val dir = runCatching { scansDir.canonicalFile }.getOrNull() ?: return emptyList()
        return names.mapNotNull { name ->
            runCatching {
                val candidate = File(dir, name).canonicalFile
                candidate.takeIf { it.parentFile == dir && it.isFile }
            }.getOrNull()
        }
    }
}
