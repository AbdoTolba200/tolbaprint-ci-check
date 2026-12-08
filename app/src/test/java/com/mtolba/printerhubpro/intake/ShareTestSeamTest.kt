package com.mtolba.printerhubpro.intake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * The seam exists for printer-sim, and it must be inert in anything a user installs. These tests are
 * the proof that it is: the release case is asserted, not described in a comment.
 */
class ShareTestSeamTest {

    private fun aRealFile(): File =
        File.createTempFile("tolba-seam", ".pdf").apply {
            deleteOnExit()
            writeText("%PDF-1.4\n")
        }

    @Test
    fun `a release build ignores the extra even when the file is really there`() {
        val file = aRealFile()
        assertNull(
            "a release build must not open a path an intent names",
            ShareTestSeam.pathOrNull(file.absolutePath, debuggable = false)
        )
    }

    @Test
    fun `a debug build opens the file the extra names`() {
        val file = aRealFile()
        assertEquals(file, ShareTestSeam.pathOrNull(file.absolutePath, debuggable = true))
    }

    @Test
    fun `a debug build refuses a path that is not a file`() {
        assertNull(ShareTestSeam.pathOrNull("/sdcard/definitely-not-here.pdf", debuggable = true))
    }

    @Test
    fun `a debug build refuses an absent or blank extra`() {
        assertNull(ShareTestSeam.pathOrNull(null, debuggable = true))
        assertNull(ShareTestSeam.pathOrNull("   ", debuggable = true))
    }
}
