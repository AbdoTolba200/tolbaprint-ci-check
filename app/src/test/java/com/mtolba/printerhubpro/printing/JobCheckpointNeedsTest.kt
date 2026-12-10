package com.mtolba.printerhubpro.printing

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Spec 32/34: a checkpoint carries what the job needed, so recovery can plan instead of guessing.
 *
 * The two answers this file exists to keep apart are "the needs were recorded" and "the needs were
 * never recorded". The second one must come back as nothing at all - not as one copy of one side,
 * which is what [JobNeeds] defaults to and what a recovery would then resend.
 */
@RunWith(RobolectricTestRunner::class) // real org.json for the file store, as JobCheckpointJournalTest
class JobCheckpointNeedsTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000L

    private fun journal(store: CheckpointStore = InMemoryCheckpointStore()) =
        JobCheckpointJournal(store, { now }, retentionMs = 10_000L, maxEntries = 200)

    private fun needs() = RecordedJobNeeds(
        pages = 10,
        copies = 2,
        colorContent = true,
        wantsDuplex = true,
        mediaSize = "a4",
        mediaType = "Glossy",
        quality = "high",
        selectedPages = 4
    )

    @Test fun `needs written with a checkpoint come back with it from the file store`() {
        val file = File(tmp.root, "checkpoints.json")
        val first = journal(FileCheckpointStore(file))
        assertTrue(first.begin("k1", "p1") is BeginDecision.Proceed)
        assertTrue(first.recordNeeds("k1", needs()))

        // A new journal over the same file: this is what the next process start reads.
        val second = journal(FileCheckpointStore(file))
        assertEquals(needs(), second.recordedNeeds("k1"))
        assertEquals(needs(), second.get("k1")!!.needs)
        assertEquals(CheckpointStage.PREPARED, second.get("k1")!!.stage)
    }

    @Test fun `a checkpoint written without needs reports NeedsNotRecorded, never an empty plan`() {
        val file = File(tmp.root, "checkpoints.json")
        val first = journal(FileCheckpointStore(file))
        first.begin("k2", "p1")
        first.markSending("k2")

        val second = journal(FileCheckpointStore(file))
        assertNull(second.recordedNeeds("k2"))
        // This null is what PrintRecoveryPlanBridge turns into NeedsNotRecorded. It is not JobNeeds(),
        // whose defaults would say "one copy, one side" about a job nobody described.
        assertNull(second.recordedNeeds("k2")?.toJobNeeds())
        assertNotEquals(JobNeeds(), second.recordedNeeds("k2")?.toJobNeeds())
        assertEquals(CheckpointStage.SENDING, second.get("k2")!!.stage)
    }

    @Test fun `a recorded finishing survives the file store and reaches the planner`() {
        val file = File(tmp.root, "checkpoints.json")
        val first = journal(FileCheckpointStore(file))
        first.begin("k8", "p1")
        assertTrue(first.recordNeeds("k8", needs().copy(finishing = "staple")))

        val second = journal(FileCheckpointStore(file))
        assertEquals("staple", second.recordedNeeds("k8")!!.finishing)
        assertEquals("staple", second.recordedNeeds("k8")!!.toJobNeeds()!!.finishing)
    }

    @Test fun `a checkpoint written before finishing existed reads as not recorded`() {
        val file = File(tmp.root, "old-finishing.json")
        val entry = JSONObject().put("key", "k9").put("printerId", "p1").put("stage", "UNKNOWN")
            .put("attempt", 1).put("updatedAtMs", 5L).put("detail", "app stopped while sending")
            .put("progress", JSONObject().put("copies", 1).put("pagesPerCopy", 2))
            .put("needs", JSONObject().put("copies", 2).put("wantsDuplex", false))
        file.writeText(JSONArray().put(entry).toString())

        val j = journal(FileCheckpointStore(file))
        assertNull(j.recordedNeeds("k9")!!.finishing)
        assertNull(j.recordedNeeds("k9")!!.toJobNeeds()!!.finishing)
    }

    @Test fun `a record that never determined copies cannot become needs`() {
        val j = journal()
        j.begin("k3", "p1")
        assertTrue(j.recordNeeds("k3", RecordedJobNeeds(pages = 5)))

        assertEquals(5, j.recordedNeeds("k3")!!.pages)
        assertNull("no copy count was ever decided, so no plan may assume one", j.recordedNeeds("k3")!!.toJobNeeds())
    }

    @Test fun `needs survive the stage changes that follow them`() {
        val j = journal()
        j.begin("k4", "p1")
        j.recordNeeds("k4", needs())
        j.markSending("k4")
        j.markAccepted("k4")
        j.markPrinting("k4")
        j.markUnknown("k4", "job vanished from the printer queue")

        assertEquals(needs(), j.recordedNeeds("k4"))
    }

    @Test fun `a finished checkpoint does not accept needs`() {
        val j = journal()
        j.begin("k5", "p1")
        j.markSending("k5")
        assertTrue(j.markCompletedConfirmed("k5", "printer reported completed"))

        assertFalse(j.recordNeeds("k5", needs()))
        assertNull(j.recordedNeeds("k5"))
    }

    @Test fun `recording the same needs twice writes nothing new`() {
        val j = journal()
        j.begin("k6", "p1")
        j.recordNeeds("k6", needs())
        val before = j.get("k6")!!.updatedAtMs
        now += 5_000
        assertTrue(j.recordNeeds("k6", needs()))
        assertEquals("the record's own time is not a needs write", before, j.get("k6")!!.updatedAtMs)
    }

    @Test fun `an entry written before needs existed still loads, with none`() {
        val file = File(tmp.root, "old.json")
        val entry = JSONObject().put("key", "k7").put("printerId", "p1").put("stage", "UNKNOWN")
            .put("attempt", 1).put("updatedAtMs", 5L).put("detail", "app stopped while sending")
            .put("progress", JSONObject().put("copies", 1).put("pagesPerCopy", 2))
        file.writeText(JSONArray().put(entry).toString())

        val j = journal(FileCheckpointStore(file))
        assertEquals(CheckpointStage.UNKNOWN, j.get("k7")!!.stage)
        assertNull(j.recordedNeeds("k7"))
    }
}
