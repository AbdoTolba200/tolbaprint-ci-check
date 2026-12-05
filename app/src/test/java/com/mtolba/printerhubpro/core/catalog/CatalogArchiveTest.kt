package com.mtolba.printerhubpro.core.catalog

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CatalogArchiveTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun work() = File(tmp.root, "work").apply { mkdirs() }

    private fun rejected(zip: ByteArray, manifest: String): String =
        try { CatalogArchive.stage(zip, manifest, work(), 1); fail("expected rejection"); "" } catch (e: CatalogArchive.Rejected) { e.message ?: "" }

    @Test fun goodArchiveIsUnpackedAndVerified() {
        val (zip, man) = CatalogTestSupport.archive(CatalogTestSupport.sampleFiles())
        val dir = CatalogArchive.stage(zip, man, work(), 1)
        assertTrue(File(dir, "index.json").isFile && File(dir, "shards/hp.json").isFile)
    }

    @Test fun theInZipCopyOfTheManifestIsIgnoredNotWritten() {
        val (zip, man) = CatalogTestSupport.archive(CatalogTestSupport.sampleFiles(), mapOf("MANIFEST.sha256" to "stale".toByteArray()))
        val dir = CatalogArchive.stage(zip, man, work(), 1)
        assertFalse(File(dir, "MANIFEST.sha256").exists())
    }

    @Test fun wrongZipHashIsRejected() {
        val (zip, man) = CatalogTestSupport.archive(CatalogTestSupport.sampleFiles())
        assertTrue(rejected(zip + 0, man).contains("zip hash"))
        assertFalse(File(work(), "incoming-1").exists())
    }

    @Test fun tamperedEntryIsRejectedAndNothingLeftBehind() {
        val (zip, man) = CatalogTestSupport.archive(CatalogTestSupport.sampleFiles(), tamper = true)
        assertTrue(rejected(zip, man).contains("hash"))
        assertFalse(File(work(), "incoming-1").exists())
    }

    @Test fun pathEscapeIsRejected() {
        val files = CatalogTestSupport.sampleFiles()
        for (evil in listOf("../evil.txt", "shards/../../evil.txt", "/abs.txt", "a\\b.txt")) {
            val (zip, man) = CatalogTestSupport.archive(files, mapOf(evil to "x".toByteArray()))
            rejected(zip, man)
        }
        assertFalse(File(tmp.root, "evil.txt").exists())
    }

    @Test fun entryMissingFromManifestIsRejected() {
        val (zip, man) = CatalogTestSupport.archive(CatalogTestSupport.sampleFiles(), mapOf("extra.json" to "{}".toByteArray()))
        // the manifest lists the zip hash of THIS zip but no line for extra.json
        assertTrue(rejected(zip, man).contains("not in manifest"))
    }

    @Test fun manifestEntryMissingFromZipIsRejected() {
        val (zip, man) = CatalogTestSupport.archive(CatalogTestSupport.sampleFiles())
        val bad = man.replace(CatalogArchive.ZIP_NAME, CatalogArchive.ZIP_NAME) + CatalogArchive.sha256("q".toByteArray()) + "  shards/ghost.json\n"
        assertTrue(rejected(zip, bad).contains("missing"))
    }

    @Test fun malformedManifestIsRejected() {
        val (zip, _) = CatalogTestSupport.archive(CatalogTestSupport.sampleFiles())
        assertTrue(rejected(zip, "garbage").contains("manifest"))
    }

    @Test fun swapReplacesTheLiveFolderAndKeepsNoLeftovers() {
        val live = File(tmp.root, "live").apply { mkdirs(); File(this, "old.txt").writeText("old") }
        val staged = File(work(), "incoming-9").apply { mkdirs(); File(this, "index.json").writeText("new") }
        assertTrue(CatalogArchive.swap(staged, live, work()))
        assertEquals("new", File(live, "index.json").readText())
        assertFalse(File(live, "old.txt").exists())
        assertFalse(File(work(), "previous").exists())
    }

    @Test fun manifestParsingAcceptsStarAndRejectsDuplicates() {
        val h = CatalogArchive.sha256("a".toByteArray())
        assertNotNull(CatalogArchive.parseManifest("$h  a\n$h *b\n"))
        assertNull(CatalogArchive.parseManifest("$h  a\n$h  a\n"))
    }
}
