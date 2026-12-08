package com.mtolba.printerhubpro.intake

import java.io.File

/**
 * Debug-only intake seam for printer-sim.
 *
 * The simulator cannot hand the app a content:// URI: the emulator's MediaStore takes no row from the
 * shell on API 29+, and a file:// path outside the app's own storage is not readable under scoped
 * storage. Without a second route the walk never reaches the printer, so this one exists - and only
 * in a debuggable build, which is the one thing the unit test beside it pins down.
 *
 * It is not the share. A run that takes this route proves nothing about the content:// intake, which
 * is proven by [com.mtolba.printerhubpro.acceptance.ColdStartShareIntakeTest] instead: that test mints
 * a real content:// URI from this app's own FileProvider and launches the activity with it.
 */
object ShareTestSeam {
    /** The intent extra printer-sim sets; nothing else in the app reads it. */
    const val EXTRA = "tolba.test.file_path"

    /**
     * The file the extra names, or null.
     *
     * Null whenever [debuggable] is false, whatever the extra says: a release build cannot be steered
     * by an intent extra at all, and that is asserted rather than commented.
     */
    fun pathOrNull(rawPath: String?, debuggable: Boolean): File? {
        if (!debuggable) return null
        if (rawPath.isNullOrBlank()) return null
        val file = File(rawPath)
        return if (file.isFile) file else null
    }
}
