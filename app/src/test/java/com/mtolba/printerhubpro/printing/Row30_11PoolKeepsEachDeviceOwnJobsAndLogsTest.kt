package com.mtolba.printerhubpro.printing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Row 30.11: two devices in one pool share the resource and nothing else. Each keeps its own jobs and its own
 * audit entries after both have used the pool, and the pool survives a restart.
 *
 * Reach: PrinterPools is what PrinterRepository exposes (PrinterRepository.kt:515 builds it over
 * filesDir/pools.json, and getPrinterPools at :519 answers the bridge from it). Batch4RowsTest:147-175 already
 * proves the membership is saved and reloaded; what nothing proved is the separation of the records.
 *
 * What this does NOT cover: the screen. It proves the values a screen reads, not how the Dart side draws them.
 */
@RunWith(RobolectricTestRunner::class) // real org.json for FilePoolStore
class Row30_11PoolKeepsEachDeviceOwnJobsAndLogsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun printer(id: String, queued: Int = 0) = PrinterSnapshot(
        printerId = id,
        displayName = "Printer $id",
        protocol = "IPP",
        reachable = true,
        operationalState = "IDLE",
        trays = listOf(ReportedTray("t1", "Tray 1", "A4", "plain", 60)),
        supportedMediaSizes = listOf("A4"),
        queuedJobs = queued,
        stateSource = "ipp",
        snapshotAgeSeconds = 5
    )

    private fun job(id: String, printerId: String) =
        QueuedJob(id, printerId, JobPriority.NORMAL, 0L, 1L, QueuedJobState.QUEUED)

    /**
     * Mutation that must make it fail: attribute jobs by the pool instead of by the member (for example list
     * every pool job on every member), or count audit entries without matching them to that member's jobs.
     */
    @Test
    fun twoDevicesShareOnePoolAndEachKeepsItsOwnJobsAndLogs() {
        val file: File = tmp.newFile("pools.json")
        assertTrue(PrinterPools(FilePoolStore(file)).define("lab", listOf("p1", "p2")))

        val jobs = listOf(job("j1", "p1"), job("j2", "p2"), job("j3", "p1"))
        val audit = listOf(
            PrintQueueHealth.AuditEntry(1L, "j1", "ENQUEUED", "p1"),
            PrintQueueHealth.AuditEntry(2L, "j2", "ENQUEUED", "p2"),
            PrintQueueHealth.AuditEntry(3L, "j3", "STATE", "p1")
        )

        // A new instance over the same file, as the app has after a restart.
        val view = PrinterPools(FilePoolStore(file))
            .view("lab", listOf(printer("p1", queued = 2), printer("p2", queued = 0)), jobs, audit)
        assertTrue(view != null)
        val pool = view ?: return

        val p1 = pool.members.first { it.printerId == "p1" }
        val p2 = pool.members.first { it.printerId == "p2" }
        assertEquals(listOf("j1", "j3"), p1.jobIds)
        assertEquals(listOf("j2"), p2.jobIds)
        // Not one job is counted for both devices.
        assertTrue(p1.jobIds.intersect(p2.jobIds.toSet()).isEmpty())
        // The logs follow the same split.
        assertEquals(2, p1.auditEntries)
        assertEquals(1, p2.auditEntries)
        // Each member's own counts are its own.
        assertEquals(2, p1.queuedJobs)
        assertEquals(1, p2.queuedJobs)
        // The depth each printer reported stays with that printer; nothing is pooled.
        assertEquals(2, p1.reportedQueueDepth)
        assertEquals(0, p2.reportedQueueDepth)
        assertEquals(3, pool.jobCount)
        assertTrue(pool.missing.isEmpty())
        assertTrue(p1.present && p2.present)
    }

    /**
     * The same separation has to survive the trip to the screen: the map carries one row per member with that
     * member's own jobs and entry count.
     * Mutation that must make it fail: merge the members in viewMap, or flatten the job lists.
     */
    @Test
    fun thePayloadKeepsTheMembersApart() {
        val file: File = tmp.newFile("pools2.json")
        val pools = PrinterPools(FilePoolStore(file))
        pools.define("lab", listOf("p1", "p2"))
        val view = pools.view(
            "lab",
            listOf(printer("p1"), printer("p2")),
            listOf(job("j1", "p1"), job("j2", "p2")),
            listOf(PrintQueueHealth.AuditEntry(1L, "j1", "ENQUEUED", "p1"))
        ) ?: return
        @Suppress("UNCHECKED_CAST")
        val members = PrinterPools.viewMap(view)["members"] as List<Map<String, Any?>>
        assertEquals(2, members.size)
        assertEquals(listOf("j1"), members.first { it["printerId"] == "p1" }["jobIds"])
        assertEquals(listOf("j2"), members.first { it["printerId"] == "p2" }["jobIds"])
        assertEquals(1, members.first { it["printerId"] == "p1" }["auditEntries"])
        assertEquals(0, members.first { it["printerId"] == "p2" }["auditEntries"])
    }

    /**
     * A member the app has no snapshot for is still a member: it keeps its line and its own jobs, and the pool
     * says which ids it could not find rather than dropping them.
     * Mutation that must make it fail: filtering the member list to the known printers.
     */
    @Test
    fun aMemberTheAppCannotFindKeepsItsOwnLineAndItsOwnJobs() {
        val file: File = tmp.newFile("pools3.json")
        val pools = PrinterPools(FilePoolStore(file))
        pools.define("lab", listOf("p1", "gone"))
        val view = pools.view(
            "lab",
            listOf(printer("p1")),
            listOf(job("j1", "p1"), job("j9", "gone")),
            listOf(PrintQueueHealth.AuditEntry(1L, "j9", "FAILED", "gone"))
        ) ?: return
        assertEquals(listOf("gone"), view.missing)
        val gone = view.members.first { it.printerId == "gone" }
        assertFalse(gone.present)
        assertEquals("gone", gone.displayName)
        assertEquals(listOf("j9"), gone.jobIds)
        assertEquals(1, gone.auditEntries)
        assertNull(gone.reportedQueueDepth)
    }

    /** A pool that was never defined has no view - not an empty one that reads as a pool with no members. */
    @Test
    fun anUndefinedPoolHasNoView() {
        assertNull(PrinterPools(InMemoryPoolStore()).view("nope", emptyList()))
    }
}
