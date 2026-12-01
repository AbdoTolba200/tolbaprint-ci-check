package com.mtolba.printerhubpro.brain

import java.io.File
import java.nio.file.Files
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanNamingTest {
    private fun at(year: Int, month: Int, day: Int, hour: Int = 12) = Calendar.getInstance().apply {
        clear()
        set(year, month - 1, day, hour, 0, 0)
    }.timeInMillis

    @Test fun nameHasTheRulesShape() {
        assertEquals("Scan_photo_2026-12-01_001.jpg", ScanNaming.name(DocKind.PHOTO, 2026, 12, 1, 1, "jpg"))
        assertEquals("Scan_text_document_2026-12-01_007.pdf", ScanNaming.name(DocKind.TEXT_DOCUMENT, 2026, 12, 1, 7, "pdf"))
    }

    @Test fun nameIsAlwaysSafeToWrite() {
        val name = ScanNaming.name(DocKind.PHOTO, 2026, 12, 1, 1, "../jpg")
        assertEquals("Scan_photo_2026-12-01_001.jpg", name)
        assertFalse(name.contains("/"))
        assertEquals("Scan_photo_2026-12-01_001.bin", ScanNaming.name(DocKind.PHOTO, 2026, 12, 1, 1, ""))
    }

    @Test fun theDateComesFromTheScanTime() {
        assertEquals(Triple(2026, 12, 1), ScanNaming.dateOf(at(2026, 12, 1)))
        val name = ScanNaming.next(emptySet(), DocKind.PHOTO, at(2026, 12, 1), "jpg")
        assertEquals("Scan_photo_2026-12-01_001.jpg", name)
    }

    @Test fun aTakenNameIsNeverReused() {
        val taken = setOf("Scan_photo_2026-12-01_001.jpg", "Scan_photo_2026-12-01_002.jpg")
        assertEquals("Scan_photo_2026-12-01_003.jpg", ScanNaming.next(taken, DocKind.PHOTO, at(2026, 12, 1), "jpg"))
    }

    @Test fun caseDoesNotHideAnExistingFile() {
        val taken = setOf("scan_PHOTO_2026-12-01_001.JPG")
        assertEquals("Scan_photo_2026-12-01_002.jpg", ScanNaming.next(taken, DocKind.PHOTO, at(2026, 12, 1), "jpg"))
    }

    @Test fun aDifferentDayStartsAgain() {
        val taken = setOf("Scan_photo_2026-12-01_001.jpg")
        assertEquals("Scan_photo_2026-12-02_001.jpg", ScanNaming.next(taken, DocKind.PHOTO, at(2026, 12, 2), "jpg"))
    }

    @Test fun theDirectoryListingIsWhatCounts() {
        val dir = Files.createTempDirectory("scans").toFile()
        try {
            File(dir, "Scan_text_document_2026-12-01_001.pdf").writeText("x")
            assertEquals(
                "Scan_text_document_2026-12-01_002.pdf",
                ScanNaming.next(dir, DocKind.TEXT_DOCUMENT, at(2026, 12, 1), "pdf")
            )
            assertEquals(
                "Scan_text_document_2026-12-01_001.pdf",
                ScanNaming.next(null as File?, DocKind.TEXT_DOCUMENT, at(2026, 12, 1), "pdf")
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun kindFollowsTheFormat() {
        assertEquals(DocKind.TEXT_DOCUMENT, ScanNaming.kindFor(FileFormat.PDF))
        assertEquals(DocKind.PHOTO, ScanNaming.kindFor(FileFormat.IMAGE))
        assertTrue(ScanNaming.kindFor(FileFormat.OTHER) == DocKind.OTHER)
    }

    @Test fun aScannedFileIsRenamedInPlace() {
        val dir = Files.createTempDirectory("scans").toFile()
        try {
            val produced = File(dir, "scan_5f2c1b7e-0000-4000-8000-000000000000.pdf")
            produced.writeText("x")
            val renamed = ScanNaming.renameScanned(produced.absolutePath)
            val (year, month, day) = ScanNaming.dateOf(System.currentTimeMillis())
            assertEquals(ScanNaming.name(DocKind.TEXT_DOCUMENT, year, month, day, 1, "pdf"), File(renamed).name)
            assertTrue(File(renamed).isFile)
            assertFalse(produced.exists())
            assertEquals(dir.absolutePath, File(renamed).parentFile?.absolutePath)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun renamingNeverFailsAScan() {
        assertEquals("", ScanNaming.renameScanned(""))
        assertEquals("/nowhere/scan.pdf", ScanNaming.renameScanned("/nowhere/scan.pdf"))
        val dir = Files.createTempDirectory("scans").toFile()
        try {
            val noExtension = File(dir, "scanpage_abc")
            noExtension.writeText("x")
            assertEquals(noExtension.absolutePath, ScanNaming.renameScanned(noExtension.absolutePath))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun theDisplayedNameIsTheLastSegment() {
        assertEquals("Scan_photo_2026-12-01_001.jpg", ScanNaming.fileNameOf("/data/cache/scans/Scan_photo_2026-12-01_001.jpg"))
        assertEquals("Scan_photo_2026-12-01_001.jpg", ScanNaming.fileNameOf("C:\\scans\\Scan_photo_2026-12-01_001.jpg"))
        assertEquals("", ScanNaming.fileNameOf(null))
        assertEquals("", ScanNaming.fileNameOf("  "))
    }
}
