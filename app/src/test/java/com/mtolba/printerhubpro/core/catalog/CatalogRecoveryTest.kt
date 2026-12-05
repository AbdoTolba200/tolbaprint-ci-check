package com.mtolba.printerhubpro.core.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A process death between swap()'s two renames leaves live/ absent with work/previous on disk. The refresh that would
 * repair it is asked for on every contact but holds for 30 days after a good check, so the app can answer from the
 * bundled index for a month. These tests build that on-disk state directly and assert the repair at first read.
 */
class CatalogRecoveryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val files = CatalogTestSupport.sampleFiles()
    private val epson = listOf(CatalogIdentityInput(CatalogTier.DEVICE_ID, "Epson", "XP-4100"))
    private val none = LiveObservation(null, null, null)

    /** A catalog folder as staging leaves it: the archive's files at the folder root. */
    private fun writeCatalogFolder(dir: File) {
        files.forEach { (rel, bytes) -> File(dir, rel).apply { parentFile?.mkdirs() }.writeBytes(bytes) }
    }

    private class OfflineHttp : CatalogHttp {
        var calls = 0
        override fun get(url: String, ifNoneMatch: String?, maxBytes: Int): CatalogHttpResult {
            calls++
            throw java.io.IOException("offline")
        }
    }

    private fun catalog(root: File) = OpenPrintingCatalog(root, OfflineHttp(), listOf("https://x/"), { 1_000_000_000L })

    @Test fun anInterruptedSwapIsRepairedOnTheFirstRead() {
        val root = File(tmp.root, "cat")
        val previous = File(root, "work/previous")
        writeCatalogFolder(previous)
        assertFalse("live/ must be gone for this state to mean anything", File(root, "live").exists())

        val c = catalog(root)

        assertTrue("the previous copy is live again", c.isInstalled())
        assertTrue(File(root, "live/index.json").isFile)
        assertFalse("and it is no longer sitting in work/", previous.exists())
        val r = c.lookup(epson, LiveObservation(true, true, null))
        assertEquals(CatalogState.MODEL_PROFILE, r.state)
        assertEquals("epson-xp-4100-series", r.profile!!.id)
    }

    @Test fun withNoPreviousCopyNothingIsRestored() {
        val root = File(tmp.root, "cat")
        File(root, "work").mkdirs()

        val c = catalog(root)

        assertFalse(c.isInstalled())
        assertFalse(File(root, "live").exists())
        assertEquals(CatalogState.GENERIC_NO_CATALOG, c.lookup(epson, none).state)
    }

    @Test fun aLiveCopyIsNotDisturbedByTheRepair() {
        val root = File(tmp.root, "cat")
        val previous = File(root, "work/previous")
        writeCatalogFolder(previous)
        val live = File(root, "live")
        writeCatalogFolder(live)
        File(live, "README.md").writeText("live copy, not the previous one")

        val c = catalog(root)

        assertTrue(c.isInstalled())
        assertEquals("live copy, not the previous one", File(live, "README.md").readText())
        assertTrue("the previous copy is left where it is", previous.exists())
    }
}
