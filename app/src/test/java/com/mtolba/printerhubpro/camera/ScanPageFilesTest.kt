package com.mtolba.printerhubpro.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Row 52.26: the guard between a page name from the bridge and a file on disk.
 *
 * The names are data, so these cases are about what the guard refuses as much as what it allows: a name
 * that climbs out of the scans directory, a name of a directory, and a name of nothing are all refused,
 * because the rebuild composes a document out of whatever this returns.
 */
class ScanPageFilesTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun scansDir(): File = temp.newFolder("scans").also { it.mkdirs() }

    private fun file(dir: File, name: String, bytes: String = "x"): File =
        File(dir, name).apply { parentFile?.mkdirs(); writeText(bytes) }

    @Test
    fun resolveAllReturnsTheNamedFilesInTheOrderGiven() {
        val dir = scansDir()
        file(dir, "Scan_text_2026-12-06_001.jpg")
        file(dir, "Scan_text_2026-12-06_002.jpg")
        val resolved = ScanPageFiles.resolveAll(
            dir,
            listOf("Scan_text_2026-12-06_002.jpg", "Scan_text_2026-12-06_001.jpg")
        )
        assertEquals(
            listOf("Scan_text_2026-12-06_002.jpg", "Scan_text_2026-12-06_001.jpg"),
            resolved?.map { it.name }
        )
    }

    @Test
    fun aNameThatClimbsOutOfTheDirectoryIsRefusedEvenWhenTheFileExists() {
        val dir = scansDir()
        file(dir.parentFile, "outside.jpg")
        assertNull(ScanPageFiles.resolveAll(dir, listOf("../outside.jpg")))
        assertTrue(ScanPageFiles.resolveExisting(dir, listOf("../outside.jpg")).isEmpty())
    }

    @Test
    fun aNameOfNothingIsRefused() {
        val dir = scansDir()
        assertNull(ScanPageFiles.resolveAll(dir, listOf("Scan_text_2026-12-06_001.jpg")))
    }

    @Test
    fun aNameOfADirectoryIsRefused() {
        val dir = scansDir()
        File(dir, "sub").mkdirs()
        assertNull(ScanPageFiles.resolveAll(dir, listOf("sub")))
    }

    @Test
    fun oneBadNameRefusesTheWholeListSoNoDocumentIsBuiltFromPartOfIt() {
        val dir = scansDir()
        file(dir, "Scan_text_2026-12-06_001.jpg")
        assertNull(ScanPageFiles.resolveAll(dir, listOf("Scan_text_2026-12-06_001.jpg", "missing.jpg")))
    }

    @Test
    fun anEmptyListHasNothingToBuild() {
        assertNull(ScanPageFiles.resolveAll(scansDir(), emptyList()))
    }

    @Test
    fun resolveExistingKeepsTheGoodNamesAndSkipsTheRest() {
        val dir = scansDir()
        file(dir, "a.jpg")
        file(dir, "b.jpg")
        val existing = ScanPageFiles.resolveExisting(dir, listOf("a.jpg", "../outside.jpg", "b.jpg", "missing.jpg"))
        assertEquals(listOf("a.jpg", "b.jpg"), existing.map { it.name })
    }
}
